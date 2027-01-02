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
| `:core-domain-common` | Compiles the `:core-domain` sources as common Kotlin for two targets, so a JVM or Android API in them fails the build | No code or dependents of its own |
| `:core-data` | Encrypted persistence (`Room` + `SQLCipher`), `SecretVault` port + Android Keystore, settings/alert repositories | Background keys available after first boot unlock |
| `:connectors` | Ktor Client, `IMAP/IDLE` TLS sockets, `JMAP`, `MS Graph`, `Gmail` REST + AppAuth-Android PKCE, `Zoho Mail` REST, `Matrix /sync`, companion HTTP client, UnifiedPush & built-in E2EE ntfy WebSocket subscriber | Official APIs and standard protocols only |
| `:ai-runtime` | Stage 1 low-RAM classifier port and Stage 2 LLM port (BYO Cloud, LAN Ollama, opt-in local LLM plugin) | See [03_local-ai-cascade.md](./03_local-ai-cascade.md) |
| `:app` | Jetpack Compose (Material 3), Foreground Service, `WorkManager`, `NotificationManager`, smart app handoff, FOSS CameraX + ZXing QR scanner | Thin UI delegating rules and state to lower modules |

**Build identity.** The application ID is `io.github.pushinmail.mobile`, a namespace the project controls through its GitHub organization. `gms` adds `.gms` and debug builds add `.debug`, so they never open the release app's database. `minSdk` 26 is the first release with notification channels, so alert delivery needs no second code path. Only `:app` has flavors: the library modules are shared, and the build rejects Google Play Services, Firebase, ML Kit, and Play Core on every non-`gms` classpath.

**Flavor strategy.** Default `foss` flavor uses 100% FOSS dependencies (zero Google Play Services / ML Kit) for F-Droid main-repo reproducibility and GitHub Releases. Vendor hooks (`Stage2LlmProvider`, `PushTransport`) stay behind Kotlin interfaces so an optional `gms` flavor (for example, Android AICore / Gemini Nano on supported flagships) plugs in without breaking `foss`.

## Official-API scope

Built-in integrations stay strictly on official APIs, standard protocols, and flat developer cost (BYO credentials/models or user-hosted `@pushin-mail/core`).

- **v1 standalone connectors.** Request read-only scopes wherever the provider offers them; Gmail and Outlook always stay read-only. Where a provider offers only full access, accept it and say so at sign-in. Whatever the granted scope, the app never changes or deletes mail:
  - **Gmail / Google Workspace:** REST API `gmail.readonly` only (never IMAP `XOAUTH2`, which requires full read/write `https://mail.google.com/`). Built-in mobile Google OAuth enforces **local-only triage** (deterministic rules + Stage 1 local filter + on-device LLM / LAN Ollama) to preserve Google's pure on-device CASA exemption. Users who want Cloud AI on Gmail connect via **Gmail App Password (`IMAP/IDLE`)** or a **BYO Google Cloud Client ID** (Testing mode expires refresh tokens every 7 days — show that warning upfront).
  - **Outlook / Hotmail / Live / Microsoft 365:** Microsoft Graph `Mail.Read` + `offline_access` via public-client AppAuth PKCE (never IMAP `XOAUTH2`).
  - **Fastmail & generic JMAP:** Zero-registration native JMAP OAuth PKCE (private-use/loopback redirect URI), which grants full mail access because Fastmail has no read-only OAuth scope (`readOnly: false` in the catalog, disclosed at sign-in), or a read-only JMAP API token, plus `.well-known/jmap` discovery for Stalwart/Cyrus.
  - **Zoho Mail:** Multi-region OAuth PKCE (`.com`, `.eu`, `.in`, `.com.au`, `.jp`, `.ca`) using read-only REST (`ZohoMail.messages.READ`, `ZohoMail.accounts.READ`, `ZohoMail.folders.READ`, polling only) or Zoho App Password (`IMAP/IDLE`).
  - **Apple iCloud Mail, Yahoo Mail, AOL Mail, & generic IMAP:** Guided App-Specific Password + `IMAP/IDLE` (`EXAMINE` + `BODY.PEEK[]`) — Apple offers no third-party IMAP OAuth, and Yahoo restricts third-party mail OAuth scopes to vetted partners. Yandex, Mail.ru, GMX, Web.de, Migadu, Mailbox.org, Posteo, and Purelymail ship as curated presets inside `conformance/email-providers.json`.
  - **Chat:** `Matrix (/sync)`. `Telegram MTProto` works via companion mode in v1 and lands standalone post-v1.
- **Google CASA trap:** `gmail.readonly` triggers annual CASA Tier 2 audits whenever message data traverses a remote developer server (or is sent from a built-in Google OAuth client to a third-party cloud LLM). Keep built-in mobile Google OAuth tokens, fetching, and AI triage strictly on-device.
- **Exclusions & unavailable direct sign-in:** Proton Mail requires the desktop-only Bridge (supported on self-hosted Node/Docker `@pushin-mail/core`, unavailable on standalone mobile); Tuta and HEY expose no official third-party mail API. Also exclude per-user developer-cost integrations, ToS-breaking or reverse-engineered adapters (e.g., Discord user-token self-bots, unofficial WhatsApp Web/Linked-Device bridges), and OS notification scraping (including Android `NotificationListenerService` and notification-forwarding relays).

## Unified dual-mode (`Sources / Workspaces`), Alert Hub, and fan-out

- **Single-user, multi-account:** Standalone accounts and paired self-hosted `@pushin-mail/core` servers coexist as sources feeding one unified Alert Hub feed (urgent alerts plus toggleable suppressed/audit log, one-tap rule tuning, and smart external-app handoff; schemas stay extensible for future reader/action features).
- **Settings ownership:** Standalone sources share device-local rules, `PromptProfile`s, and quiet hours; each paired companion server manages its own remote settings (rendering server-returned `orgLockedPolicies` read-only). Offer explicit one-tap rule copy/export between local and server rather than fragile two-way auto-merge.
- **One-way multi-device fan-out (no inbound server in v1):** Standalone mode can dispatch urgent alerts to outbound notifiers (`ntfy`, Pushover, Telegram, webhook) and to Pushin Mail Mobile on other devices (Device A scans Device B's receive-only QR code and pushes AES-256-GCM E2EE alerts over UnifiedPush/ntfy, truncating bodies to fit the `3800`-byte wire envelope since Device A exposes no `GET /alerts/:id` server). Keep dispatch behind a clean port so an opt-in LAN/Tailscale embedded Ktor server can land post-v1.

## Real-time (< 1 min) delivery, Android Doze, and onboarding

- **Standalone transport:** Run the single Android Foreground Service (`foregroundServiceType="specialUse"` — Android 15 enforces a 6-hour/24h cap on `dataSync`; `targetSdk >= 34` requires `FOREGROUND_SERVICE_SPECIAL_USE` and `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, and Google Play scrutinizes `specialUse` for any future Play-distributed `gms` build) **on demand only** when at least one active source holds a persistent socket (`IMAP/IDLE`, `JMAP EventSource`, `Matrix /sync`) in **Instant (`< 1 min`)** mode, or when the companion E2EE ntfy-compatible WebSocket fallback is active. Persistent-socket accounts default to **Instant (`< 1 min`)**, with a Settings/onboarding toggle to switch to **Clean status bar (Periodic)** (`WorkManager`) for zero persistent notification. REST-only standalone connectors (`Gmail` REST, `MS Graph`, `Zoho` REST) and retries run via `WorkManager` (plus foreground refresh) with **zero Foreground Service and zero persistent notification**.
- **Android Doze trap:** Android throttles volatile background timers under Doze. Persist pending `ConversationBuffer` chat bursts immediately in SQLCipher and schedule deferred flushes via `WorkManager` (`setExpedited` / `OneTimeWorkRequest`). A flush first claims its messages with a stored lease. If the process dies mid-flush, the next worker sends them again, in order, once the lease expires, so delivery is at least once and alert IDs must stay stable across retries. Leases and due times use the wall clock, so a time more than twice the longest possible wait ahead means the clock moved back and counts as due now. The margin keeps a worker that read the clock slightly earlier from taking a live claim.
- **Companion transport:** Use **UnifiedPush** (`ntfy` / `Sunup` / self-hosted ntfy) — or optional `gms` FCM — so Pushin Mail runs **zero Foreground Service** and keeps its status bar icon and badge clean until an urgent alert arrives (when no standalone persistent-socket source is in Instant mode and the WebSocket fallback is off). Keep a built-in E2EE ntfy-compatible WebSocket subscriber fallback (sharing the on-demand `specialUse` Foreground Service) so non-technical users still get instant push from Cloudflare Workers, Node.js, or Docker without Play Services or a second distributor app.
- **Privacy-first auto-discovery & multi-account onboarding:** Resolve email domains against the bundled offline [`conformance/email-providers.json`](../../conformance/email-providers.json) catalog first, then direct domain checks (MX lookup matched to the catalog, `/.well-known/jmap`, domain `autoconfig` XML, DNS SRV `_jmap._tcp` / `_imaps._tcp`), revealing manual host/port fields only when undetected — never sending user email domains to third-party live Mozilla ISPDB servers. Monitor `INBOX` only by default (opt-in additional folders/labels), bootstrap sync cursors to "now" on first sign-in (zero backfill flood) with a one-click 3-email dry-run preview, allow zero-API-key instant start (starter `PromptProfile` presets, deterministic rules, Stage 1 local filter, and offline sample dry-run), and present a plain-language Notifications + Unrestricted Battery permission checklist.
- **Terminal auth-error health handling:** Track per-account health (`connected`, `auth_expired`, `rate_limited`, `error`, `paused`), pause retries immediately on terminal auth failures (`401`, `invalid_grant`, IMAP `AUTHENTICATIONFAILED`), emit one deduplicated `"Reconnect Mailbox"` alert, and provide 1-click Reconnect that preserves existing cursors and rules.

## Paired `@pushin-mail/core` servers

A paired server is one more source in the feed. The server has already triaged its alerts, so the phone shows its decision and never triages them again.

- **Claim once:** Claiming swaps the pairing token for a new one, and the old token stops working. A lost reply therefore cannot be retried: the app asks for a new code. Nothing is saved until the claim succeeds, so a failed attempt never changes an existing pairing. The claim body is a one-shot stream because OkHttp silently resends an ordinary body on a new connection ([`CompanionClient`](../../connectors/src/main/kotlin/io/github/pushinmail/mobile/connectors/companion/CompanionClient.kt)).
- **A `401` can be temporary:** On Cloudflare KV a new token can be refused, and a new alert can be missing, for about a minute. [`PairedServers`](../../core-data/src/main/kotlin/io/github/pushinmail/mobile/data/storage/PairedServers.kt) marks a server as needing a new pairing only when refusals continue after that window.
- **No polling:** KV limits list calls. `GET /alerts` runs when the built-in connection opens for the first time or after an hour of silence, once about 95 seconds after a push address change, and after pairing, when the app opens (at most every five minutes), when the user refreshes, and once after a refusal to check it again.
- **Unpairing is local:** A device token cannot revoke itself. The app deletes its token, key, push address, and cached alerts, then tells the user to remove the phone on the server too. **Not Urgent** and **Mute Thread** also affect only this phone.
- **Built-in push address:** The app registers `https://<push server>/up<12 letters and digits>`. ntfy treats that form as a UnifiedPush topic, and accepts the server's `unifiedpush` requests (`Content-Encoding: aes128gcm`) only there. On any other topic it answers `507`. Anyone who knows the address can publish to it, so it is stored as a secret and redacted from logs.

## Receiving push from a paired server

Both transports sit behind [`PushTransport`](../../connectors/src/main/kotlin/io/github/pushinmail/mobile/connectors/PushTransport.kt) and feed one [`PushReceiver`](../../app/src/main/kotlin/io/github/pushinmail/mobile/push/PushReceiver.kt). [`PushCoordinator`](../../app/src/main/kotlin/io/github/pushinmail/mobile/push/PushCoordinator.kt) decides which transport serves each server.

- **Choosing a transport:** One installed UnifiedPush app is used automatically. With several, the built-in WebSocket stays in use until the user picks one.
- **Switching never loses the pairing or an address:** The built-in topic is registered when the phone pairs. A UnifiedPush address replaces it only after the server confirms the change, and the WebSocket stays open until then. The saved "registered" address is cleared before a new one is sent, so a lost reply always leads to another attempt.
- **Core follows the phone:** Every address is sent with its connection type, so core can offer the right channel and keep using it after a switch ([contract](https://github.com/Pushin-Mail/core/blob/main/docs/internals/06_mobile-companion-contract.md#the-phone-reports-its-connection-type)). Phones paired by an older app send the type once after the app is updated, without changing their address. Older servers ignore it.
- **`aes128gcm` label:** Core sends its own AES-256-GCM envelope with `Content-Encoding: aes128gcm`, although it is not RFC 8291 Web Push. ntfy passes the bytes through unchanged. The UnifiedPush connector then fails to decrypt them and hands over the original bytes, which is what the receiver needs, so the connector's "Could not decrypt message" log line is expected.
- **`507` for a new topic:** ntfy refuses `aes128gcm` requests for a topic that has had no recent subscriber. On ntfy.sh this also happened for about ten seconds after the first connection, because its servers share that state with a delay. Core's `mobile-e2ee` channel sends plain text and is not affected.
- **Long alerts:** A wakeup is saved as a placeholder row before anything is fetched, so process death cannot lose it. If the text does not load within ten seconds, the user gets a general alert at the wakeup's priority, and `WorkManager` keeps trying. The general alert is then replaced silently, unless the user has already dismissed it.
- **Duplicates:** An alert can arrive by push, by wakeup, and in `GET /alerts`. The alert row, keyed by server and alert ID, makes it notify once. Messages older than the retention window are dropped, because their rows are gone and a replay would otherwise notify again.
- **Starting the service in the background:** Android 12 and later refuse to start a Foreground Service from the background, for example right after the user uninstalls the UnifiedPush app. The app then shows a notification that asks the user to open it. Apps that are exempt from battery optimization can start it themselves.

## Semantic notification channels and `PriorityMapper`

Android locks a `NotificationChannel`'s sound and importance to user preferences once created, and `@pushin-mail/core`'s `0..3` priority scale is not finalized. Key channels to stable semantic delivery behaviors (`critical_alert`, `urgent_alert`, `quiet_alert`, `background_sync`) mapped through one config-driven `PriorityMapper` so future priority-scale revisions never churn channel IDs.

- **What makes a sound.** Alerts the server marks urgent sound from priority 1 (**Normal**) up. Priority 0 and anything not urgent go to `quiet_alert`. A wakeup does not say whether its alert is urgent, so the general alert shown when its text cannot load counts as urgent.
- **Saved mappings.** [`SettingsRepository`](../../core-data/src/main/kotlin/io/github/pushinmail/mobile/data/storage/AppSettings.kt) stores a mapping only when the user chose one (`customPriorityMapping`), so changing the default also reaches existing installs. Earlier versions wrote the default of that time into `priorityMapping` with every settings change; that exact value is ignored and any other is kept.
- **Vibration is fixed at creation.** `critical_alert` and `urgent_alert` vibrate. Android ignores a vibration change on a channel that already exists, and a deleted channel returns with its old settings. Installs from before vibration was added need a reinstall, or the user turns it on in the channel's settings.

Preserve `groupKey`, `threadId`, and `collapseId` for in-place collapsing, smart handoff intents to the user's native mail/chat app, and inline `"Not Urgent"` / `"Mute Thread"` actions.

- **Identity is per source.** Notification tags and groups include the source, so the same thread on a paired server and on the phone never replaces the other. An alert is saved before it is shown. If notifications are blocked or showing it fails, the app shows the newest alert of each thread later, for up to 24 hours.
- **Who the actions affect.** On phone accounts they add a local rule. On alerts from a paired server they silence that sender or thread on this phone only, because device tokens cannot change server settings. A value containing `*`, `,`, or a line break is never written as a rule, since a sender could use it to mute more than itself; it becomes an exact local mute.
- **Handoff order.** A tap opens the provider's own app, then any mail app for email, then the alert's own screen inside Pushin Mail. That screen offers the same provider and mail apps but never falls back to itself: it says when no app could be opened. Alerts from a paired server do not name their chat service, so their chats show that explanation instead of a button. The tap goes through an activity because Android 12+ blocks receivers that open activities.

- **Anti-habituation contract (`background_sync`):** A permanent brand icon or launcher badge trains users to ignore real alerts, while Android expects Foreground Service channels at `>= IMPORTANCE_LOW` (using `IMPORTANCE_MIN` programmatically risks OS warnings or promotion). Whenever the on-demand Foreground Service is active, decouple `background_sync` visually from alert channels (`critical_alert`, `urgent_alert`, `quiet_alert`):
  - Create `background_sync` at `IMPORTANCE_LOW` with `setShowBadge(false)` so `background_sync` never adds a home-screen badge.
  - Use a distinct, understated neutral `smallIcon` (connection/sync glyph) on `background_sync`; reserve the bold Pushin Mail alert glyph strictly for real alerts.
  - Set `VISIBILITY_SECRET` (hides content on secure lock screens) along with `setSilent(true)` and `setOnlyAlertOnce(true)` (prevents sound, vibration, and re-alerting on updates).
  - Honor Android 14+ (API 34+) user swipe-to-dismiss on ongoing FGS notifications (the service stays alive in Quick Settings *Active apps*); never repost on `deleteIntent`, and avoid calling `NotificationManager.notify()` on the dismissed notification ID until the service restarts or the user re-enables status visibility.
  - Expose a 1-tap **"Hide status bar icon"** shortcut in onboarding/settings (and notification action/hint) via `Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS` targeting `background_sync` (create channels eagerly on startup, fall back to `Settings.ACTION_APP_NOTIFICATION_SETTINGS` on `ActivityNotFoundException`, and use `PendingIntent.getActivity(...)` directly on API 31+); disabling or minimizing only that isolated channel hides the icon while Android keeps the Foreground Service alive and leaves alert channels intact (wording varies by OEM skin).

## Encrypted retention, Keystore trap, and degraded mode

- **SQLCipher retention (30-day rolling, configurable):** Retain full bounded `bodyText` (up to `maxBodyLength`) for urgent alerts (preserving `summarize: false` parity) and active pending `ConversationBuffer` bursts; retain metadata, triage reason, and a ~200-char preview snippet for suppressed audit entries.
- **Retention scope.** The retention period covers alerts, suppressed entries, unfinished bursts, and seen-message IDs. A finished conversation keeps its recent context for one day only. Removing an account deletes its secrets first, then its cursors, bursts, mutes, and alerts.
- **Secret files replace atomically.** `AtomicFile` only logs a failed rename, which would silently keep an old token, so [`SecretBlobStore.kt`](../../core-data/src/main/kotlin/io/github/pushinmail/mobile/data/secrets/SecretBlobStore.kt) moves files with a call that throws.
- **Keystore locked-screen trap:** Background keys (SQLCipher DB key, account OAuth/IMAP credentials, E2EE device keys) must be hardware-backed and available **after first boot unlock**. Keep `setUserAuthenticationRequired(true)` off background keys so locked-screen sync and push decryption keep running; apply `BiometricPrompt` strictly as an optional UI-entry lock.
- **Degraded-mode resilience:** Retry transient network drops with `WorkManager` exponential backoff. When Stage 2 Cloud AI is unreachable or out of quota, fall back automatically to deterministic rules + Stage 1 local filter (tagged `"Local fallback"`) and fire a single deduplicated **System Health** notification so auth or quota failures stay visible without alert storms.

## Localization

- **Codes below, text in `:app`.** `:core-domain`, `:core-data`, `:connectors`, and `:ai-runtime` return stable codes and structured values (category ID, account health, error code, triage source, suppression reason, priority, `quietHoursOverride`), never display text. `:app` maps them to string resources. Persist the codes in alert history rather than rendered text, so existing entries follow a later language change.
- **Presets localize by ID.** Starter `PromptProfile` categories show a translated label looked up by category `id`, while the stored label and guidance stay in the original English. `@pushin-mail/core` compares those values to recognize a preset, so saving a translated label would make it count as custom. User-written labels, rules, and message content always render verbatim.
- **Catalog format.** Use standard Android resources in `:app` (`values/strings.xml`, `values-<locale>/`, `plurals.xml`), which Weblate and Crowdin read directly and KMP Compose Resources can adopt later. Use flat semantic keys, whole sentences with positional arguments (`%1$s`, `%2$d`), `<plurals>` for counts, and `translatable="false"` for brand and protocol names. Since source stays comment-free, translator context lives in the translation platform's string descriptions and the [glossary](./00_glossary.md).
- **Language-independent logic.** Format displayed text with the user's locale, but use `Locale.ROOT` for anything compared, hashed, stored, or sent. Under Turkish casing or Arabic digits, default-locale formatting breaks rule matching and wire formats, and conformance tests run in English would not notice. Layouts use `start` / `end` so right-to-left languages work.

**Per-app language traps.** Switch languages through `AppCompatDelegate.setApplicationLocales`, which uses `LocaleManager` on Android 13+. On Android 12 and lower:

- The Compose host must extend `AppCompatActivity`; with a plain `ComponentActivity` the setting has no effect. Opt in to `autoStoreLocales` so the choice survives a restart.
- The Foreground Service, `WorkManager` jobs, and push receivers use the application context, which ignores the chosen language. Resolve notification text through `ContextCompat.getContextForLanguage`.

On every version, channel names are saved when a channel is created. Call `createNotificationChannel` again with the same ID at startup and after a language change; this updates the name without touching the user's sound or importance settings.

**UI language is not AI language.** `responseLanguage` sets the language of the generated `reason` and `summary`: either `"auto"` (the message's own language) or an explicit BCP-47 locale. JSON keys, `account_type` values, and category IDs stay fixed ASCII tokens, and an unset value leaves the prompt identical to the pinned conformance vectors.

## Agent-prepared setup

External AI agents configure Pushin Mail through the planned [`@pushin-mail/core` agent interface](https://github.com/Pushin-Mail/core/blob/main/docs/internals/07_i18n-and-agent-interface.md), not through the phone. Mobile exposes no intent, broadcast, or App Functions surface for agents; its role is to receive a declarative config bundle.

- **Three ways in:** a file the user picks, a config QR code for small bundles, or a paired server whose settings the agent already changed. Server settings stay on the server under the settings-ownership rule above, and importing them as device-local rules is the same explicit copy.
- **Untrusted until confirmed.** Check the schema version, size, and values, reject unknown keys, and show a readable summary of the changes before anything is saved. Nothing applies without the user's tap, wherever the bundle came from. Call out new outbound notifiers, new AI hosts, and rules that suppress messages, because those can leak or hide mail.
- **No secrets, no finished accounts.** A bundle carries no credentials, so each account it defines appears as waiting for sign-in. The user completes OAuth or enters an app password on the device, and it goes straight to the OS secret store. Re-importing matches accounts by bundle key and keeps their credentials and sync cursors.
- **Bundles cannot bypass policy.** Imported settings pass the same checks as manual ones. In particular, a bundle cannot pair built-in Google OAuth with a cloud AI provider, which would break the CASA exemption under [Official-API scope](#official-api-scope).
- **Pairing stays separate.** The companion pairing QR contains an API token and the E2EE key. It is a different payload type from a config QR, and a person opens and scans it without passing it through an agent.

## OS port mapping

| Port | Android (v1) | iOS (planned KMP shell) |
|------|--------------|-------------------------|
| Domain & triage parity | `:core-domain` (pure Kotlin + pinned `conformance/`) | Shared `:core-domain` (`commonMain`) |
| State & `ConversationBuffer` | `Room` + `SQLCipher` | SQLite (`SQLCipher` / native driver) |
| `SecretVault` | Android Keystore (after first unlock) | Keychain Services (after first unlock) |
| Stage 1 decision model | Lazy `mmap` Model2Vec / LiteRT CPU (see [03_local-ai-cascade.md](./03_local-ai-cascade.md)) | `CoreML` / Model2Vec |
| Stage 2 LLM | BYO Cloud, LAN Ollama, opt-in `llama.cpp` / `LiteRT-LM` (`gms`: AICore/Gemini Nano) | BYO Cloud, LAN Ollama, opt-in `llama.cpp` / `CoreML` |
| Local notifications (`local-mobile`) | `NotificationManager` (semantic channels, `groupKey`, replace tag) | `UNUserNotificationCenter` (`threadIdentifier`, `interruptionLevel`) |
| Background wakeup | On-demand `specialUse` Foreground Service + `WorkManager` / UnifiedPush (+ E2EE ntfy WebSocket; `gms`: FCM) | Silent APNs + `BGAppRefreshTask` |
