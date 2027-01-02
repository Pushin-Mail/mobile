# Pushin Mail Mobile

Mobile companion app for [`@pushin-mail/core`](https://github.com/Pushin-Mail/core).

## Status

Early development, with no usable release yet. The six-module Gradle project builds, and CI runs every offline check on `foss`, compiles `gms`, and runs the storage and keyword tests on Android emulators. Another CI job runs thousands of generated rules and messages through Core and the app and compares the results. The app stores data encrypted and shows grouped notifications, but it cannot connect to an account or server yet. Debug builds have a **Send test alerts** button.

## Build

You need JDK 21 or newer and the Android SDK (`ANDROID_HOME` or `local.properties`).

```sh
./gradlew :app:assembleFossDebug
./gradlew verifyOffline
```

## Scope & Principles

- **Android-first, KMP-ready dual-mode hub:** Runs standalone on-device accounts and paired self-hosted `@pushin-mail/core` servers inside one Alert Hub that never changes or deletes mail, using BYO credentials/models and flat developer cost.
- **F-Droid-clean `foss` default:** Zero Google Play Services or ML Kit in `foss`; real-time delivery via an on-demand standalone Foreground Service (with a clean-status-bar periodic mode) and companion UnifiedPush (with a built-in E2EE ntfy-compatible WebSocket fallback).
- **Official APIs only:** Uses official APIs and standard protocols — no ToS-breaking bridges, user-token self-bots, or OS notification scraping (including Android `NotificationListenerService`).
- **Deterministic first, AI second:** Pre-rules, quiet hours, persistent SQLCipher chat burst buffering, and a low-RAM Stage 1 local filter gate LLM calls, delivering grouped alerts on stable semantic channels.
- **Translatable by design:** Domain code emits stable codes and the UI renders them from standard Android string resources, with per-app language, right-to-left layouts, and a separate setting for AI summary language.
- **Agent-friendly setup and testing:** Config bundles prepared by an external AI agent apply only after the user confirms them and never contain secrets. Coding agents get an offline fixture build with language-independent UI selectors.

## Documentation & Governance

- [Documentation Index](./docs/README.md) — glossary, cross-repo architecture, and testing/review conventions.
- [`@pushin-mail/core` Mobile Runtime SDK Bridge](https://github.com/Pushin-Mail/core/blob/main/docs/user/connectors-and-sdk.md#mobile-runtime-sdk-bridge) — core runtime ports, OS mappings, and notification collapsing contracts.
- [CONTRIBUTING.md](./CONTRIBUTING.md) — PR workflow, evidence packets, and standards.
- [REVIEW.md](./REVIEW.md) — risk tiers, invariants, and clean-context review policy.
- [SECURITY.md](./.github/SECURITY.md) — private vulnerability reporting and mobile security boundaries.

## License

[Apache-2.0](./LICENSE)
