# Glossary

Shared vocabulary across Pushin Mail Mobile. Cross-repo boundaries and OS port constraints live in [01_architecture.md](./01_architecture.md). For core pipeline terms (`MessageEnvelope`, `EnvelopeBatch`, `MessageSource`, `ConversationBuffer`, `PromptProfile`, model cascade, `TenantContext`, `SecretVault`), see the [`@pushin-mail/core` Glossary](https://github.com/Pushin-Mail/core/blob/main/docs/internals/00_glossary.md).

## Mobile architecture

| Term | Meaning |
|------|---------|
| `@pushin-mail/core` | Companion portable triage core repo (`Pushin-Mail/core`) defining canonical envelopes, rules, prompts, buffering, connectors, and mobile bridge contracts. |
| `official-API scope` | Self-deploy flat-developer-cost boundary using official APIs and standard protocols only (full rules in [01_architecture.md#official-api-scope](./01_architecture.md#official-api-scope)). |
| On-device direct sync | Pulling official-API email or chat directly inside OS background tasks (`WorkManager` / `BGAppRefreshTask`) so tokens and message contents stay on the device. |
| Silent-push wakeup | Metadata-only fallback ping (`type: "wakeup"` over UnifiedPush / E2EE ntfy WebSocket, APNs `content-available: 1` on iOS, or optional future `gms` FCM) telling the client to fetch an oversized alert over HTTPS; distinct from inline `<= 3800`-byte E2EE alerts and standalone Foreground Service persistent streams. |
| OS secret store | Hardware-backed credential storage backing `SecretVault`: Android Keystore (available after first boot unlock) or iOS Keychain. |
| Thread collapsing / `local-mobile` | In-place alert replacement and grouping keyed by `groupKey`, `threadId`, and `collapseId` so repeated updates for one thread coalesce cleanly. |
| Conformance fixtures | Canonical `@pushin-mail/core` JSON test vectors (`conformance/`) copied verbatim and SHA-256 pinned in `conformance/conformance-version.json` to keep Kotlin `:core-domain` behavior aligned offline. |
| `foss` / `gms` flavor | Build-flavor split keeping `foss` 100% free of Google Play Services / ML Kit for F-Droid and GitHub Releases while letting an optional `gms` flavor plug vendor adapters (e.g., AICore / Gemini Nano) behind Kotlin ports. |
| `PriorityMapper` | Single config-driven mapper translating `@pushin-mail/core` priorities and `quietHoursOverride` flags onto stable semantic Android notification channels (`critical_alert`, `urgent_alert`, `quiet_alert`, `background_sync`). |
| UnifiedPush | Open, FOSS Android push specification (`ntfy` / `Sunup`) delivering companion wakeups without Play Services; paired with a built-in E2EE ntfy-compatible WebSocket fallback when no distributor app is installed. |
| Companion E2EE | AES-256-GCM push payload encryption (AAD `v1:<deviceId>`, per-device key exchanged via QR pairing) ensuring untrusted push relays see only opaque ciphertext, falling back to an encrypted wakeup + `GET /alerts/:id` in companion mode (or body truncation in standalone fan-out) when the serialized wire envelope exceeds 3,800 bytes. |
| `responseLanguage` | Setting for the language of AI-written `reason` and `summary` text: `"auto"` (follow the message's own language) or an explicit BCP-47 locale. Independent of the UI language. |
| Config bundle | Versioned, secret-free description of desired rules, quiet hours, `PromptProfile`, AI preferences, sources, and notifiers, often prepared by an external AI agent and applied on mobile only after the user confirms (see [01_architecture.md#agent-prepared-setup](./01_architecture.md#agent-prepared-setup)). |

## Verification and review

| Term | Meaning |
|------|---------|
| **offline** | Deterministic mocked checks run locally and in CI with zero live network, account, or push-gateway calls. |
| **live** | Real device or emulator, real OS background scheduler, real AI provider, real transport, and real push delivery. |
| **synthetic** | Fake domains, payloads, and dummy credentials (`example.com`, `test-token`) used in tests, logs, and examples. |
| Fixture mode | Debug/test-only build that runs the full app **offline** on fakes and fixed data so agents and tests see the same screens every time; absent from release builds (see [02_testing-and-review.md](./02_testing-and-review.md#fixture-mode-and-agent-driven-ui-checks)). |
| Pseudolocale | Generated test language (`en-XA`, `ar-XB`) that exposes hardcoded, truncated, or wrongly mirrored text without real translations. |
| **canary** | Isolated test build wired to disposable test accounts and push channels for **live** verification. |
| **`green` / `red`** | Binary observable outcome: check passes or positive probe delivers (`green`); check fails or auth/noise/suppression probe rejects or stays silent (`red`). |
| **risk tier** | Highest modified path tier (`Tier 0`, `Tier 1`, or `Tier 2`) defined in [REVIEW.md#risk-tiers](../../REVIEW.md#risk-tiers). |
| **clean-context review** | Independent read-only review pass run in a separate session or subagent against [REVIEW.md](../../REVIEW.md). |
| **evidence packet** | Sanitized verification output attached to a PR or handoff citing exact command counts, tests, **risk tier**, and doc updates. |
| **sign-off** | Exit gate confirming every probe in a **live** **canary** runbook passes **`green` / `red`** with cleanup verified. |
