# Glossary

Shared vocabulary across Pushin Mail Mobile. Cross-repo boundaries and OS port constraints live in [01_architecture.md](./01_architecture.md). For core pipeline terms (`MessageEnvelope`, `EnvelopeBatch`, `MessageSource`, `ConversationBuffer`, `PromptProfile`, model cascade, `TenantContext`, `SecretVault`), see the [`@pushin-mail/core` Glossary](https://github.com/Pushin-Mail/core/blob/main/docs/internals/00_glossary.md).

## Mobile architecture

| Term | Meaning |
|------|---------|
| `@pushin-mail/core` | Companion portable triage core repo (`Pushin-Mail/core`) defining canonical envelopes, rules, prompts, buffering, connectors, and mobile bridge contracts. |
| `official-API scope` | Self-deploy flat-developer-cost boundary using official APIs and standard protocols only (full rules in [01_architecture.md#official-api-scope](./01_architecture.md#official-api-scope)). |
| On-device direct sync | Pulling official-API email or chat directly inside OS background tasks (`WorkManager` / `BGAppRefreshTask`) so tokens and message contents stay on the device. |
| Silent-push wakeup | Metadata-only silent wakeup push (data-only FCM or APNs `content-available: 1`) that triggers background sync without continuous polling or carrying message bodies. |
| OS secret store | Hardware-backed credential storage backing `SecretVault`: Android Keystore / EncryptedSharedPreferences or iOS Keychain. |
| Thread collapsing / `local-mobile` | In-place alert replacement and grouping keyed by `groupKey`, `threadId`, and `collapseId` so repeated updates for one thread coalesce cleanly. |

## Verification and review

| Term | Meaning |
|------|---------|
| **offline** | Deterministic mocked checks run locally and in CI with zero live network, account, or push-gateway calls. |
| **live** | Real device or emulator, real OS background scheduler, real AI provider, real transport, and real push delivery. |
| **synthetic** | Fake domains, payloads, and dummy credentials (`example.com`, `test-token`) used in tests, logs, and examples. |
| **canary** | Isolated test build wired to disposable test accounts and push channels for **live** verification. |
| **`green` / `red`** | Binary observable outcome: check passes or positive probe delivers (`green`); check fails or auth/noise/suppression probe rejects or stays silent (`red`). |
| **risk tier** | Highest modified path tier (`Tier 0`, `Tier 1`, or `Tier 2`) defined in [REVIEW.md#risk-tiers](../../REVIEW.md#risk-tiers). |
| **clean-context review** | Independent read-only review pass run in a separate session or subagent against [REVIEW.md](../../REVIEW.md). |
| **evidence packet** | Sanitized verification output attached to a PR or handoff citing exact command counts, tests, **risk tier**, and doc updates. |
| **sign-off** | Exit gate confirming every probe in a **live** **canary** runbook passes **`green` / `red`** with cleanup verified. |
