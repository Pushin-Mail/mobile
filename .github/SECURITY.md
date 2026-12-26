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

- **OS secret store:** OAuth tokens, sessions, API keys, and push credentials live in hardware-backed storage (Android Keystore / EncryptedSharedPreferences; iOS Keychain), isolated from plaintext preferences, logs, crash reports, settings exports, and Git.
- **Build & signing hygiene:** Local config and signing files stay untracked via [.gitignore](../.gitignore) and agent-read-denied via [opencode.json](../opencode.json).
- **Network, wakeup & intent boundaries:** Remote connections require HTTPS/TLS; silent-push wakeup payloads (FCM/APNs), deep links, intents, and imported settings are treated as untrusted and validated at boundaries before state mutation.
- **Untrusted inbound & LLM prompt surface:** Inbound email, chat, and webhook payloads come from untrusted senders and are normalized and filtered by deterministic rules before AI prompt interpolation.
- **Official-API scope:** Integrations follow [01_architecture.md#official-api-scope](../docs/internals/01_architecture.md#official-api-scope) (official APIs and standard protocols only; OS notification scraping and ToS-breaking bridges are out of scope).

Maintainers and auditors should also review [01_architecture.md](../docs/internals/01_architecture.md).
