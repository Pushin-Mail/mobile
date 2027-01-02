## Summary
<!-- Describe what changed, why it is needed, and link any related issue (e.g. Closes #123). -->

Closes #

## Change Type & Risk Tier
Select all change types and the highest touched **risk tier** from [`REVIEW.md#risk-tiers`](https://github.com/Pushin-Mail/mobile/blob/main/REVIEW.md#risk-tiers) (highest modified path governs the PR):

- [ ] Bug fix (non-breaking)
- [ ] Feature (non-breaking)
- [ ] Breaking change (data schema, API contract, permissions, or config)
- [ ] Documentation / governance only

- [ ] **Tier 0 (Low):** Docs, templates, or test-only additions
- [ ] **Tier 1 (Medium):** Non-Tier-2 application source or utility scripts
- [ ] **Tier 2 (High — requires `@HaHaBlah` approval & rollback plan):** Governance (`AGENTS.md`, `CLAUDE.md`, `REVIEW.md`, `opencode.json`, `.gitignore`, `.github/CODEOWNERS`, `.github/SECURITY.md`, `.github/workflows/**`), build/dependency/lockfile configs, signing configs, OS permission manifests, auth/OAuth, secret storage, and inbound/network trust boundaries

## Evidence Packet
Provide sanitized verification output (synthetic values only — keep real tokens, keystores, and personal emails out):
- Local checks result (lint, static/type checks, offline test counts; or Markdown relative links/anchors and JSON/YAML syntax for docs/governance-only PRs):
- Offline unit tests added/updated:
- Optional emulator/device smoke check (synthetic account/payload only):

## Rollback Plan
<!-- Required for Tier 2 changes and recommended for Tier 1 behavior changes. -->
- Code / release rollback (e.g., `git revert <sha>` or prior build rollback):
- Local database, settings, or Keystore/Keychain migration compatibility impact:

## Checklist
- [ ] Applicable checks are **green**
- [ ] Source code stays comment-free and self-documenting (non-obvious traps captured in `docs/internals/`)
- [ ] Tests run 100% **offline** using **synthetic** inputs and mocked network, storage, and OS bridges
- [ ] [Author self-check](https://github.com/Pushin-Mail/mobile/blob/main/docs/internals/02_testing-and-review.md#author-self-check) answered for the final diff, including review fixes
- [ ] Each fix and guard was removed once to confirm that a test fails, including fixes made after review
- [ ] New external API use is built on a captured, sanitized reply, or its unverified assumptions are listed above
- [ ] Independent **clean-context review** completed against [`REVIEW.md`](https://github.com/Pushin-Mail/mobile/blob/main/REVIEW.md)
- [ ] Existing docs checked for accuracy (`docs/user/`, `docs/internals/`, `docs/operations/`, `README.md`) per [`AGENTS.md#documentation`](https://github.com/Pushin-Mail/mobile/blob/main/AGENTS.md#documentation)
- [ ] Fits **self-deploy & official-API scope** (flat developer cost as users grow; official APIs/standard protocols only — no ToS-breaking adapters or OS notification scraping)
- [ ] Zero real secrets, untracked build/signing files (see `.gitignore`), or personal PII included
