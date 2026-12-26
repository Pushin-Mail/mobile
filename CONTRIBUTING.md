# Contributing to Pushin Mail Mobile

## Pull Request Workflow

1. Create a single-purpose branch off `main` (one logical change per PR; keep unrelated refactors separate).
2. Confirm the change fits the **official-API scope** in [01_architecture.md#official-api-scope](docs/internals/01_architecture.md#official-api-scope).
3. Run the repository's local checks until **green** (lint, static/type checks, and **offline** tests once scaffolded; Markdown relative links/anchors and JSON/YAML syntax for docs/governance PRs).
4. Run an independent **clean-context review** against [REVIEW.md](REVIEW.md) using [Conventional Comments](https://conventionalcomments.org/) (`issue`, `suggestion`, `nitpick` capped at 3, `question`), and resolve every `issue (blocking)`.
5. Fill out [.github/PULL_REQUEST_TEMPLATE.md](.github/PULL_REQUEST_TEMPLATE.md) with the **risk tier** ([REVIEW.md#risk-tiers](REVIEW.md#risk-tiers)), an **evidence packet**, and — for Tier 2 paths — an explicit rollback plan and `@HaHaBlah` approval.

*Done when checks pass **green**, zero blocking review issues remain, and the PR template (plus Tier 2 requirements if applicable) is complete.*

## Evidence Packet Example

Attach concrete, sanitized verification output using dummy values only (illustrative example):

```markdown
## Summary
Persist pending chat burst entries across process death before scheduling a deferred flush.

## Change Type & Risk Tier
- [x] Bug fix (non-breaking)
- [x] Tier 1 (Medium) — burst buffer adapter and offline unit tests

## Evidence Packet
- Local checks: passed (lint: 0 errors, static/type check: 0 errors, offline unit tests: 18/18 passed).
- Added offline test "burst buffer restores pending messages after simulated restart" using synthetic inputs (failed before fix, passed after).
- Clean-context review against `REVIEW.md`: zero blocking issues; quiet-hours bypass and grouping keys unchanged.
```

## AI-Assisted Contributions

- Follow [AGENTS.md](AGENTS.md) and [REVIEW.md](REVIEW.md), including the **clean-context review** gate in step 4 above.

## Setup & Standards

- Testing rules and review layers live in [02_testing-and-review.md](docs/internals/02_testing-and-review.md).
- Cross-repo boundaries, OS port mapping, and Doze constraints live in [01_architecture.md](docs/internals/01_architecture.md).
- Build, lint, and local device runbooks will be added under `docs/operations/` when the app scaffold lands.

## Security & Secrets

- Keep local config and signing secrets untracked (see [.gitignore](.gitignore)) and store runtime credentials in the **OS secret store**.
- Use **synthetic** domains and dummy tokens (`example.com`, `test-token`) in issues, PRs, and tests.
- Report vulnerabilities privately via [.github/SECURITY.md](.github/SECURITY.md).
