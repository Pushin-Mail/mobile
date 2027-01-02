# Pushin Mail Mobile

Mobile companion app for [`@pushin-mail/core`](https://github.com/Pushin-Mail/core).

## Status

Architecture, governance, security policies, and SHA-pinned `@pushin-mail/core` conformance fixtures (`conformance/`) are in place. Next up: scaffolding the 5-module Kotlin + Jetpack Compose Gradle project (`foss` default flavor for GitHub Releases and F-Droid) and running the Track 1 local AI benchmark spike.

## Scope & Principles

- **Android-first, KMP-ready dual-mode hub:** Runs standalone on-device accounts and paired self-hosted `@pushin-mail/core` servers inside one read-only Alert Hub using BYO credentials/models and flat developer cost.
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
