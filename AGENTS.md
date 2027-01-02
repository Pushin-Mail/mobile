# Pushin Mail Mobile

Mobile companion app for [`@pushin-mail/core`](https://github.com/Pushin-Mail/core) that filters official-API email and chat messages with deterministic rules and selectable local or cloud AI models, then delivers grouped native alerts.

Android-first, 6-module Kotlin + Jetpack Compose Gradle app (`foss` default flavor) with pinned `conformance/` fixtures from `@pushin-mail/core`.

## Where code lives

- `core-domain/` — pure Kotlin triage rules and ports; its tests load `conformance/`
- `core-domain-common/` — compiles `core-domain` as common Kotlin to keep platform APIs out; holds no code
- `core-data/` — encrypted storage and secrets
- `connectors/` — mail, chat, and push transports
- `ai-runtime/` — Stage 1 and Stage 2 model ports
- `app/` — UI, notifications, and OS entry points; vendor code only in `src/gms`
- `build-logic/` — the repository checks that CI enforces
- `gradle/libs.versions.toml` and `*.lockfile` — versions; refresh locks with `./gradlew verifyOffline --write-locks`

## Core conventions

- **Official-API scope.** Build on official APIs, standard protocols, and flat developer cost (on-device execution or user-hosted `@pushin-mail/core` with BYO credentials/models). Full exclusions live in [01_architecture.md#official-api-scope](docs/internals/01_architecture.md#official-api-scope).
- **Aligned with `@pushin-mail/core`.** Keep `:core-domain` pure Kotlin (zero Android imports) and verify pre-rule, quiet-hours, buffering, prompt, formatting, and E2EE parity against SHA-pinned `conformance/` JSON vectors.
- **FOSS-default flavors.** Keep `foss` free of Google Play Services and ML Kit for F-Droid and GitHub Releases; isolate vendor hooks behind ports so an optional `gms` flavor plugs in cleanly.
- **Self-documenting, comment-free code.** Write clear identifiers and small, single-responsibility modules (~150–250 lines; cohesive UI screens and test suites excepted) with zero source comments (line-1 script shebangs excepted). Record non-obvious OS and API traps in `docs/internals/` linked to source.
- **OS secret store & build-secret hygiene.** Keep runtime credentials, E2EE keys, and the SQLCipher DB key in the hardware-backed **OS secret store** (after first boot unlock; `BiometricPrompt` stays UI-only), keep build/signing secrets untracked via [.gitignore](.gitignore), and block agent reads via [opencode.json](opencode.json).
- **Persistent background work (Android Doze).** Persist pending chat bursts in SQLCipher and schedule flushes and retries via `WorkManager` so background work survives Doze and process death.
- **Boundary validation & error isolation.** Push OS, network, and storage complexity to adapters (keep domain state pure and UI thin). Validate untrusted external inputs at boundaries and isolate notification and error-reporting failures so root errors stay intact.
- **Offline tests.** Write every automated test **offline** with **synthetic** inputs and mocked network, storage, and OS bridges; keep real accounts and devices inside **live** **canary** runs.
- **Plans outside the worktree.** Keep temporary plans, notes, and scratch files outside the worktree; track active work in GitHub issues and PRs.
- **Escalate conflicts.** If a rule here fights the task in front of you, say so loudly and get maintainer (`@HaHaBlah`) explicit approval before breaking it.

## Verifying

1. Run `./gradlew verifyOffline` (`./gradlew checkRepository` is enough for docs-only changes). *Done when it exits `0` (**green**).*
2. Answer the [author self-check](docs/internals/02_testing-and-review.md#author-self-check) against the full diff, and again after every later fix, including fixes for review findings. *Done when each question is answered with a test, a code line, or "not touched".*
3. Run an independent **clean-context review** against [REVIEW.md](REVIEW.md) and resolve every `issue (blocking)` (re-run step 1 after any edits). *Done when zero blocking issues remain and the **risk tier** is confirmed (Tier 2 also carries an explicit rollback plan and flags `@HaHaBlah`).*
4. Deliver an **evidence packet** citing exact check counts, tests added/updated, **risk tier**, and docs updated. *Done when every claim cites verified output from this session.*

## Documentation

Most code changes need no internal doc update. Agents can read the code.

- `docs/internals/` stores durable decisions, cross-component constraints, and non-obvious traps (not file catalogs, field/constant lists, or PR summaries). Rewrite or remove affected text in place to keep one current account.
- Keep `README.md`, `CONTRIBUTING.md`, `AGENTS.md`, `CLAUDE.md`, `REVIEW.md`, and `opencode.json` at repo root; GitHub files under `.github/`; all other docs under `docs/` indexed by [docs/README.md](docs/README.md) (`docs/user/` and `docs/operations/` wait until builds and tooling exist).

## Read when relevant

- **Modules, flavors, connectors, dual-mode UX, Doze, channels, retention, Keystore locked-screen trap** → [01_architecture.md](docs/internals/01_architecture.md)
- **Local AI cascade, Stage 1 RAM caps, Track 1 / Track 2 benchmark bars** → [03_local-ai-cascade.md](docs/internals/03_local-ai-cascade.md)
- **Server companion routes, E2EE wire format, QR pairing, KV quota guard, priority scale** → [`@pushin-mail/core` 06_mobile-companion-contract.md](https://github.com/Pushin-Mail/core/blob/main/docs/internals/06_mobile-companion-contract.md)
- **Secret-store policy, SQLCipher retention, threat boundaries, vulnerability reporting** → [SECURITY.md](.github/SECURITY.md)
- **Conformance pinning, regression proof (`red` → `green`), verification layers** → [02_testing-and-review.md](docs/internals/02_testing-and-review.md)
- **Risk tiers, invariants, review output contract, learned rules** → [REVIEW.md](REVIEW.md)
- **Mobile architecture, verification, or review terms** → [00_glossary.md](docs/internals/00_glossary.md)
