# Pushin Mail Mobile

Mobile companion app for [`@pushin-mail/core`](https://github.com/Pushin-Mail/core).

## Status

Governance, review, security, and architecture conventions are configured; the mobile app scaffold has not yet been initialized (`.gitignore` currently includes Android/Gradle, iOS signing, and local `.env` ignores).

## Scope & Principles

- **Self-deploy & flat developer cost:** Runs on-device or connects to a user's self-hosted `@pushin-mail/core` deployment using BYO credentials and models.
- **Official APIs only:** Uses official APIs and standard protocols — no ToS-breaking bridges, user-token self-bots, or OS notification scraping (including Android `NotificationListenerService`).
- **Deterministic first, AI second:** Pre-rules, quiet hours, persistent SQLite chat burst buffering, and optional on-device decision models gate LLM calls, and urgent items deliver grouped native alerts.

## Documentation & Governance

- [Documentation Index](./docs/README.md) — glossary, cross-repo architecture, and testing/review conventions.
- [`@pushin-mail/core` Mobile Runtime SDK Bridge](https://github.com/Pushin-Mail/core/blob/main/docs/user/connectors-and-sdk.md#mobile-runtime-sdk-bridge) — core runtime ports, OS mappings, and notification collapsing contracts.
- [CONTRIBUTING.md](./CONTRIBUTING.md) — PR workflow, evidence packets, and standards.
- [REVIEW.md](./REVIEW.md) — risk tiers, invariants, and clean-context review policy.
- [SECURITY.md](./.github/SECURITY.md) — private vulnerability reporting and mobile security boundaries.
