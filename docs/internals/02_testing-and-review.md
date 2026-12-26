# Testing and Review

Rules for **offline** tests, three-layer verification, **clean-context review**, and the incident-to-rule feedback loop.

## Offline test bar

- Run every automated test 100% **offline** using **synthetic** inputs (`example.com`, dummy tokens) and mocked network, storage, and OS bridges. Keep real devices, real accounts, and live push gateways inside **live** **canary** runs.
- **Extend before adding.** Add new cases to the matching domain suite rather than creating a standalone test file per bug fix. Once the app toolchain lands, leave formatting, unused bindings, comment checks, and static/type checks to automated lint and type checks.
- **Regression proof.** For bug fixes, confirm the new **offline** regression test goes **red** before the fix and **green** after.

## Three-layer verification

1. **Layer 1 — Deterministic gates:** Local checks and CI (add `.github/workflows/ci.yml` with the app scaffold). For docs and governance-only PRs, verify Markdown relative links/anchors and JSON/YAML syntax.
2. **Layer 2 — Clean-context review:** Independent read-only pass against [REVIEW.md](../../REVIEW.md) (creator != reviewer), confirming the **risk tier**, invariants, and doc accuracy.
3. **Layer 3 — Human review:** Maintainer reviews the **evidence packet** ([CONTRIBUTING.md](../../CONTRIBUTING.md)), **risk tier**, and design trade-offs (Tier 2 requires `@HaHaBlah` approval and an explicit rollback plan).

## Incident-to-rule loop

When a bug reaches users or fails a **live** **canary** probe:

1. Mitigate or roll back (`git revert` or prior build rollback once releases ship).
2. Add an **offline** regression test that fails **red** before the fix and passes **green** after.
3. For any recurring failure class, append a 1-line check to [REVIEW.md#learned-rules](../../REVIEW.md#learned-rules) (or add a deterministic lint/static check when automatable).

*Done when mitigation is verified, the regression test went **red** before the fix and passes **green** after, and any recurring failure class is recorded in [REVIEW.md#learned-rules](../../REVIEW.md#learned-rules) or enforced by a deterministic check.*
