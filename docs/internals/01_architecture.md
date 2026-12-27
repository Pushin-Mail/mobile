# Architecture

Durable cross-repo decisions, module boundaries, and mobile OS constraints for Pushin Mail Mobile. For shared vocabulary, see [00_glossary.md](./00_glossary.md); for local AI memory and benchmark bars, see [03_local-ai-cascade.md](./03_local-ai-cascade.md).

## Repository boundary and conformance parity

Native Android/iOS builds, signing, OS background schedulers, notification channels, on-device model runtimes, and app-store release cadences live in this repository so [`@pushin-mail/core`](https://github.com/Pushin-Mail/core) stays zero-build and simple to self-deploy.

- **Stack & iOS path:** Android-first Kotlin + Jetpack Compose with a KMP-ready pure Kotlin `:core-domain` module (iOS reuses `:core-domain` and adds thin iOS OS adapters).
- **Deterministic parity:** Canonical `conformance/` JSON vectors owned by `@pushin-mail/core` are copied verbatim and SHA-256 pinned in `conformance/conformance-version.json` (see [02_testing-and-review.md#cross-repo-conformance-tests](./02_testing-and-review.md#cross-repo-conformance-tests)).
- **Companion wire contract:** Companion HTTP routes (`/mobile/pair`, `/mobile/devices`, `/alerts`) and AES-256-GCM E2EE push framing are owned by [`@pushin-mail/core` Mobile Companion Contract](https://github.com/Pushin-Mail/core/blob/main/docs/internals/06_mobile-companion-contract.md).

## Module boundaries and `foss` / `gms` flavors

| Module | Responsibility | Constraint |
|--------|----------------|------------|
| `:core-domain` | Envelopes, pre-rules, quiet hours, `ConversationBuffer`, `PromptProfile`, cascade orchestration, `PriorityMapper`, formatting | Pure Kotlin (`commonMain`-ready); zero Android imports; JVM tests load root `conformance/` |
| `:core-data` | Encrypted persistence (`Room` + `SQLCipher`), `SecretVault` port + Android Keystore, settings/alert repositories | Background keys available after first boot unlock |
| `:connectors` | Ktor Client, `IMAP/IDLE` TLS sockets, `JMAP`, `MS Graph`, `Gmail` REST + AppAuth-Android PKCE, `Matrix /sync`, companion HTTP client, UnifiedPush & built-in E2EE ntfy WebSocket subscriber | Official APIs and standard protocols only |
| `:ai-runtime` | Stage 1 low-RAM classifier port and Stage 2 LLM port (BYO Cloud, LAN Ollama, opt-in local LLM plugin) | See [03_local-ai-cascade.md](./03_local-ai-cascade.md) |
| `:app` | Jetpack Compose (Material 3), Foreground Service, `WorkManager`, `NotificationManager`, smart app handoff, FOSS CameraX + ZXing QR scanner | Thin UI delegating rules and state to lower modules |

**Flavor strategy.** Default `foss` flavor uses 100% FOSS dependencies (zero Google Play Services / ML Kit) for F-Droid main-repo reproducibility and GitHub Releases. Vendor hooks (`Stage2LlmProvider`, `PushTransport`) stay behind Kotlin interfaces so an optional `gms` flavor (for example, Android AICore / Gemini Nano on supported flagships) plugs in without breaking `foss`.

## Official-API scope

Built-in integrations stay strictly on official APIs, standard protocols, and flat developer cost (BYO credentials/models or user-hosted `@pushin-mail/core`).

- **v1 standalone connectors:** `IMAP/IDLE` (app password or XOAUTH2 — universal email, zero vendor review), `JMAP`, `Microsoft Graph (Mail.Read)`, `Gmail (gmail.readonly` on-device OAuth — BYO Client ID / Testing mode during alpha; Google's free on-device Restricted Scope Verification before public release), and `Matrix (/sync)`. `Telegram MTProto` works via companion mode in v1 and lands standalone post-v1.
- **Google CASA trap:** `gmail.readonly` triggers annual CASA Tier 2 audits only when message data traverses a remote developer server. Keep Gmail OAuth tokens and mail processing strictly on-device in standalone mode.
- **Exclusions:** Per-user developer-cost integrations, ToS-breaking or reverse-engineered adapters (e.g., Discord user-token self-bots, unofficial WhatsApp Web/Linked-Device bridges), and OS notification scraping (including Android `NotificationListenerService` and notification-forwarding relays).

## Unified dual-mode (`Sources / Workspaces`), Alert Hub, and fan-out

- **Single-user, multi-account:** Standalone accounts and paired self-hosted `@pushin-mail/core` servers coexist as sources feeding one unified Alert Hub feed (urgent alerts plus toggleable suppressed/audit log, one-tap rule tuning, and smart external-app handoff; schemas stay extensible for future reader/action features).
- **Settings ownership:** Standalone sources share device-local rules, `PromptProfile`s, and quiet hours; each paired companion server manages its own remote settings (rendering server-returned `orgLockedPolicies` read-only). Offer explicit one-tap rule copy/export between local and server rather than fragile two-way auto-merge.
- **One-way multi-device fan-out (no inbound server in v1):** Standalone mode can dispatch urgent alerts to outbound notifiers (`ntfy`, Pushover, Telegram, webhook) and to Pushin Mail Mobile on other devices (Device A scans Device B's receive-only QR code and pushes AES-256-GCM E2EE alerts over UnifiedPush/ntfy, truncating bodies to fit the `3800`-byte wire envelope since Device A exposes no `GET /alerts/:id` server). Keep dispatch behind a clean port so an opt-in LAN/Tailscale embedded Ktor server can land post-v1.

## Real-time (< 1 min) delivery, Android Doze, and onboarding

- **Standalone transport:** Hold persistent official-API connections (`IMAP/IDLE`, `JMAP EventSource`, `Matrix /sync`) inside a single low-priority Android Foreground Service with a silent ongoing status notification. `WorkManager` handles REST-only fallback and retries.
- **Android Doze trap:** Android throttles volatile background timers under Doze. Persist pending `ConversationBuffer` chat bursts immediately in SQLCipher and schedule deferred flushes via `WorkManager` (`setExpedited` / `OneTimeWorkRequest`).
- **Companion transport:** Use **UnifiedPush** (`ntfy` / `Sunup` / self-hosted ntfy) **plus** a built-in E2EE ntfy-compatible WebSocket subscriber fallback so non-technical users get instant push from Cloudflare Workers, Node.js, or Docker without Play Services or installing a second distributor app.
- **Non-technical onboarding:** Bundle ISPDB/provider auto-discovery for zero-host-typing setup, allow zero-API-key instant start (starter `PromptProfile` presets, deterministic rules, Stage 1 local filter, and offline sample dry-run), and present a plain-language Notifications + Unrestricted Battery permission checklist.

## Semantic notification channels and `PriorityMapper`

Android locks a `NotificationChannel`'s sound and importance to user preferences once created, and `@pushin-mail/core`'s `0..3` priority scale is not finalized. Key channels to stable semantic delivery behaviors (`critical_alert`, `urgent_alert`, `quiet_alert`, `background_sync`) mapped through one config-driven `PriorityMapper` so future priority-scale revisions never churn channel IDs.

Preserve `groupKey`, `threadId`, and `collapseId` for in-place collapsing, smart handoff intents to the user's native mail/chat app, and inline `"Not Urgent"` / `"Mute Thread"` actions.

## Encrypted retention, Keystore trap, and degraded mode

- **SQLCipher retention (30-day rolling, configurable):** Retain full bounded `bodyText` (up to `maxBodyLength`) for urgent alerts (preserving `summarize: false` parity) and active pending `ConversationBuffer` bursts; retain metadata, triage reason, and a ~200-char preview snippet for suppressed audit entries.
- **Keystore locked-screen trap:** Background keys (SQLCipher DB key, account OAuth/IMAP credentials, E2EE device keys) must be hardware-backed and available **after first boot unlock**. Keep `setUserAuthenticationRequired(true)` off background keys so locked-screen sync and push decryption keep running; apply `BiometricPrompt` strictly as an optional UI-entry lock.
- **Degraded-mode resilience:** Retry transient network drops with `WorkManager` exponential backoff. When Stage 2 Cloud AI is unreachable or out of quota, fall back automatically to deterministic rules + Stage 1 local filter (tagged `"Local fallback"`) and fire a single deduplicated **System Health** notification so auth or quota failures stay visible without alert storms.

## OS port mapping

| Port | Android (v1) | iOS (planned KMP shell) |
|------|--------------|-------------------------|
| Domain & triage parity | `:core-domain` (pure Kotlin + pinned `conformance/`) | Shared `:core-domain` (`commonMain`) |
| State & `ConversationBuffer` | `Room` + `SQLCipher` | SQLite (`SQLCipher` / native driver) |
| `SecretVault` | Android Keystore (after first unlock) | Keychain Services (after first unlock) |
| Stage 1 decision model | Lazy `mmap` Model2Vec / LiteRT CPU (see [03_local-ai-cascade.md](./03_local-ai-cascade.md)) | `CoreML` / Model2Vec |
| Stage 2 LLM | BYO Cloud, LAN Ollama, opt-in `llama.cpp` / `LiteRT-LM` (`gms`: AICore/Gemini Nano) | BYO Cloud, LAN Ollama, opt-in `llama.cpp` / `CoreML` |
| Local notifications (`local-mobile`) | `NotificationManager` (semantic channels, `groupKey`, replace tag) | `UNUserNotificationCenter` (`threadIdentifier`, `interruptionLevel`) |
| Background wakeup | Foreground Service + `WorkManager` / UnifiedPush (+ E2EE ntfy WebSocket) | Silent APNs + `BGAppRefreshTask` |
