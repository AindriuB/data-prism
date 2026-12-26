# 341 — Run a batch of entity contexts in the orchestrator, with per-item outcomes

**Repo:** .
**Release:** 0.9.0
**Depends on:** 337, 339, 340, 369, 373
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/Capability.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/metrics/Metric.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/metrics/PrivacyMetricsTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/CapabilityKnownSetTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/ContextOrchestrator.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/OrchestrationOptions.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/SourceFanOut.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/batch/**
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/batch/**
- data-prism-architecture/src/test/resources/freeze/codes.txt
- data-prism-architecture/src/test/resources/freeze/enums.txt
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt

## Goal
An investigation names hundreds of items, and one call per item costs a model round trip each. Add the orchestrator operation behind `get_entity_contexts`: it runs each item as a full `get_entity_context`, in input order, under one deadline, one concurrency limit and one response cap, and gives each item its own outcome. The tool itself is 342.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md sections 1, 2 and 6; section 8 items 14 to 18 and 24. Decided: D-RM-7, OD-B7 to OD-B11, OD-B16 (b), OD-B19.
- `DefaultContextOrchestrator.buildContext` (:201) makes its own correlation id, reserves its own reads and writes its own audit event. A batch needs those three steps apart: ids are shared, reservations come first, and events wait until the outcomes are final. Share the code with the single call; do not copy the pipeline.
- `ContextOrchestrator.follow` is a `default` that throws. The batch method is added the same way.
- `SourceFanOut.execute` (:449) makes a new semaphore per call, so parallel items would each get `max-concurrency`. The batch passes one semaphore to all.
- `fanOut.plan` can hold a breaker trial: a planned item that does not run is given back with `abandon`.
- `RealNamesPolicy` has the scope-pattern grammar that per-scope sizes reuse.
- `Metric` takes no label: OD-200-15 (b) gives each outcome its own constant.

## OD-341-1 (decided (a), owner, 2026-12-25; amends OD-B19): the audit event of an item that was read and then deferred by the response cap
Section 6 gives every deferred item an event with an empty subject and no sources. OD-B19 decided the empty subject because nothing was read. But an item deferred by `RESPONSE_CAP` was read. As written, a read of personal data would leave no record of its subject or its sources.
- **(a), chosen:** such an item's event has the pseudonym, sources and dispositions of the read, with `DENY:BATCH_DEFERRED`. Only an item deferred by `DEADLINE`, which was never read, has the empty event.
- **(b):** as section 6 is written: empty for both.

AC8 follows (a).

## Contract
| Outcome | When | Reads |
|---|---|---|
| `DONE` | the single call would have answered | charged |
| `REFUSED` with the single call's code | the single call would have been refused, `AUDIT_ENTRY_TOO_LARGE` included (AC15); or the item is first in the response and does not fit an empty one (`RESPONSE_TOO_LARGE`) | as the single call; a refused reservation charges nothing |
| `DEFERRED`, `DEADLINE` | not started when the batch deadline passed | released |
| `DEFERRED`, `RESPONSE_CAP` | read, but it or an earlier item passed the batch cap | stay charged |

The batch settings (default size 16, ceiling 64, scope sizes, response cap, deadline `PT30S`) are a value in `OrchestrationOptions` with those defaults. A bad value throws a plain `IllegalArgumentException`; the startup code comes in 345.

## Acceptance
- [ ] AC1 A batch of the scope's size runs. One item more is refused whole with `BATCH_TOO_LARGE` before any item is resolved, any read reserved, any source called or any pseudonym derived (counting stubs). The first matching scope pattern sets the size. The refusal compares with the scope's size, not with the ceiling.
- [ ] AC2 `results` has one entry per item in input order, whatever order they finish in. `summary` counts them. `limits.batchSize` is the scope's size. The same entity twice is read and charged twice.
- [ ] AC3 For each cause of refusal (selection, label, budget, no data, scrubbing, validation, size) the other items are `DONE`, and the item's code is the one the single call gives.
- [ ] AC4 Reservations are made in input order, one atomic step per item, before any source is called. An item that does not fit is `REFUSED` with `SCOPE_READ_BUDGET`, and a later item on another subject still runs.
- [ ] AC5 `DEFERRED` items are always a suffix (a property test over random completion orders with a fixed clock). An item in flight at the deadline finishes with its open sources `TIMED_OUT`.
- [ ] AC6 The batch cap measures the whole body, wrappers and envelope included, by the `ResponseSize` rule. Tested at the cap and one byte over. Every batch returns at least one `DONE` or `REFUSED` item.
- [ ] AC7 Never more than `max-concurrency` source calls of one batch are in flight.
- [ ] AC8 Audit: one event per item in input order, then one envelope, all with the batch's correlation id and `tool` `get_entity_contexts`. An item event has the fields a single call's has. Deferred items are recorded as OD-341-1 decides, with `DENY:BATCH_DEFERRED`; for a `DEADLINE` item no pseudonym is derived. The envelope has an empty subject and no sources. If any event cannot be written, the call is refused and nothing is returned.
- [ ] AC9 Every item passes the whole pipeline, and the assembled body passes the response validators once more as one tree. A violation there refuses the item that holds it with `VALIDATION_FAILED`; one that belongs to no single item refuses the call.
- [ ] AC10 `Capability.GET_ENTITY_CONTEXTS` exists and no default grants it. `dataprism.batch.items.done`, `.refused` and `.deferred` count outcomes.
- [ ] AC11 The frozen lists gain only `BATCH_TOO_LARGE`, `BATCH_DEFERRED`, the batch enums, the metrics and the one interface method.
- [ ] AC12 The single tools' results, audit events and charges are unchanged: no existing assertion is edited.
- [ ] AC13 In a scratch copy each mutation fails a named test: `>=` for `>` on the size; results in completion order; one charge per batch; the envelope left out of the size; the first item deferred instead of refused; a failed item failing the call.
- [ ] AC14 `./mvnw -B verify` passes.
- [ ] AC15 An item whose event is over the audit cap gets the reduced event of 356 and `outcome: REFUSED` with `AUDIT_ENTRY_TOO_LARGE`, and none of its data leaves. The later items keep their outcomes and events, `summary` and the metrics count it as refused, and the body that leaves is within the cap of AC6. An item already refused or deferred keeps its own code and gains only the marker.

## Checks
- `batch` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=EntityContextBatchTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*EntityContextBatchTest.xml`
  min-passing: 24  max-skipped: 0
- `audit` test — AC8, AC9, AC10, AC15
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=EntityContextBatchAuditTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*EntityContextBatchAuditTest.xml`
  min-passing: 12  max-skipped: 0
- `lists` read — AC11, AC12, AC13
  how: the frozen lists hold only the additions named; no existing test class outside Owns is in the diff; the Outcome names the failing test of each mutation.
- `verify` command — AC14
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The tool, its schemas, the rate-limit charge and the approval binding: 342. The configuration keys: 345.
- Any change to the reduce step of 356, or to the grant check of 354: call both as they are.
- A continuation link for a batch: the design has none.
