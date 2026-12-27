# Pushin Mail Mobile docs

## Using Pushin Mail Mobile

End-user setup and usage guides will live under `docs/user/` once user-facing builds ship. For self-hosted backend deployment, HTTP APIs, and the core mobile runtime bridge spec, see [`@pushin-mail/core` docs](https://github.com/Pushin-Mail/core/blob/main/docs/README.md).

## Working on Pushin Mail Mobile

- **PR workflow, evidence packets, and contributor standards** → [CONTRIBUTING.md](../CONTRIBUTING.md)
- **Risk tiers, invariants, and clean-context review policy** → [REVIEW.md](../REVIEW.md)
- **Security model, OS secret store, and vulnerability reporting** → [SECURITY.md](../.github/SECURITY.md)

Internal docs preserve architectural decisions, trust boundaries, invariants, and non-obvious implementation traps that source alone cannot show. Most code changes need no internal doc update — follow [AGENTS.md#documentation](../AGENTS.md#documentation) before adding anything.

### Internals (in reading order)

- [00 · Glossary](./internals/00_glossary.md)
- [01 · Architecture](./internals/01_architecture.md)
- [02 · Testing and review](./internals/02_testing-and-review.md)
- [03 · Local AI cascade and benchmark gates](./internals/03_local-ai-cascade.md)

### Runbooks

Maintainer setup, signing/release, rollback, and **live** **canary** runbooks will live under `docs/operations/` once the app build toolchain is scaffolded.
