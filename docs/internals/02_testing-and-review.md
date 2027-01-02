# Testing and Review

Rules for **offline** tests, three-layer verification, **clean-context review**, and the incident-to-rule feedback loop.

## Offline test bar

- Run every automated test 100% **offline** using **synthetic** inputs (`example.com`, dummy tokens) and mocked network, storage, and OS bridges. Keep real devices, real accounts, and live push gateways inside **live** **canary** runs.
- **Extend before adding.** Add new cases to the matching domain suite rather than creating a standalone test file per bug fix. Leave formatting, unused bindings, comment checks, and static/type checks to automated lint and type checks.
- **Regression proof.** For bug fixes, confirm the new **offline** regression test goes **red** before the fix and **green** after.

## Cross-repo conformance tests

`conformance/*.json` is copied byte-for-byte from `@pushin-mail/core` and SHA-256 pinned in `conformance/conformance-version.json` so offline CI and F-Droid builds need neither submodules nor network access.

- `:core-domain` pure-JVM tests load root `conformance/` directly and verify every file's SHA-256 digest against `conformance-version.json`. Every suite in `manifest.json` needs a runner, and every runner rejects a section it does not know, so new vectors cannot be skipped silently. `.gitattributes` turns off line-ending conversion for these files, so every checkout holds the bytes Git stores. Compute pins from those bytes (`git show HEAD:conformance/rules.json | sha256sum`).
- Re-sync fixtures whenever `@pushin-mail/core` changes deterministic rules, buffering, prompt compilation, notification formatting, E2EE framing, or the email provider catalog (`email-providers.json`), and keep every vector **green** offline. Before merging a fixture re-sync PR, confirm that `coreCommit` in `conformance-version.json` is reachable from `Pushin-Mail/core` `main`.

### Generated comparison with Core

Fixtures hold only the cases someone thought of, so [`parity.yml`](../../.github/workflows/parity.yml) also generates 100,000 rules and messages, runs each through Core at the pinned `coreCommit` and through `:core-domain`, and fails on any difference. PRs use a fixed seed; a weekly run uses a new one. It is separate from `verifyOffline`, which must work without Node or a Core checkout. Run it with a Core checkout at the pinned commit after changing rules, regexes, envelopes, prompts, or notification formatting:

```bash
node scripts/generate-parity-cases.mjs <core folder> build/parity-cases.jsonl <seed> 100000
./gradlew :core-domain:parityCheck -PparityCases="$PWD/build/parity-cases.jsonl"
```

- **Fix a difference in Kotlin**, and add the case to the matching suite so the offline gates keep it. If Core is wrong, fix Core and re-sync. Repeat a failed weekly run with the seed it printed.
- **Left out on purpose:** the differences listed under [regex engine independence](#localization-gates), and input where the JVM differs from both Core and Android: an emoji before a lookbehind, a repeated group inside one, `İ` matched by `\w` when ignoring case, and lowercase `Σ` at the end of a word.
- **HTML character codes above `10FFFF`** are also left out until the pinned Core keeps them as text instead of failing.

## Localization gates

`./gradlew verifyOffline` runs all of these offline in CI except pseudolocales, which arrive with the first screen tests:

- **Catalog parity:** every translation uses the same placeholders and types as the default strings, has no keys the default lacks, and covers its language's plural categories. Missing translations fall back to English and do not fail the build, so translators can work in stages.
- **Hardcoded text:** Android Lint's `HardcodedText` checks resource files only and never sees `Text("...")` in Compose, so `checkRepository` also rejects string literals inside `Text(...)` and in named text and semantics arguments. It reads the source with the Kotlin compiler's parser, which knows structure but not types, so text passed through a variable still needs review.
- **Pseudolocales:** debug builds enable `en-XA` (long, accented text) and `ar-XB` (right to left). Run screen tests in both to catch truncation, concatenated sentences, and mirrored-layout bugs before real translations exist.
- **Locale independence:** the conformance suite runs under a Turkish and an Arabic default locale as well as English. Every vector must give the same result.
- **Device tests:** `./gradlew :core-data:connectedDebugAndroidTest` needs a device or emulator, so it is not part of `verifyOffline`. CI runs it on every PR in its own job, on the oldest Android version we support (`minSdk`) and the one we target (`targetSdk`); update the versions in [`ci.yml`](../../.github/workflows/ci.yml) when either changes. Run it locally when changing secret storage, the database, or `JsRegex`: only Android has Keystore, SQLCipher, and its own regex engine. CI emulators have no hardware-backed Keystore, so that still needs a physical phone.
- **CI downloads:** Maven Central sometimes answers `429`. Gradle retries each download up to seven times with growing waits (`gradle.properties`), and CI restores the newest earlier cache when a lockfile changes, so a dependency update downloads only what is new. The `verify` and `emulator` jobs use separate cache keys. With a shared key, whichever job finished first would save the cache, and the offline gates could be left without most of their dependencies.
- **Regex engine independence:** user `/regex/` rules follow JavaScript, but Android matches with ICU and the offline gates with the JVM. ICU treats `\b`, `\d`, and `\w` as Unicode and rejects a bare `}`, unbounded lookbehind, and a repeated lookahead. [`JsRegex.kt`](../../core-domain/src/main/kotlin/io/github/pushinmail/mobile/domain/JsRegex.kt) therefore emits only constructs both engines treat alike; repeats inside a lookbehind stop at 255, `Script_Extensions` matches as `Script`, a backreference to an unmatched group fails instead of matching nothing, ignoring case follows Unicode folding, an emoji counts as one character even without the `u` flag, and octal escapes such as `\01` are rejected. Android 8 accepts `\p{Alphabetic}` where the JVM needs `\p{IsAlphabetic}`, so the translator asks the engine which spelling it takes, and it lists the `Extended_Pictographic` characters itself because Android 8 does not know that property. Other properties use the phone's own Unicode data, so an older Android may not recognize the newest emoji. Its cases sit in `core-domain/src/testShared` so a device test can run the same table.

## Fixture mode and agent-driven UI checks

Coding and QA agents need to run the whole app without accounts, network access, or translated text to match against.

- **Fixture mode.** A debug/test-only build replaces connectors, Stage 1, and Stage 2 with fakes, and fixes the clock, time zone, locale, and generated IDs so each run gives the same screens. Seed triage cases from the pinned `conformance/` vectors; keep extra demo data in the debug sources, because the pinned files must stay byte-identical to core. This differs from the onboarding sample dry-run, which ships to users.
- **Absent from release builds.** Bind the fakes in debug and test source sets, not behind a runtime flag, and have CI check that release artifacts contain none of them. Give the fixture build its own application ID so it can never open a real user's database. Select fixture mode at build time or through test instrumentation, never through an exported component.
- **Storage.** On a device or emulator, use an ephemeral SQLCipher database with a throwaway key. Plain JVM tests cannot load SQLCipher's Android native library, so they run the same repositories on in-memory Room, and encryption gets its own instrumented tests.
- **Stable selectors.** Every interactive control and alert card has a `Modifier.testTag("<screen>_<element>")` that never depends on language, list position, or message content. Set `testTagsAsResourceId = true` at the Compose root, or tools outside the Compose test framework (UI Automator, Maestro, Appium) cannot see the tags.
- **Semantics serve people first.** `contentDescription` and `stateDescription` are localized for screen readers, so tests may check that they exist but must not select by them. Use `Role` and standard state semantics so an agent can read whether a control is a switch and whether it is on.
- **Headless by default.** One Gradle entry point runs every offline gate without an emulator, and screen tests run on the JVM. Emulator tests are a separate task and CI job, so an agent without a device can still verify most changes and report exactly what it skipped.

## Author self-check

Most blocking review findings answer one of these questions, and fixes for findings often add new ones. Answer them for each changed path before review and after every fix:

1. **Twice:** what happens if this runs twice, or two runs overlap?
2. **Halfway:** what is lost or repeated if it fails, or the process stops, between any two writes or requests?
3. **Bad reply:** what happens on an error status, an empty or malformed body, or an error inside a `200`?
4. **Secrets:** which hosts, logs, exports, and error messages can each key or token reach?
5. **Every build and state:** does it behave the same in `foss` and `gms`, under Doze, before first unlock, and after process death?
6. **Words:** which doc, string, or error message does this make false?
7. **Proof:** which test fails without this? Remove each fix and guard once, including those added after review, and watch a test fail. If none does, add the test or drop the guard.

## Shared failure tests

The first code in each area ships these suites, so that every later implementation joins an existing table instead of starting its own:

- **Connectors:** replace each reply of a healthy sync in turn with an error status, an empty or malformed body, an error inside a `200`, and a dropped connection, then run healthy syncs. Every message arrives once, with the same ID. Cover expired sync positions and messages deleted before they are read. Core's [connector-contract.test.js](https://github.com/Pushin-Mail/core/blob/main/test/connector-contract.test.js) is the model.
- **Storage and alerts:** fail or kill the process between every pair of writes, and overlap workers. Pending chats survive in order, and one outage gives one alert and one recovery.
- **Overlap and interruption:** run new background work through `atEveryStep` ([`Steps.kt`](../../app/src/test/kotlin/io/github/pushinmail/mobile/Steps.kt)). It pauses or stops the work before every secret read or write, database write, and request in turn, then removes the server, pairs it again, or starts other work. A stop between showing an alert and recording it shows the alert once more, silently replacing the first. Add each new kind of work to [`OverlapTest.kt`](../../app/src/test/kotlin/io/github/pushinmail/mobile/OverlapTest.kt).
- **Keys:** save a recognizable **synthetic** key, change the provider and host in every supported way, and assert that the key reaches only the host it was saved for and never logs or exports.

## Service probe before building

Mocks written from documentation repeat its mistakes. Before building on an external API, OS behavior, or response field that has no captured reply yet, ask the maintainer to approve one **live** call. Replace every token, address, name, ID, and message body with **synthetic** values, keep the structure and status codes, and save the result as the test fixture. If approval is unavailable, list the unverified assumptions in the PR.

## Three-layer verification

1. **Layer 1 — Deterministic gates:** `./gradlew verifyOffline` runs every offline gate locally, and CI runs the same task on every PR, including docs-only ones, next to separate jobs for the [device tests](#localization-gates) and the [comparison with Core](#generated-comparison-with-core). It covers `foss` fully and only compiles `gms`, which has no code of its own yet. It also compiles `:core-domain` as common Kotlin through `:core-domain-common`, so a JVM or Android API there fails the build. Module test JVMs send TCP connections to a closed local port, so a test that calls a server fails. For docs and governance-only changes, `./gradlew checkRepository` is enough.
2. **Layer 2 — Clean-context review:** Independent read-only pass against [REVIEW.md](../../REVIEW.md) (creator != reviewer), confirming the **risk tier**, invariants, and doc accuracy.
3. **Layer 3 — Human review:** Maintainer reviews the **evidence packet** ([CONTRIBUTING.md](../../CONTRIBUTING.md)), **risk tier**, and design trade-offs (Tier 2 requires `@HaHaBlah` approval and an explicit rollback plan).

### Live runs against a local server

Pairing accepts only HTTPS addresses, in every build. To test against a server on your computer, put a TLS proxy with a throwaway certificate authority in front of it, and install that authority on the emulator. Only debug builds trust authorities the user installed ([`debug_network_security_config.xml`](../../app/src/debug/res/xml/debug_network_security_config.xml)). Remove it after the run.

## Incident-to-rule loop

When a bug reaches users or fails a **live** **canary** probe:

1. Mitigate or roll back (`git revert` or prior build rollback once releases ship).
2. Add an **offline** regression test that fails **red** before the fix and passes **green** after.
3. For any recurring failure class, append a 1-line check to [REVIEW.md#learned-rules](../../REVIEW.md#learned-rules) (or add a deterministic lint/static check when automatable).

*Done when mitigation is verified, the regression test went **red** before the fix and passes **green** after, and any recurring failure class is recorded in [REVIEW.md#learned-rules](../../REVIEW.md#learned-rules) or enforced by a deterministic check.*
