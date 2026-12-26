# Pushin Mail Mobile

Mobile companion app for [`@pushin-mail/core`](https://github.com/Pushin-Mail/core) that filters official-API email and chat messages with deterministic rules and selectable local or cloud AI models, then delivers grouped native alerts.

This repo currently holds governance and architecture conventions prior to app scaffolding. Add verification commands, a `Where code lives` section, CI (`.github/workflows/ci.yml`), a comment-check lint rule, and scaffold Tier 2 paths in the scaffold PR.

## Core conventions

- **Official-API scope.** Build on official APIs, standard protocols, and flat developer cost (on-device execution or user-hosted `@pushin-mail/core` with BYO credentials/models). Full exclusions live in [01_architecture.md#official-api-scope](docs/internals/01_architecture.md#official-api-scope).
- **Aligned with `@pushin-mail/core`.** Preserve `@pushin-mail/core` pre-rule, quiet-hours, triage, and grouping/collapse semantics while keeping native builds, signing, OS scheduling, and on-device model runtimes here.
- **Self-documenting, comment-free code.** Write clear identifiers and small, single-responsibility modules (~150–250 lines; cohesive UI screens and test suites excepted) with zero source comments (line-1 script shebangs excepted). Record non-obvious OS and API traps in `docs/internals/` linked to source.
- **OS secret store & build-secret hygiene.** Store runtime credentials in the **OS secret store**, strip secrets from logs and exports, keep OS permissions minimal, keep build/signing secrets untracked via [.gitignore](.gitignore), and block agent reads via [opencode.json](opencode.json).
- **Persistent background work (Android Doze).** Persist pending chat bursts in SQLite and schedule flushes and sync via OS schedulers or silent-push wakeups so background work survives Doze and process death.
- **Boundary validation & error isolation.** Push OS, network, and storage complexity to adapters (keep domain state pure and UI thin). Validate untrusted external inputs at boundaries and isolate notification and error-reporting failures so root errors stay intact.
- **Offline tests.** Write every automated test **offline** with **synthetic** inputs and mocked network, storage, and OS bridges; keep real accounts and devices inside **live** **canary** runs.
- **Plans outside the worktree.** Keep temporary plans, notes, and scratch files outside the worktree; track active work in GitHub issues and PRs.
- **Escalate conflicts.** If a rule here fights the task in front of you, say so loudly and get maintainer (`@HaHaBlah`) explicit approval before breaking it.

## Verifying

1. Run local checks (lint, static/type checks, and **offline** tests once scaffolded; Markdown relative links/anchors and JSON/YAML syntax for docs/governance changes). *Done when every applicable check exits `0` (**green**).*
2. Run an independent **clean-context review** against [REVIEW.md](REVIEW.md) and resolve every `issue (blocking)` (re-run step 1 after any edits). *Done when zero blocking issues remain and the **risk tier** is confirmed (Tier 2 also carries an explicit rollback plan and flags `@HaHaBlah`).*
3. Deliver an **evidence packet** citing exact check counts, tests added/updated, **risk tier**, and docs updated. *Done when every claim cites verified output from this session.*

## Documentation

Most code changes need no internal doc update. Agents can read the code.

- `docs/internals/` stores durable decisions, cross-component constraints, and non-obvious traps (not file catalogs, field/constant lists, or PR summaries). Rewrite or remove affected text in place to keep one current account.
- Keep `README.md`, `CONTRIBUTING.md`, `AGENTS.md`, `CLAUDE.md`, `REVIEW.md`, and `opencode.json` at repo root; GitHub files under `.github/`; all other docs under `docs/` indexed by [docs/README.md](docs/README.md) (`docs/user/` and `docs/operations/` wait until builds and tooling exist).

## Read when relevant

- **Core ports, grouping keys, Android Doze, or official-API scope** → [01_architecture.md](docs/internals/01_architecture.md)
- **OS secret store, permissions, wakeup/intent/LLM trust boundaries, or vulnerability reporting** → [SECURITY.md](.github/SECURITY.md)
- **Regression proof (`red` → `green`), verification layers, or escaped bugs / canary failures** → [02_testing-and-review.md](docs/internals/02_testing-and-review.md)
- **Risk tiers, invariants, review output contract, or learned rules** → [REVIEW.md](REVIEW.md)
- **Mobile architecture, verification, or review terms** → [00_glossary.md](docs/internals/00_glossary.md)
