# Jarvis Voice Assistant — v23 working source

Root-enabled Android voice assistant using Gemini for language understanding and planning, with Android-native, Accessibility, and optional root-backed execution engines.

## Main architecture

- `service/` — foreground voice service, notification listener, accessibility service, automation service.
- `ai/` — Gemini model requests and speech transcription.
- `brain/` — intent routing, context, memory, privacy classification, notification and reply policy.
- `agent/` — autonomous tool loop, 43-tool registry, execution guardrails.
- `engine/` — device, root, app, screen, file, gallery, network, media, alarm/timer, Termux and Kali adapters.
- `executor/` — intent and root execution layers.
- `skills/` and `learning/` — custom skills and language/style adaptation.
- `data/` — Room persistence.
- `ui/` — current dashboard and core visualisation.

## Build

Open the project in Android Studio with a compatible Android Gradle Plugin toolchain and Android SDK 36.1, then run:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

The wrapper is configured for Gradle 9.3.1. The provided source archive does not include a production signing key, `.env`, or `google-services.json`. Add required local configuration without committing secrets.

## Important safety and platform notes

- Root access does not bypass Android permissions, SELinux, OEM restrictions, or third-party app security.
- Agent and legacy direct-intent raw-shell calls, message sending, screen automation, app installation, file mutations and other high-impact actions require confirmation or are denied. Device lock PINs are never stored or entered by Jarvis.
- Automatic notification replies are OFF by default and must be explicitly enabled.
- Microphone permission is requested only after the user taps Start; sensitive feature permissions are not silently granted by root setup. Always-on microphone mode is opt-in.
- Do not use Jarvis to bypass lock-screen authentication or execute untrusted downloaded code as root.

See `JARVIS_V23_AUDIT_REPORT.md` for source-level findings and `JARVIS_AUTONOMY_BLUEPRINT.md` for the target architecture, pages, integrations, and staged roadmap.


## v24 update

The dashboard now includes a live Agent Tool Catalog with search and risk filters. Bulk file deletion rejects more than 50 entries, duplicate paths, and protected paths before changing files. See `JARVIS_V24_CHANGE_REPORT.md` for scope and verification limits.
