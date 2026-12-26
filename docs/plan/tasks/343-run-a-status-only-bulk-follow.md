# 343 — Follow many links in the orchestrator and return only how each ended

**Repo:** .
**Release:** 0.9.0
**Depends on:** 336, 341
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/Capability.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/metrics/Metric.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/metrics/PrivacyMetricsTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/CapabilityKnownSetTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/ContextOrchestrator.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/OrchestrationOptions.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/LinkFollower.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/bulk/**
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/bulk/**
- data-prism-architecture/src/test/resources/freeze/codes.txt
- data-prism-architecture/src/test/resources/freeze/enums.txt
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt

## Goal
"For each of these records, does the other service know it?" needs one status per link, not one record per link. Add the orchestrator operation behind `follow_bulk`: it verifies every link, reads each target through the whole privacy pipeline, throws the record away, and returns counts per target with a drill-in link for the exceptions. The tool is 344; the group form is 348.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md sections 5 and 6; section 8 items 22 to 24. Decided: OD-B14 to OD-B16, OD-B20 to OD-B22, OD-B24 (b).
- `followChecked` (:823) does the reads of one link. Share its read step; the bulk path needs neither links nor markers.
- `LinkFollower.Refused` does not say whether the gate answered `Exhausted`. The bulk must stop there, whatever the client code: `OPEN_FAILED` is an exhausted cause with the code `LINK_INVALID`.
- `LinkOpenResult.Opened` holds the link's expiry, which the drill-in repeats.
- 336 gives the gate a lock-only method. 341 gives the fan-out a shared semaphore and shows the reserve-first order and the late audit.

## Where the code differs from the design
- `SKIPPED_OVER_LIMIT` is no longer a status (0.8). The statuses are the seven of `SourceOutcome.Status`.
- One metric constant per status (OD-200-15 (b)), not a label.

## Contract
| Phase | Rule |
|---|---|
| Admission | a locked caller is refused whole (`LINK_ATTEMPTS_EXHAUSTED`), then more than `max-links` links (`BULK_TOO_LARGE`). Nothing is read |
| Verification | every link, in input order, through the gate. `Exhausted` refuses the call with that code: nothing read, nothing returned. Any other failure is counted in `invalidLinks` |
| Reading | in input order; each link reserves its reads first. No fit: `SCOPE_READ_BUDGET` for its target, and the run goes on. Not started by the deadline: `DEFERRED` |
| Status | what a single `follow` of the same link would report. A one-to-many link counts each item. A target the pipeline or a size rule refuses is `REFUSED` |
| Exceptions | statuses other than `ANSWERED`, or the ones asked for; never `SCOPE_READ_BUDGET`, `DEFERRED` or an invalid link. Over the cap: in turn by target label, then by status, then by index. Listed by index, then item |

Settings: `max-links` 100, `max-exception-links` 20, deadline `PT30S`, as a value in `OrchestrationOptions`. A bad value throws a plain `IllegalArgumentException`; the startup code comes in 345.

## Acceptance
- [ ] AC1 Each row of the contract table has a test, at the limit and one over where there is one.
- [ ] AC2 Counts are per target label and never added across targets: one target that fails every link and one that answers every link both show. All counts plus `invalidLinks` equal `requested`, or the number of items when a link expands.
- [ ] AC3 The result type holds no record, no field and no size: no component of it, at any depth, is a JSON node, a map of values or an `Object` (a reflection test). A counting validator shows that the pipeline ran for every link read, and a refusing one gives `REFUSED`.
- [ ] AC4 A drill-in link is the input link, character for character, with its own `expiresAt`. An item of a one-to-many link carries the translated link and `item`. Nothing is sealed in a bulk call.
- [ ] AC5 With 100 links whose first 19 are forged the call goes on; with the first 20 forged it is refused whole and nothing is read. An expired link, a page link and a link for a target no longer permitted are counted in `invalidLinks` and not by the limiter. The counter is the one `follow` and `list_sources` use.
- [ ] AC6 `exceptionsOmitted` is exact per target. The same request gives the same exceptions.
- [ ] AC7 Reads are charged as `follow` charges them, a resolver call included. A deferred link's reads are released.
- [ ] AC8 Audit: one event per link in input order, then one envelope, with one correlation id and `tool` `follow_bulk`, by the table in section 6. A `REFUSED` target is `DENY:<code>`. A deferred link has an empty subject and none is derived. If an event cannot be written the call is refused. A whole-call refusal in the verification phase has an event for each link looked at and the envelope.
- [ ] AC9 No token, key, record value or count is in any audit event, log line, metric or exception (every logger at TRACE).
- [ ] AC10 `Capability.FOLLOW_BULK` exists and no default grants it. There is one counter under `dataprism.bulk.links` for each status, each budget refusal, each deferral and each invalid link.
- [ ] AC11 The frozen lists gain only `BULK_TOO_LARGE`, `BULK_DEFERRED`, the bulk enums if any, the metrics and the one interface method. `follow` is unchanged.
- [ ] AC12 In a scratch copy each mutation fails a named test: skip validation because the record is dropped; add counts across targets; a new expiry on the drill-in; `REFUSED` left out; go on after `Exhausted`.
- [ ] AC13 `./mvnw -B verify` passes.

## Checks
- `bulk` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=BulkFollowTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*BulkFollowTest.xml`
  min-passing: 24  max-skipped: 0
- `audit` test — AC8, AC9, AC10
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=BulkFollowAuditTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*BulkFollowAuditTest.xml`
  min-passing: 9  max-skipped: 0
- `lists` read — AC11, AC12
  how: the frozen lists hold only the additions named; no existing `Follow*Test` is in the diff; the Outcome names the failing test of each mutation.
- `verify` command — AC13
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The `group` input and relation `0x04`: 348. The tool: 344. The configuration keys: 345.
- Audit-entry size and per-source authorisation by role: designed separately. Write the existing audit format and ask `SourceVisibility`.
