# Security Policy

## Supported Versions

Security fixes are applied to the latest commit on the `main` branch and the latest release build once mobile releases ship.

| Version / Branch | Supported |
| ---------------- | --------- |
| `main` (latest)  | Supported |
| Latest release   | Supported |
| Older commits    | Update to `main` |

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public GitHub issues, discussions, or pull requests.**

Instead, report suspected vulnerabilities privately via [GitHub Private Vulnerability Reporting](https://github.com/Pushin-Mail/mobile/security/advisories/new).

Please include:
- A clear description of the vulnerability, affected component, and platform/OS version.
- Step-by-step reproduction instructions using sanitized dummy inputs (never include real OAuth tokens, API keys, push device tokens, signing keystores, webhook URLs, or personal message payloads).
- Potential security impact and any suggested remediation.

## Response Targets

- **Acknowledgment:** within 3 business days.
- **Triage & status update:** within 7 business days.

## Project Security Model & Scope

- **OS secret store:** OAuth tokens, sessions, API keys, E2EE device keys, and the SQLCipher database key live in hardware-backed storage (Android Keystore available after first boot unlock so locked-screen background sync never breaks; iOS Keychain), isolated from plaintext preferences, logs, crash reports, settings exports, and Git. `BiometricPrompt` acts strictly as an optional UI-entry lock.
- **Phones without hardware-backed Keystore:** The app warns once and keeps working. Keys then live in Android's software Keystore, which still isolates them from other apps but not from someone with root access to the phone. The warning appears only when Android reports software storage.
- **Lost keys:** If Android no longer has the key for the saved data, the app never replaces it silently or deletes anything by itself. It offers to erase the unreadable data so the user can reconnect accounts. A temporary Keystore failure only offers a retry.
- **Encrypted local retention:** SQLCipher encrypts the local database at rest (30-day rolling retention by default: bounded `bodyText` for urgent alerts and active bursts; metadata, triage reason, and short preview snippet for suppressed audit entries).
- **Companion & multi-device push E2EE:** Alert pushes over UnifiedPush or ntfy relays carry AES-256-GCM ciphertext (`v: 1`, random 12-byte IV, AAD `v1:<deviceId>`, per-device key exchanged via QR pairing). When the serialized wire envelope exceeds `3800` bytes, paired companion mode sends an encrypted `type: "wakeup"` frame followed by an authenticated HTTPS `GET /alerts/:id` fetch; standalone Device A → Device B fan-out (no inbound server in v1) truncates the alert body to fit the frame limit.
- **Push addresses:** A UnifiedPush endpoint or ntfy topic works like a password for sending to the phone, so it lives in the OS secret store and stays out of logs. Someone who learns it still cannot create an alert, because every message must decrypt with the device key. Rejected messages never notify, and only the reason is logged.
- **Build & signing hygiene:** Local config and signing files stay untracked via [.gitignore](../.gitignore) and agent-read-denied via [opencode.json](../opencode.json).
- **Network, wakeup & intent boundaries:** Remote connections require HTTPS/TLS; silent-push wakeup payloads (UnifiedPush/ntfy/APNs), deep links, intents, and imported settings are treated as untrusted and validated at boundaries before state mutation.
- **Untrusted inbound & LLM prompt surface:** Inbound email, chat, and webhook payloads come from untrusted senders and are normalized and filtered by deterministic rules before AI prompt interpolation.
- **Official-API scope:** Integrations follow [01_architecture.md#official-api-scope](../docs/internals/01_architecture.md#official-api-scope) (official APIs and standard protocols only; OS notification scraping and ToS-breaking bridges are out of scope).

Maintainers and auditors should also review [01_architecture.md](../docs/internals/01_architecture.md).
