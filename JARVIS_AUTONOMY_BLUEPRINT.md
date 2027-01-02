# Jarvis — Advanced Autonomous Phone Assistant Blueprint

## Product goal

Jarvis should accept natural voice goals, understand context, plan multiple steps, select the right capability, execute, verify the real result, recover from recoverable failures, and report honestly. It should be hands-free for ordinary tasks while preserving explicit consent for irreversible, external, privacy-sensitive, or security-critical actions.

“100% autonomous” cannot be guaranteed on Android. The OS, permissions, network, battery restrictions, app UI changes, root policy, and third-party apps can prevent an action. The product target is **maximum reliable autonomy within measured capabilities and user-approved boundaries**.

## Architecture to build toward

1. **Conversation Gateway** — wake word, live audio, barge-in, transcription, language detection, turn management.
2. **Context & Memory Service** — short-term context, confirmed preferences, project memory, device state, task history, retention controls.
3. **Planner / Orchestrator** — decomposes goals, selects tools, maintains a typed task graph, handles dependencies, checkpoints, deadlines, retries, and cancellation.
4. **Capability Registry** — every tool has a stable ID, description, argument schema, permission requirements, risk level, timeout, supported Android versions, verification method, and rollback strategy.
5. **Policy & Consent Engine** — allow / confirm / deny, exact-action consent, permission checks, app allowlists, protected paths, rate limits, and audit trail.
6. **Typed Execution Adapters** — Android APIs first; Accessibility for UI-only tasks; root adapter only where required; Termux/Kali as isolated optional adapters.
7. **Verification & Recovery** — check state after every action, distinguish attempted from completed, retry only idempotent steps, and stop on ambiguous state.
8. **Knowledge & Retrieval** — user-authorized web search, local document search, app-specific knowledge, and source citations for factual answers.
9. **Observability** — task timeline, tool call records, errors, permission status, latency, model usage, and diagnostics.
10. **Extension System** — signed/verified skill packages with explicit permissions; never execute arbitrary downloaded code as root.

## Pages to add to the app

| Page | What it should contain |
|---|---|
| 1. Home / Command Center | Live mic state, current task, quick command, root and permission status, stop/cancel button. |
| 2. AI Brain & Models | Provider, model selection, latency, fallback, token/usage estimates, API connection test. |
| 3. Live Voice | Wake word, language, voice, interruption, echo control, listening mode, microphone privacy indicator. |
| 4. Device Control | Wi-Fi, Bluetooth, volume, brightness, flashlight, battery saver, screenshot, measured device status. |
| 5. App & Screen Automation | Installed app catalog, supported actions, accessibility status, task preview, app allowlist. |
| 6. Files & Gallery | Search, recent files, media picker, protected folders, operation history, recycle/undo where possible. |
| 7. Network & Connectivity | Current network, Wi-Fi scan, DNS, gateway, adapter/driver status, diagnostics. |
| 8. Notifications & Messaging | Notification sources, privacy levels, readout policy, auto-reply OFF by default, exact message preview. |
| 9. Memory & Personalization | View, edit, export, forget, retention period, confirmed vs inferred memory labels. |
| 10. Skills & Tool Store | Installed skills, permissions requested, source, version, enable/disable, update verification. |
| 11. Automations & Scheduler | Routines, triggers, schedule, conditions, run history, pause/resume, failure notification. |
| 12. Security & Permissions | Per-feature permissions, root status, accessibility, notification access, app allowlists, confirmation policy. |
| 13. Task History / Audit Log | Every goal, plan, tool, confirmation, result, failure, duration, and cancellation. |
| 14. Diagnostics & Self-Test | Microphone, TTS, Gemini, root, accessibility, storage, network, database, background service, test export. |
| 15. Integrations | Termux, Kali, YouTube, browser, calendar, email, maps/weather, cloud storage; each shown as connected or unavailable. |

## Tool integrations to prioritize

### Phase A — first-party Android capabilities

- `AlarmClock`, `MediaStore`, `ContactsContract`, `PackageManager`, `AudioManager`, `CameraManager`, `ConnectivityManager`, `NotificationListenerService`, `MediaSessionManager`, `WorkManager`, `AlarmManager`, `AccessibilityService`.
- Add wrappers for clipboard, share sheet, calendar intents, maps navigation intents, media controls, app launch, app info, battery and storage diagnostics.
- Prefer typed Android APIs over raw shell whenever possible.

### Phase B — AI and knowledge

- Gemini Live / streaming conversation adapter with interruption and session recovery.
- A provider interface so Gemini is not hard-coded as the only model; optional provider adapters can be added without changing the planner.
- Web search adapter with source URLs and freshness timestamps.
- Local file/document retrieval with user-selected folders and clear indexing controls.
- Offline fallback for simple commands and local knowledge, subject to device RAM/CPU capability.

### Phase C — optional companion integrations

- Termux:API for supported local Android integrations.
- Termux task adapter and Kali NetHunter adapter as separate, capability-checked environments.
- Browser automation adapter using Android intents/accessibility; do not bypass login, MFA, CAPTCHA, or app security.
- Calendar, email, cloud drive, and maps/weather through explicit OAuth-based integrations or official APIs.

### Phase D — verified skill ecosystem

- A signed skill manifest with name, publisher, version, capabilities, permission declarations, network domains, and risk level.
- Static validation and sandboxing; no downloaded script may receive unrestricted root by default.
- Skill install/update requires user review; remove/disable is always available.

## Autonomy levels

- **Level 0 — Answer:** explain, summarize, translate, search knowledge.
- **Level 1 — Read:** inspect device/app state and return measured facts.
- **Level 2 — Reversible local action:** open app, set volume, brightness, timer, routine; execute after clear user intent.
- **Level 3 — External communication:** send message, post, email, share; show exact target/content and obtain per-action confirmation.
- **Level 4 — Destructive/security-sensitive:** delete, uninstall, raw root command, change security settings, access protected data; require exact confirmation and enforce hard-deny boundaries.
- **Never autonomous:** bypass device lock/authentication, extract credentials, defeat app security, execute untrusted downloaded code as root, or wipe/flash/modify critical partitions.

## Required reliability rules

- Never claim success from an issued command alone; verify the resulting state.
- Keep one task owner and one active destructive action at a time.
- Each confirmation is bound to one exact tool + argument hash + short expiry; a “yes” to a clarification must never authorize an action.
- Do not repeat non-idempotent actions after timeout unless the outcome is known.
- Use idempotency keys for message sending, posting, purchases, and other external actions where supported.
- Every tool declares its permission requirements and preflight checks.
- Stop on CAPTCHA, MFA, payment, identity verification, lock-screen authentication, or ambiguous UI.
- All autonomous behavior must have a global pause/stop control and a visible microphone indicator.
- Sensitive notification content stays local unless the user explicitly enables a defined processing path.
- Auto-reply stays OFF until the user opts in and sees the policy.

## Delivery plan

1. **Stabilize v23:** compile, run all unit tests, add missing policy tests, test on an emulator, then test on the exact rooted phone and Android build.
2. **Split large modules:** extract `VoiceSessionController`, `IntentRoutingService`, `GeminiProvider`, `TaskOrchestrator`, `ToolCatalog`, and `PermissionCenter` while preserving behavior.
3. **Capability registry:** replace tool-name-only descriptions with typed schemas, permission metadata, risk levels, verification and timeout contracts.
4. **Multi-page Control Center:** add the pages above using a navigation graph and view models; do not rewrite the existing working dashboard in one pass.
5. **Reliability:** persistent task graph, resumable checkpoints, idempotency, structured logs, offline fallback, and diagnostics.
6. **Integrations:** implement Android-native adapters first, then optional Termux/Kali and official cloud integrations.
7. **Release hardening:** backend API-key proxy, key rotation, release signing, ProGuard/minification validation, privacy review, permission rationale, and regression testing.
