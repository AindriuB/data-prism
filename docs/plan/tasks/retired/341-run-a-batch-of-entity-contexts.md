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
- `SensitiveDataScanner` reads at most 256 KiB of text and 16 levels in one scan. `SensitivePatternValidator` reports a scan that stopped early as `SCAN_INCOMPLETE` (`RESPONSE_TOO_LARGE_TO_SCAN`) at `$`, which names no item. The default response cap is 512 KiB, so a batch can pass the cap and still be too much for one scan.

## OD-341-1 (decided (a), owner, 2026-12-25; amends OD-B19): the audit event of an item that was read and then deferred by the response cap
Section 6 gives every deferred item an event with an empty subject and no sources. OD-B19 decided the empty subject because nothing was read. But an item deferred by `RESPONSE_CAP` was read. As written, a read of personal data would leave no record of its subject or its sources.
- **(a), chosen:** such an item's event has the pseudonym, sources and dispositions of the read, with `DENY:BATCH_DEFERRED`. Only an item deferred by `DEADLINE`, which was never read, has the empty event.
- **(b):** as section 6 is written: empty for both.

AC8 follows (a).

## OD-341-2 (decided (a), owner, 2026-12-29; amends AC9): a batch with more text than the final scan can read
As AC9 was written, a scan that ran out refused the whole call: 14 items of 20,000 characters, each of them `DONE` alone, gave `VALIDATION_FAILED` with 14 reads charged, and again on every retry.
- **(a), chosen:** cut the batch at the scan. The items that fit leave, and the rest are `DEFERRED` with `RESPONSE_CAP`.
- **(b):** scan each item alone, and look only for raw values across items. A weaker last check: a pattern rule would no longer see the items together.
- **(c):** a larger scan budget for a batch. It costs time and only moves the limit.
- **(d):** keep the refusal and document it.

The raw values of every item that was read stay prohibited, those of a deferred or refused item included. So an item can be refused because it shows a value that is protected in another item, although a call for it alone would answer. That is the strict rule, kept on purpose; 342 and 349 tell the client.

AC9 and AC16 follow (a).

## Contract
| Outcome | When | Reads |
|---|---|---|
| `DONE` | the single call would have answered | charged |
| `REFUSED` with the single call's code | the single call would have been refused, `AUDIT_ENTRY_TOO_LARGE` included (AC15); or the item is first in the response and does not fit an empty one, or cannot be scanned completely as the only item of the assembled body (`RESPONSE_TOO_LARGE`); or the final scan finds a violation in it (`VALIDATION_FAILED`) | as the single call; a refused reservation charges nothing |
| `DEFERRED`, `DEADLINE` | not started when the batch deadline passed | released |
| `DEFERRED`, `RESPONSE_CAP` | read, but it or an earlier item passed the batch cap, or was more than the final scan could read | stay charged |

**The final scan.** After the cut of AC6, the validators run over the assembled body: one flat array of the trees, links and markers of every item that is still `DONE`. An item sits no deeper in it than in its own call. The first row that applies decides:

| A run of the validators finds | Then |
|---|---|
| nothing | this body leaves |
| a violation that belongs to no single item, other than `SCAN_INCOMPLETE` at `$` | the call is refused, also when the scan was incomplete |
| violations in named items | those items are `REFUSED` with `VALIDATION_FAILED`, and the validators run again |
| only an incomplete scan, two or more items in the body | a suffix of the batch is `DEFERRED` with `RESPONSE_CAP`, and the validators run again |
| only an incomplete scan, one item in the body | that item is `REFUSED` with `RESPONSE_TOO_LARGE`; the items after it that the scan deferred stay `DEFERRED` |

An item that its own call could not scan never gets here: it is `REFUSED` with the code of the single call (AC3). A cut takes every later item, one that was already refused included, as the cut of AC6 does.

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
- [ ] AC9 Every item passes the whole pipeline, and the assembled body passes the response validators once more as one tree, by the table "The final scan" (OD-341-2):
  - No tree, link or marker of an item leaves unless one complete scan without a violation covered it together with all the others that leave.
  - A violation refuses the item that holds it with `VALIDATION_FAILED`. One that belongs to no single item refuses the call, except an incomplete scan.
  - An incomplete scan cuts the batch as the response cap does. The prefix that stays is the longest one that is scanned completely, its refused items left out. Every later item is `DEFERRED` with `RESPONSE_CAP`, its reads stay charged, and its event is as OD-341-1 (a) says.
  - An item that cannot be scanned completely as the only item of the body is `REFUSED` with `RESPONSE_TOO_LARGE`, never deferred. So a retry that starts at the first deferred item always makes progress.
  - The validators run over the assembled body at most n + 1 times for n items, and once when the first run finds nothing. That bound does not depend on the length of the text.
  - `DEFERRED` stays a suffix (AC5). `summary`, `limits`, the metrics and the events agree with what leaves. An incomplete scan that ends in a cut is not counted as a validation failure.
  - The raw values of every item that was read are prohibited in every run, those of deferred and refused items included.
- [ ] AC10 `Capability.GET_ENTITY_CONTEXTS` exists and no default grants it. `dataprism.batch.items.done`, `.refused` and `.deferred` count outcomes.
- [ ] AC11 The frozen lists gain only `BATCH_TOO_LARGE`, `BATCH_DEFERRED`, the batch enums, the metrics and the one interface method.
- [ ] AC12 The single tools' results, audit events and charges are unchanged: no existing assertion is edited.
- [ ] AC13 In a scratch copy each mutation fails a named test: `>=` for `>` on the size; results in completion order; one charge per batch; the envelope left out of the size; the first item deferred instead of refused; a failed item failing the call; the body returned after an incomplete scan.
- [ ] AC14 `./mvnw -B verify` passes.
- [ ] AC15 An item whose event is over the audit cap gets the reduced event of 356 and `outcome: REFUSED` with `AUDIT_ENTRY_TOO_LARGE`, and none of its data leaves. The later items keep their outcomes and events, `summary` and the metrics count it as refused, and the body that leaves is within the cap of AC6. An item already refused or deferred keeps its own code and gains only the marker.
- [ ] AC16 One test for each of these cases of AC9, eight in all:
  1. 14 items of 20,000 characters, one source, default settings and the real `SensitivePatternValidator`: some are `DONE` and the rest `DEFERRED` with `RESPONSE_CAP`; `summary`, metrics, charged reads and events agree. A second call that starts at the first deferred item returns that item `DONE`.
  2. With a small scan budget, a body of exactly the budget leaves whole, and one character more defers only the last item.
  3. An item that its own call cannot scan is `REFUSED` with the single call's code, and the other items are `DONE`.
  4. An item that passes its own call but cannot be scanned as the only item of the body (a stub validator) is `REFUSED` with `RESPONSE_TOO_LARGE`, and the items after it are `DEFERRED`.
  5. A cut with a refused item before it and one after it: the first stays `REFUSED`, the second is `DEFERRED`.
  6. An incomplete scan together with another violation that belongs to no item refuses the call.
  7. An item before the cut shows a raw value of an item that the scan deferred: it is `REFUSED` with `VALIDATION_FAILED`.
  8. The number of runs is at most n + 1 with a cut, the same for longer texts with the same cut, and one for a clean batch.

## Checks
- `batch` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=EntityContextBatchTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*EntityContextBatchTest.xml`
  min-passing: 24  max-skipped: 0
- `audit` test — AC8, AC9, AC10, AC15, AC16
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=EntityContextBatchAuditTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*EntityContextBatchAuditTest.xml`
  min-passing: 31  max-skipped: 0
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
- `SensitiveDataScanner`, its budget and the validators: unchanged (OD-341-2 (c) was not chosen).

## Outcome

Landed 2026-12-29, verified at `017b8e08` after four fix rounds, the first of them with the amended AC9. The whole verify at that head ran 7,373 tests, 0 failed, 42 skipped. The closing full review at high effort was clean and acceptance was approved.

**What the rounds changed.** Round 1: the final scan cuts a batch by OD-341-2 where it refused the whole call, every record an item read is prohibited before scrubbing, and an item refused before evaluation is marked in its event. Round 2: the raw values of every record are collected before any item is evaluated, and a failure refuses the whole call. Round 3: on that path every read item is still evaluated, so that its event is complete. Round 4: an item that was refused by itself keeps its own code in its event.

**Invariants, dispatch and cap** (written in `BatchDispatch`, `BatchCap` and `DefaultContextOrchestrator.Item`). Every item is selected and reserved, in input order, before any source is called. Items start in input order on the calling thread; the first one not started ends dispatch, so `DEFERRED` with `DEADLINE` is a suffix. The deadline runs from the first item that reads; an item starts only before it and with a permit free; the next item is looked at only once every call of the last holds a permit or gave up. All items share one semaphore. A plan is executed or abandoned (breaker trial) and a reservation is settled once: by the fetch, or given back in full. Scrub, validate and assemble run on the calling thread after all fetches. The cap is decided in input order with every later item counted as deferred; item 0 is refused, never deferred. An outcome is final only when its audit event is written. The audit follows whether the item was started, not its outcome: never started means an empty subject and no sources.

**Invariants, final scan.** `DEFERRED` by the deadline is final at dispatch. `DONE` is not final until the scan passed and its event is written. Outcomes move one way. A cut takes every later item, so `DEFERRED` is a suffix. `BatchCap` checked every prefix with the rest deferred and a refusal only shrinks an entry, so a cut by the scan stays within AC6.

**Invariant, a refusal of the whole call after items ran** (uncollected raw values or a broken fetch). Collection goes on past a failure, the first failure in input order gives the code, and every read item is evaluated before the call is refused, ahead of the cap and the final scan. In the events, an item refused before or during its own evaluation keeps its own code, every other started item (done, lost or uncollectable) has the code of the call, and no item outcome is counted. Evaluating first is safe (read, not run): `evaluate` writes no audit event and `CollectionPages` holds no state per call; the per-source metrics count the work as in a single call. If the evaluation of an uncollectable item also refuses it, its event has that refusal code (read, not run).

**AC13 mutations.** Each named mutation fails a named test: `>=` on the size (`batchOfTheScopesSizeRuns`), completion order (`deferredItemsAreAlwaysASuffix`), one charge per batch (`oneByteOverDefersTheLastItem`), the envelope left out of the size (`theBodyIsAlwaysWithinTheCap`), the first item deferred (`firstItemThatDoesNotFitIsRefused`), a failed item failing the call (`refusedItemLeavesTheOthersDone`), and the body returned after an incomplete scan (`aBatchOverTheScanBudgetIsCut`).

**Other mutations.** Each of these groups fails a named test: size resolution; the byte count of the cap; release of reservations and breaker trials; deadline, permits and interrupt; audit fields, order and unwritable events; the union of prohibited and emitted values; the repeat of the scan and the cut; counting of outcomes; and the collection of raw values and the refusal that follows it.

**Survivors.**
- Dropping `requireAllowed` on the envelope is equivalent: a reduced envelope entry is never smaller than the full one, so an over-large envelope ends in `DenialAuditFailedException` before that line.
- `failure=` in place of `refuse()` in `start` differs only for a `PrivacyRefusedException` from pseudonym derivation, for which the single call writes no event, so there is nothing to match. (The same survivor in `fetch` is gone with round 2.)
- `evaluate` not skipping a lost item is equivalent: it has no records, so evaluating it throws before any source outcome, and that refusal is dropped.
- Stopping the collection of an item at its first failure is equivalent: the call is refused before the scan, the only reader of the other items' values, and `evaluate` collects each item's values again.

**Frozen lines added.** `codes.txt`: call `BATCH_DEFERRED`; call `BATCH_TOO_LARGE`; not-a-code `GET_ENTITY_CONTEXTS`. `enums.txt`: `BatchResponse$DeferredBy` (out: `DEADLINE`, `RESPONSE_CAP`); `BatchResponse$Outcome` (out: `DEFERRED`, `DONE`, `REFUSED`); `Metric` gains `BATCH_ITEMS_DEFERRED`, `BATCH_ITEMS_DONE`, `BATCH_ITEMS_REFUSED`. `spi-signatures.txt`: the `ContextOrchestrator.buildContexts` default.

**Limits** (read from the code, not run, unless a test is named).
1. Removed by OD-341-2: a batch with more text than one scan reads is cut, not refused.
2. Raw values are united over the batch: a value classified in one item and plain in another refuses the second, which a single call would answer (`rawValueOfAnotherItemIsCaught`). This is the strict rule, kept on purpose; 342 and 349 tell the client.
3. All items are planned before any call: a breaker that opens mid-batch does not stop later items, and a half-open trial goes to the first item only.
4. If an audit write fails mid-batch, the call is refused; earlier items already have `ALLOW` events and later ones have none.
5. The fetched records of all items are held until dispatch ends; scrubbing runs afterwards and is not under the deadline.
6. A cap of at least `max-response-size` and a deadline of at least `per-source-timeout` are not checked here (345). A cap too small even for one refusal refuses the call with `RESPONSE_TOO_LARGE`.
7. An interrupted caller defers the unstarted items as `DEADLINE`.
8. An item too long to scan alone that follows others is `DEFERRED`, and `REFUSED` when a retry starts at it. A cut costs one scan run per dropped item. `RESPONSE_TOO_LARGE` from the scan counts one validation failure.
9. An `Error` (not a `RuntimeException`) from the resolver or the fan-out propagates with no audit event, as in a single call.

**For 281, CHANGELOG.** `get_entity_contexts` is prepared in the orchestrator (`ContextOrchestrator.buildContexts`, capability `GET_ENTITY_CONTEXTS`, granted by no default; metrics `dataprism.batch.items.done`, `.refused`, `.deferred`). The tool itself comes in 342. A batch with more text than one scan reads is cut, not refused.

**For 281, MIGRATION.** None. `OrchestrationOptions` gains a batch component and keeps its old constructors.
