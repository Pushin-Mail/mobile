# Code Review Policy

Clean-context review policy for Pushin Mail Mobile. For PR workflow and **evidence packet** examples, see [CONTRIBUTING.md](CONTRIBUTING.md); for test rules and verification layers, see [02_testing-and-review.md](docs/internals/02_testing-and-review.md).

## Review Procedure

Run every review in a **clean context** (separate session or read-only agent) framed around risk: *what could go wrong, and which check catches it?*

1. Classify the diff's highest **risk tier** from [`#risk-tiers`](#risk-tiers).
2. Check every applicable item in [`#invariants`](#invariants) and [`#learned-rules`](#learned-rules) against the diff.
3. Verify every candidate finding directly against the exact file and symbol (or doc heading), then format output per [`#output-contract`](#output-contract).

*Done when every modified file is tiered (including Tier 2 rollback plan and `@HaHaBlah` approval checks), every applicable invariant and learned rule is checked, every finding is verified and formatted per [`#output-contract`](#output-contract), and — whenever zero blocking issues remain — the confirmed risk tier and checked invariants are listed.*

## Risk Tiers

When a change spans multiple tiers, the highest touched tier governs the entire review.

| Tier | Paths | Requirement |
|------|-------|-------------|
| **Tier 0 (Low)** | `README.md`, `CONTRIBUTING.md`, `docs/**`, `.github/ISSUE_TEMPLATE/**`, `.github/PULL_REQUEST_TEMPLATE.md`, test-only additions | **Green** automated checks + clean-context factual/link check |
| **Tier 1 (Medium)** | Non-Tier-2 application source and utility scripts (once scaffolded) | **Green** automated checks + **clean-context review** + **evidence packet** + 1 human reviewer |
| **Tier 2 (High)** | `AGENTS.md`, `CLAUDE.md`, `REVIEW.md`, `opencode.json`, `.gitignore`, `.github/workflows/**`, `.github/CODEOWNERS`, `.github/SECURITY.md`; plus (once scaffolded) build/dependency/lockfile configs, signing configs, OS permission manifests (`AndroidManifest.xml`, `Info.plist`, entitlements), auth/OAuth, secret storage, and inbound/network trust boundaries | **Green** automated checks + **clean-context review** + **evidence packet** + mandatory `@HaHaBlah` approval + explicit rollback plan |

## Invariants

- **Secret & permission boundaries:** Enforce [SECURITY.md](.github/SECURITY.md) — runtime credentials live in the **OS secret store** and stay out of logs, crash reports, and settings exports; build/signing secrets stay untracked via [.gitignore](.gitignore) and agent-read-denied via [opencode.json](opencode.json); OS permissions stay minimal.
- **Official-API scope:** Enforce [01_architecture.md#official-api-scope](docs/internals/01_architecture.md#official-api-scope) — keep integrations on official APIs, standard protocols, and flat developer cost; flag per-user-cost integrations, ToS-breaking adapters, or OS notification scraping (`NotificationListenerService`).
- **Mobile architecture & `@pushin-mail/core` alignment:** Enforce [01_architecture.md](docs/internals/01_architecture.md) — preserve `@pushin-mail/core` pre-rule/quiet-hours/triage semantics and grouping/collapse keys (`groupKey`, `threadId`, `collapseId`, silent wakeups); persist pending chat bursts in SQLite and schedule background work via OS schedulers (`WorkManager` / `BGAppRefreshTask`).
- **Untrusted input & error isolation:** Validate external payloads (remote APIs, silent wakeups, deep links, intents, settings imports) at boundaries before state mutation or prompt interpolation; isolate notifier and failure-alerting errors so root errors stay intact.
- **Offline tests:** Enforce [02_testing-and-review.md](docs/internals/02_testing-and-review.md) — automated tests run 100% **offline** with **synthetic** inputs and mocked network, storage, and OS bridges.
- **Doc accuracy (anti-drift):** Most code changes need no internal doc update. Flag stale or broken claims in `docs/internals/` when a documented decision, trust boundary, invariant, or trap changed (rewrite or remove in place rather than appending); require updates to `docs/user/` or `README.md` when user-facing behavior changes, and `docs/operations/` when maintainer runbooks become inaccurate.

## CI-Owned Checks

- Once the app toolchain and CI workflow are initialized, leave formatting, unused bindings, comment checks, and static/type checks to automated checks (until then, reviewers flag source comments manually).
- Suggest clearer names or smaller functions instead of source comments (record non-obvious OS/API traps in `docs/internals/` linked to source).

## Output Contract

- Report only findings verified against the referenced file and symbol, tied to exact `path:line` with concrete impact and fix.
- Label every comment with Conventional Comments:
  - `issue (blocking):` Bug, security flaw, broken invariant, missing test, or stale/broken doc claim.
  - `suggestion (non-blocking):` Concrete improvement with rationale.
  - `nitpick (non-blocking):` Minor preference (**cap at 3 per review**).
  - `question:` Genuine ambiguity needing clarification.
- When zero blocking issues remain, summarize the confirmed **risk tier** and checked invariants.

## Learned Rules

Append a 1-line check whenever an escaped bug reveals a recurring failure class (alongside an **offline** regression test):

_None yet — add entries only from verified regressions or escaped bugs._
