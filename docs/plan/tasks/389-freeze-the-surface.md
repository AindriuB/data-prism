# 389 — Freeze the surface: close the checklist, tighten the guards, publish the promise

**Repo:** .
**Release:** 0.9.0
**Depends on:** 282, 306, 322, 349, 359, 382, 384, 398
**Owns:**
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/freeze/**
- data-prism-architecture/src/test/resources/freeze/**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/metrics/Metric.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/RecordView.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/metrics/PrivacyMetricsTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java *(the two link metrics only)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/LinkMetricsTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/spi/RecordViewTest.java *(only if `rootFields()` goes)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonFindingsTest.java *(only if `rootFields()` goes)*
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ServerPrivacyMetricsGaugeTest.java *(another gauge in place of the removed one)*
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/CatalogQueries.java *(the two link metrics only)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/CatalogPageLinkTest.java *(the two link metrics only)*
- docs/compatibility.md *(new)*
- docs/operations.md *(the metrics table only)*
- mkdocs.yml *(one `nav` and one `llmstxt` insertion)*
- README.md *(one link)*
- docs/plan/design/contract-register.md

## Goal
The surface freezes when 0.9.0 is published. Nothing tells a user what that covers, and several freeze tests can miss a change without a word. Run the register's freeze checklist (section 15) against the finished code, close what is open, and publish the promise.

## Context
Line numbers are at 1ca392c2.
- Register section 15 lists, for each kind of name, what must exist, be documented and be pinned. Its "Today" column is old. Section 3 still has about 70 rows marked "no" under Docs, and later tasks documented many of them.
- Freeze tests that can pass wrongly, from the reviews of 260: 240-10 (map names off the suffix convention), 240-11 (operator endpoints outside one directory), 240-12 (a word found in a comment counts), 240-13 (three `audit` subpackages left out, against the Javadoc), 240-14 (parent-first class loader), 240-20 (a concatenated code with an unknown helper), and the two notes of 260 round 1 on multi-path mappings and enum patterns.
- 240-6: 11 public SPI types are in no row of register 7.1, so no test pins them. `Chainable`, `LinkAttemptLimiter` and `ClusterWideLinkAttemptLimiter` are three.
- Six metric names have no emitter in main code: `CLUSTER_ROTATION_ACCEPTING_NEXT`, `CLUSTER_ROTATION_BEHIND`, `CLUSTER_SEAL_ENTRIES_UNDER_PREVIOUS`, `CLUSTER_FLOOR_REFUSAL`, `LINKS_REFUSED`, `LINKS_ATTEMPTS_EXHAUSTED`. `ServerPrivacyMetricsGaugeTest` uses `CLUSTER_ROTATION_BEHIND`.
- A link is refused in two places: in the orchestrator, for `follow` and `follow_bulk`, and in `CatalogQueries`, for a page link of `list_sources`. `CatalogQueries` has a `PrivacyMetrics` already, and every refused page link passes through it, a malformed one included.
- `RecordView.rootFields()` has no caller in main code at 0802b63d (378 f-trze). The last fix of 378 (OD-378-4) did not add one, and 380 as briefed does not either: both use `ComparableValues.ownRootFields`. Two tests call it, `RecordViewTest` and `ConfiguredJsonFindingsTest`.

## OD-389-1 (decided, coordinator, 2026-12-27): what the promise covers
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- **Covered by the promise:** `dataprism.*` keys and their values, refusal and status codes, MCP tool names, input schemas and result fields, the audit record format, the operator endpoints, and the public types in `freeze/spi-signatures.txt`.
- **Not covered:** any other class, though it may be public; log text, message text after a code, health details, metric names, the wording of tool descriptions, and pseudonym values across key or vocabulary versions. A metric name changes only with a changelog line.
- **What may still be added in a minor release:** a tool, an optional argument, a result field, a code, a status, a key with a default, a default method. A client reads an unknown status as "not answered".
- **The exception:** a privacy or security fix may break any of it when no compatible fix exists, with a changelog entry under Breaking. Until 1.0.0 this also covers a finding of the security review (399).
- **The metrics:** remove the four cluster names, which belong to tasks deferred past 1.0. Emit the two link names.

## Acceptance
- [ ] AC1 The Outcome has the checklist of section 15, row by row: the test that pins it, the page that documents it, or why it is not needed. No row is left open.
- [ ] AC2 Every code a caller, an operator or a startup can show is on a page. The register's "Docs" column agrees with the pages.
- [ ] AC3 Each freeze-test gap in Context is closed. For each, a fixture or a scratch-copy mutation passed before and fails now.
- [ ] AC4 The 11 types are in register 7.1 and in `spi-signatures.txt`. A public type in an SPI package that has no row fails a test.
- [ ] AC5 The four metric names are gone. A refused link counts once in `links.refused`, whichever tool it was given to, and a locked caller once in `links.attempts_exhausted`. No label is added.
- [ ] AC6 `rootFields()` is removed if main code still has no caller, and otherwise stays with the caller named in the Outcome.
- [ ] AC7 `docs/compatibility.md` states the four decisions on the promise above in plain words. It says that the surface is frozen from 0.9.0, that the stability promise starts with 1.0.0, and that output stays personal data whatever the version. It lists the Maven coordinates that are part of the promise.
- [ ] AC8 Apart from the metrics, `rootFields()` and the rows of AC4, the frozen lists do not change. Any other difference is a finding for the owner.
- [ ] AC9 `mkdocs build --strict`, the `docs-site/hooks/check_*.py` checks and `./mvnw -B verify` pass.

## Checks
- `freeze` test — AC3, AC4, AC8
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-architecture -am test -Dtest='io/github/aindriub/dataprism/architecture/freeze/*Test' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*FreezeTest.xml`
  min-passing: seven more than on `main` when the task starts  max-skipped: 0
- `metrics` test — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=LinkMetricsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*LinkMetricsTest.xml`
  min-passing: 3  max-skipped: 0
- `read` read — AC1, AC2, AC6, AC7
  how: the page, the register and the Outcome.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Any rename, and any new feature. A name that should change is a question for the owner before the cut.
- The binary check against the published 0.9.0: 396.
