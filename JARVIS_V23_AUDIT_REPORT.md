# Jarvis v23 — Static Audit & Change Report

## Scope and verification status

This review used the supplied `jarvis-voice-assistant-v22.zip` and the earlier `Jarvis_v22_Audited_Fixes.zip` as the working baseline. The project contains 90 production Kotlin files, 29 Kotlin test files, approximately 23,044 production Kotlin lines, one Android activity, four services, three receivers, and 24 declared permissions. The agent tool registry contains 43 callable tools after this update.

This is a source-level review, not a claim of a complete device certification. The Gradle wrapper is configured for Gradle 9.3.1, but the build could not be run in this environment because `services.gradle.org` could not be resolved. Android compilation, Robolectric tests, instrumentation tests, rooted-device tests, and OEM-specific validation therefore remain unverified.

## Existing architecture

- `service/`: voice foreground service, notification listener, accessibility service, automation service, echo management.
- `ai/`: Gemini REST/model interaction and transcription.
- `brain/`: intent routing, context, memory, notification classification, privacy classification, reply handling, personality, task planning.
- `agent/`: ReAct-style planner loop, tool catalog, guardrail.
- `engine/`: root command engine, device controls, app automation, screen automation, files/gallery, network, YouTube/media, alarms/timers, Termux/Kali bridges.
- `executor/`: intent execution and root-shell wrapper.
- `skills/` and `learning/`: user-defined skills and language/style adaptation.
- `data/`: Room database and message/memory persistence.
- `ui/`: one main dashboard and visual core component.

## Strengths found

1. A persistent root-shell abstraction exists rather than spawning a new shell for every short command.
2. The agent already follows a tool-result loop, has a per-run step cap, serializes runs, persists a pending confirmation, and records task outcomes.
3. Memory is centralized through `MemoryStore` and distinguishes confirmed user facts from guesses.
4. Screen automation reads the current UI and checks after actions rather than relying only on fixed tap coordinates.
5. Notification classification has a local privacy classifier and explicit handling for OTP/bank/private content.
6. File operations have path checks, protected locations, overwrite checks, and ZIP extraction safeguards.
7. The project has unit tests for several high-risk pure-logic modules.

## High-priority findings and changes in this update

### 1. Raw root shell could previously run without confirmation

The old `shellVerdict` returned `ALLOW` for commands that did not match a mutation regex. Shell syntax, wrappers, and device-specific commands make regex-only classification insufficient.

**Changed:** safe-looking single-line `shell.run` diagnostics now require explicit confirmation. Multi-line input, null bytes, overlong commands, command chaining, pipes, redirection, backticks, command substitution, and common destructive/system-mutating shell commands are denied at the agent boundary. Dedicated typed tools are used for supported device changes. The root engine's permanent blocklist remains in place as a second layer.

### 2. External messages could be sent without a fresh confirmation

The old policy only required confirmation when a contact match was approximate.

**Changed:** every `message.send` now requires confirmation, with the recipient and message text shown in the confirmation prompt. Missing recipient or text is denied.

### 3. Screen automation and app installation could trigger external changes

**Changed:** `screen.do` and `app.install` now require explicit confirmation. The confirmation text describes the requested operation.

### 4. Confirmation is revalidated at execution time

A pending action can survive a service restart. The action is now checked against the current guardrail again immediately before execution. A resumed approval only authorizes the exact pending call; clarification answers do not authorize later actions.

### 5. Long tasks were limited to 12 agent steps

**Changed:** the cap is now 24 tool steps with an eight-minute total run budget. This is still deliberately bounded; it is not an unlimited background loop. The budget timestamp is persisted with a pending task.

### 6. Sensitive permissions were requested at first launch

The dashboard previously requested microphone, SMS, phone-state, and contacts permissions together on startup.

**Changed:** the app no longer requests microphone permission automatically on launch; it asks only after the user taps Start. The startup request is limited to microphone and Android 13+ notification-posting permission. Contacts, SMS, call-related, camera, and location permissions are no longer requested as a bundle. `RootSetup` no longer silently grants runtime permissions, notification-listener access, microphone app-ops, or Accessibility access. Accessibility recovery now only rebinds a service that the user has already enabled. Background always-on mode defaults to OFF and is enabled by the user's explicit Start action.

### 7. Automatic notification replies were enabled by default

Automatic replies can send a message externally without a fresh confirmation.

**Changed:** auto-reply is now opt-in and defaults to OFF. The user can explicitly enable it through the existing setting/voice intent.

### 8. Legacy intent execution could bypass the agent guardrail

The voice router has both a newer AgentLoop and older direct intent paths. A local message fast path previously sent through `AppAutomationEngine` without the AgentLoop's confirmation.

**Changed:** local message requests now route through the guarded agent. The legacy `IntentExecutionLayer` now has a shared exact-action confirmation preview and refuses sensitive direct execution unless its caller passes an explicit approval. `TaskPlanner` now uses that preview for direct message sends, calls, file mutations, UI clicks, and root commands. Raw root commands are checked before dispatch; ambiguous or dangerous raw shell is refused. App install/uninstall and one-message deletion are routed through guarded agent tools. Screen tasks use a specific confirmation plan that resumes `ScreenAgent` after approval.

### 9. Device lock credentials could be stored and typed by the app

The previous `ScreenUnlock` helper could store a spoken PIN and type it into the lock screen. Root access does not justify bypassing device authentication.

**Changed:** Jarvis no longer stores or enters a lock PIN, no longer dismisses keyguard, and asks the user to unlock the phone manually. Any PIN stored by an older build is cleared when the voice service starts. PIN-like text continues to be redacted from history.

### 10. Autonomous tool coverage

**Changed:** the agent now exposes additional existing device and Android engines as tools: volume, brightness, flashlight, Wi-Fi, Bluetooth, battery saver, screenshot, bounded screen recording, hotspot, auto-rotation, call answer/reject, app close, alarm, timer, network status, and nearby Wi-Fi scan. These are wrappers around existing engines, not duplicated implementations.

## Current agent tool inventory (43)

- Files/gallery: `files.search`, `files.move`, `files.copy`, `files.rename`, `files.delete`, `gallery.list`, `files.delete_many`.
- Shell/device: `shell.run`, `device.capabilities`, `device.status`, `device.volume`, `device.brightness`, `device.flashlight`, `device.wifi`, `device.bluetooth`, `device.battery_saver`, `device.screenshot`, `device.record_screen`, `device.hotspot`, `device.auto_rotation`, `call.answer`, `call.reject`.
- Time/network: `time.alarm`, `time.timer`, `network.status`, `network.wifi_scan`.
- Apps/media: `app.find`, `app.uninstall`, `app.install`, `app.open`, `app.close`, `media.youtube`.
- Contacts/messages: `contact.find`, `message.send`, `message.delete`.
- Screen: `screen.read`, `screen.do`, `screen.guide`.
- Memory/task support: `memory.remember`, `memory.recall`, `memory.list`, `memory.forget`, `wait`.

## Remaining issues / not certified

1. `MainActivity.kt`, `JarvisVoiceService.kt`, `VoiceIntentRouter.kt`, and `GeminiBrain.kt` are large files. They should be split by responsibility only with regression tests and preserved public interfaces.
2. The UI is still primarily one dashboard; there is no full multi-page control center, skill marketplace, permission center, or diagnostics wizard yet.
3. Raw root shell is still an inherent high-risk capability. Agent and legacy direct-intent access is now guarded, but internal engine code also runs fixed shell commands. Those internal commands need a separate command-by-command review and should migrate to typed Android APIs where possible.
4. Root availability does not mean every command works. SELinux, Magisk policy, Android API level, OEM ROM behavior, and app permissions can still block actions.
5. Accessibility-based UI automation is inherently brittle across app versions, languages, screen sizes, overlays, and login/verification screens. It must stop and ask the user when the UI is ambiguous or a sensitive screen is encountered.
6. Device authentication remains user-controlled. The old PIN helper has been disabled and old saved PIN data is cleared when the voice service starts; test on an upgrade install to confirm the old encrypted preference is cleared.
7. Permissions previously granted by older versions are not revoked automatically because that could unexpectedly break user-enabled features. Review and revoke any no-longer-needed SMS, contacts, call-log, notification-listener, and Accessibility grants in Android Settings.
8. The Gemini key is stored with Android Keystore-backed encrypted preferences, but a key embedded in a client app or stored on a rooted device cannot be treated as fully secret. A production deployment should use a backend proxy with per-user quotas, abuse controls, and key rotation.
9. `google-services.json`, `.env`, and a release signing key were not present in the supplied archive. Do not add real secrets to source control.
10. `QUERY_ALL_PACKAGES`, SMS, call-log, notification-listener, and accessibility access require a clear user-facing purpose and distribution-policy review if the app is ever published.
11. The existing test suite has not been executed in this environment. A passing source edit is not the same as a passing Android build.

## Verification performed

- Both ZIP archives were opened and their contents enumerated.
- Source inventory, manifest, Gradle configuration, tool registry, agent loop, guardrail, notification auto-reply policy, permission startup flow, legacy intent executor, root setup, accessibility bootstrap, lock-screen helper, and key engine interfaces were inspected.
- Gradle test execution was attempted and failed before project configuration because the wrapper could not download Gradle 9.3.1 (`UnknownHostException: services.gradle.org`).
- The standalone `Guardrail.kt` file compiled with the installed Kotlin compiler, and a small policy smoke-check passed. No claim is made that the complete Android app compiles or runs until the project is built and tested with Android SDK 36.1 and a rooted test device.

## Files changed in v23

- `agent/Guardrail.kt`, `agent/AgentLoop.kt`, `agent/AgentTools.kt`
- `brain/VoiceIntentRouter.kt`, `brain/TaskPlanner.kt`, `brain/ReplyManager.kt`, `brain/NotificationSignals.kt`
- `executor/IntentExecutionLayer.kt`
- `engine/RootSetup.kt`, `engine/AccessibilityBootstrap.kt`, `engine/ScreenUnlock.kt`
- `service/JarvisVoiceService.kt`, `utils/PreferencesManager.kt`, `MainActivity.kt`
- `AndroidManifest.xml`
- `GuardrailTest.kt`, `RootSetupAndParsingTest.kt`, `AgentToolsCatalogTest.kt`, new `IntentExecutionConsentTest.kt`
- `README.md`, `CHANGES.md`, this report, and the autonomy blueprint
