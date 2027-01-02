# Jarvis v24 — Control Center & Tool Safety Update

## What changed in this increment

1. Added a live Agent Tool Catalog dialog to the existing dashboard. The new terminal icon opens a searchable, risk-filterable list generated from the actual `AgentTools` registry, not a separately hard-coded list.
2. Added tool metadata (`name`, category, argument summary, description, risk class, confirmation indicator) for the Control Center and AI prompt.
3. Updated the agent's tool prompt to include risk labels and confirmation indicators through `AgentTools.describe()`.
4. Hardened `files.delete_many`: batches above 50 paths, duplicate paths, and protected/invalid paths are rejected before any deletion begins. The tool no longer silently truncates a request to 50 entries.
5. Added unit tests for catalog metadata and oversized/duplicate delete batches.
6. Bumped Android version metadata to versionCode 23 / versionName 23.0.

## Verification performed

- `Guardrail.kt` compiled with the installed Kotlin compiler in a standalone smoke harness.
- Smoke checks passed for normal confirmation, protected-path rejection, >50-path rejection, and duplicate-path rejection.
- ZIP integrity will be checked after packaging.

## Not verified

- Full Android Gradle build and the complete unit-test suite could not run. Gradle 9.3.1 is not cached and this environment could not resolve `services.gradle.org` (`UnknownHostException`).
- Compose UI compilation, emulator tests, rooted-device tests, and actual device behavior remain unverified.
- The new Tool Catalog is implemented as a dashboard dialog, not yet as the full 15-screen navigation system.

## Remaining work for the next increments

1. Run Gradle build and all tests in an Android-capable environment; fix every compile/test failure.
2. Build a real navigation-based Control Center: Home, AI Brain, Live Voice, Device Control, App Automation, Files, Network, Notifications, Memory, Skills, Automation, Security, Activity, Diagnostics, Integrations.
3. Replace name-only tool definitions with strict typed argument schemas, permission preflight, timeout, idempotency, and post-action verification metadata.
4. Implement durable task graph/checkpoints and a user-visible Stop/Pause/Resume controller.
5. Add capability-specific permission screens and explain each Android permission before requesting it.
6. Implement official OAuth/API integrations (Calendar, Gmail, Maps, weather, web search) only after provider setup and user authorization.
7. Add backend proxy and per-user quota controls for Gemini; do not treat an API key on a rooted phone as secret.
8. Run compatibility tests on the target Android version, ROM, Magisk/root configuration, and accessibility state.

## Autonomy and safety boundary

Jarvis can plan and execute supported phone tasks, but it must not be described as 100% autonomous or guaranteed to control every app. App UI changes, Android restrictions, root policy, permissions, network availability, and OEM behavior can prevent actions. External communications, destructive changes, security settings, and other high-impact actions require explicit confirmation. Device lock authentication and security controls remain under the user's control.
