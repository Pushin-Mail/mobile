# Architecture

Durable cross-repo decisions, scope boundaries, and mobile OS constraints for Pushin Mail Mobile. For shared terms, see [00_glossary.md](./00_glossary.md).

## Repository boundary with `@pushin-mail/core`

Native iOS/Android builds, signing certificates, OS background schedulers, notification channels, on-device model runtimes (`LiteRT` / `ONNX Runtime` / `CoreML` / local LLMs), and app-store release cadences live in this repository so [`@pushin-mail/core`](https://github.com/Pushin-Mail/core) stays zero-build and simple to self-deploy. Triage semantics, pre-rule precedence, quiet-hours bypass, `MessageEnvelope` / `ConversationBuffer` / `PromptProfile` contracts, and alert grouping remain aligned with [`@pushin-mail/core` Architecture](https://github.com/Pushin-Mail/core/blob/main/docs/internals/01_architecture.md).

## Official-API scope

Supported mobile ingest modes follow [`connectors-and-sdk.md`](https://github.com/Pushin-Mail/core/blob/main/docs/user/connectors-and-sdk.md#mobile-runtime-sdk-bridge):

1. **On-device direct sync (preferred for privacy).** Sync official-API email and chat inside OS background tasks so tokens and message contents stay on the device. Note: Gmail `gmail.readonly` avoids Google OAuth Verification and annual CASA Tier 2 remote-server audits only under pure on-device processing, Testing mode (`<= 100` users), or Workspace Internal org-only apps.
2. **Stateless silent-push wakeup relay or self-hosted core.** Trigger background sync via silent FCM/APNs metadata pings, or pair directly with a user's self-hosted `@pushin-mail/core` deployment over its HTTP API.

Explicitly excluded from this repository: per-user developer-cost integrations, ToS-breaking or reverse-engineered adapters (e.g., Discord user-token self-bots, unofficial WhatsApp Web/Linked-Device bridges), and OS notification scraping (including Android `NotificationListenerService` and notification-forwarding relays).

## OS port mapping and Android Doze

Map `@pushin-mail/core` ports cleanly to native OS primitives:

| Port | Android | iOS |
|------|---------|-----|
| State & `ConversationBuffer` | SQLite persistent store & burst buffer | SQLite persistent store & burst buffer |
| `SecretVault` | Android Keystore / EncryptedSharedPreferences | Keychain Services |
| Stage 1 decision model | `LiteRT` / `ONNX Runtime` | `CoreML` |
| Stage 2 LLM | Local `llama.cpp` / `MLC-LLM`, Ollama, or BYO cloud | Local `llama.cpp` / `MLC-LLM`, Ollama, or BYO cloud |
| Local notifications (`local-mobile`) | `NotificationManager` (`channelId`, `groupKey`, replace tag) | `UNUserNotificationCenter` (`threadIdentifier`, `interruptionLevel`) |
| Background wakeup | Silent FCM + `WorkManager` | Silent APNs + `BGAppRefreshTask` |

Preserve thread grouping and in-place collapsing identifiers (`groupKey`, `threadId`, `collapseId`) and silent wakeup semantics (data-only FCM, APNs `content-available: 1`) across notification adapters and wakeups.

**Android Doze trap.** Android throttles volatile background timers under Doze. Persist pending chat bursts in SQLite immediately and schedule deferred flushes through `WorkManager` (`setExpedited` / `OneTimeWorkRequest`).

_Replace this note in place with the chosen mobile stack, module boundaries, and core bridge mechanism when the app scaffold lands._
