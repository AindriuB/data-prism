# 343 — Follow many links in the orchestrator and return only how each ended

**Repo:** .
**Release:** 0.9.0
**Depends on:** 336, 341, 402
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
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/JsonTreeScrubbingEngineTest.java

## Goal
"For each of these records, does the other service know it?" needs one status per link, not one record per link. Add the orchestrator operation behind `follow_bulk`: it verifies every link, reads each target through the whole privacy pipeline, throws the record away, and returns counts per target with a drill-in link for the exceptions. The tool is 344; the group form is 348.

## Context
Line numbers are at 822f5249, which holds 339, 340, 341, 368 and 381. A bare `:n` is in `DefaultContextOrchestrator`.
- docs/plan/design/batch-and-bulk-follow.md sections 5 and 6; section 8 items 22 to 24. Decided: OD-B14 to OD-B16, OD-B20 to OD-B22, OD-B24 (b).
- `followChecked` (:1510) verifies one link and does its reads. The bulk verifies every link first and then reads, so the two parts have to come apart. Share the read step; the bulk path needs neither links nor markers.
- `LinkFollower.authorise` (`LinkFollower.java:127`) opens a link and then checks the live deployment. Three things are missing for the bulk:
  - `Refused` does not say whether the gate answered `Exhausted`. The bulk must stop there, whatever the client code: `OPEN_FAILED` is an exhausted cause with the code `LINK_INVALID` (`LinkAttemptGate.java:81`).
  - It accepts page links as well (:129). The bulk accepts `DIRECT` and `TRANSLATED` only, so that the gate itself refuses a page link, uncounted.
  - `Authorised` does not hold the link's expiry, which the drill-in repeats. `LinkOpenResult.Opened.expiry` has it.
- The lock check without a link is `LinkAttemptGate.lockRefusal` (:160, from 336). `LinkFollower` holds the gate, so it passes the call on.
- `follower` is null while links are off (:1512), and a scope without an end refuses every link (:1516).

**What 341 built and this task uses, not copies** (the invariants are in the Outcome of `retired/341-run-a-batch-of-entity-contexts.md`)

| Part | Where | For the bulk |
|---|---|---|
| Shared permits, order of starts, deadline, interrupt | `BatchDispatch`, public in `orchestration.batch` | A link is a `BatchDispatch.Item`. The first link not started ends the dispatch, so the deferred links are a suffix. The deadline runs from the first item that reads |
| Calls on shared permits | `executePlanned` with a semaphore and `queued` (:1374) | `fetchPlanned` (:1331), which `follow` uses, makes a limit of its own for each read. The window is the shorter of the request timeout and what is left of the bulk deadline, as in `Item.fetch` (:565) |
| Reserve, settle, give back | `reserveFor` (:1351), `settle` (:1395), `Item.giveBack` (:602) | A plan is executed or abandoned, and a reservation is settled once |
| No trace of a link never started | `Item.start` (:553), `writeBatchEvent` (:916) | The pseudonym is derived at the start and not before. A link never started has the event of an unread one |
| Late audit, one event each and then the envelope | `buildContexts` (:751), `refuseBatch` (:893), `writeEnvelope` (:929), `unwritten` (:941) | They name the batch tool and take a `BatchRequest`: make them general. An event that cannot be written refuses the call |
| Entry over the audit cap (356) | `record` (:1940), `reduce` (:1960) | An `ALLOW` event can come back as `DENY:AUDIT_ENTRY_TOO_LARGE`. A single `follow` is then refused, so the link counts as `REFUSED`: count after the events are written |

Where the bulk is not a batch:
- Evaluate each link alone. Do not unite raw values or run a final scan across links: no record leaves, and a value of another link would give a status that a single `follow` does not report. Keep no record once it is evaluated.
- A link that is not direct calls its resolver first, and only then knows its keys and reads. `chargeResolver` (:1850) reserves and settles in one step, so a link that may be deferred needs the two apart. Which link gets `SCOPE_READ_BUDGET` depends on the request and the budget only, never on timing (OD-B22).
- `follow` reads its deadline from `clock` and the dispatch from `fanOut.now()`. A test that moves time moves both.
- `CollectionPages.cut` (:121 there) seals a page link for a source over its per-source caps, and AC4 allows no sealing. `SourceTruncation.cut` (public) says without a link whether the source can be cut: it can, `ANSWERED`; it cannot, `REFUSED`. A source whose page link could not be sealed, or a response that only its links take over a whole-call cap, is refused by a single `follow` and `ANSWERED` here. State both in the Outcome as limits, for 349.

**Files.**
- `CodeSetFreezeTest` also finds the capability: `codes.txt` gains `not-a-code FOLLOW_BULK` beside the two codes of AC11, as 341 had to add `not-a-code GET_ENTITY_CONTEXTS`.
- `JsonTreeScrubbingEngineTest.everyRefusalPathIsReviewed` comes with 402 (read at f8bb393a, :186 and :213). It lists, for each file of the main code, the text of the path argument of every `new PrivacyRefusedException(`, and compares exactly. A `BULK_TOO_LARGE` with the path `"links"` adds that text to the entry of `DefaultContextOrchestrator.java`; a throw in `bulk/**` adds an entry for its file. A path is a fixed word or a position, never a name or a value. Change `REVIEWED_PATHS` only.
- 402 owns that test file until it lands. Start from a `main` that has 402, or merge `main` before the first edit there: without 402 the test does not exist. If another task adds a path as well, the second to land merges `main` and keeps both; a path that is missing or left over fails the build, so none is lost in silence.
- 342 runs beside this task and adds three `not-a-code` lines to `codes.txt`. Both only insert, in different places, so the second to land merges `main` and keeps both.
- `MicrometerPrivacyMetricsTest` and `SecurityPolicyTest` go through all metrics and all capabilities by themselves. No list of tools changes here: 344 adds the tool. The hint of `UNKNOWN_CAPABILITY` and its row in `docs/configuration.md` name each capability by hand; that is 345's, which owns both files.
- `BatchRig` and `FollowTest.FollowRig` cannot be reached from the package `bulk`. `CollectionTruncationTest.Rig` is public, but 345 owns its file: use it, do not change it.

**Left open by 341, for this task (f-n6h6).** Remove the private `audit` overload that nothing calls (:1905 to :1912), and correct the Javadoc of `FetchOutcome`, which links to `fetchAndScrub` (:1162): the method is `scrubAndValidate` now. No behaviour changes.

**A limit to keep (finding 347-1 of the review of PR 347).** A call that ignores its interrupt keeps its permit until it returns (`SourceFanOut.java:656`). With `max-concurrency` such calls (4 by default), all shared permits are gone, and every later item waits for the deadline and is `DEFERRED`, also where its other source, or its own target, is healthy. Bulk inherits this with the dispatch. Do not try to cure it by asking `busy` again when a link starts:
- `busy` (`SourceFanOut.java:207`) is private there, and that file is not in `Owns`.
- Apart from a half-open trial, it says yes only at `max-concurrency` leftover calls of one source. When they all come from this call, no permit is free by then, and the healthy source needs one too.
- To hand the permit back while the call still runs would put more than `max-concurrency` calls in flight, which AC7 of 341 forbids.

The next call to the same instance gets through while those calls still run: `plan` then finds the source busy, reports it `TIMED_OUT` without a call or a charge, and the healthy ones are read. State the limit in the Outcome, for 349.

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

**Reading of AC4 and the Status row (orchestrator, 2026-12-29):** nothing is sealed, so whether an over-large source is `ANSWERED` is decided with `SourceTruncation.cut`. The two rare cases that then differ from a single `follow` are stated as limits (Context).

**Amended (orchestrator, 2026-12-29, the owner may still change it), after the first review:**
- **Budget order (f-ax8z).** OD-B22 stays as it is: which link gets `SCOPE_READ_BUDGET` depends on the request, the budget and the keys the resolvers return, never on timing. So each read is reserved in input order whatever the state of its source, an open breaker or a busy source included, and what turns out not to be read is given back only when the dispatch has ended, never while a later link can still reserve. After the call the budget holds what single follows would have charged. A link that does not fit is `SCOPE_READ_BUDGET` also where its source would not have been called.
- **Position of an item (f-9wj8).** `item` is the position in the `items` that a `follow` of the link returns, as the design defines it. A follow leaves out a `REFUSED` item, so that exception has the link and no `item`. The audit name `target[i]` keeps the position of the key, as in a follow.
- **A link cut short (f-zx3c).** `TargetCounts` gains `truncatedLinks`: how many followed one-to-many links of this target had more keys than were read, because the resolver had more, the budget ended or the deadline passed. Null when there are none. It is where a follow sets `itemsTruncated`, and it is in no sum of AC2. Truncation is visible by design (`key-resolvers.md`).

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
- [ ] AC11a The three amended rules have a test each that fails at 2adcf712: the same request and budget give the same `SCOPE_READ_BUDGET` links whether a breaker opens before or after the next link starts; `item` of `[REFUSED, NO_DATA, ANSWERED]` points at the item that a follow of the link returns at that position; two resolved keys with room for one give `truncatedLinks` 1.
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

## Outcome

Landed 2026-12-29, verified at `4d16ee28` after two fix rounds. The whole verify at that head ran 7,649 tests, 0 failed, 42 skipped. The closing full review at high effort was clean and acceptance was approved. `ContextOrchestrator.followBulk` verifies every link, reads each target through the follow pipeline and returns only counts and drill-in links. No tool reaches it until 344.

**Invariants** (class comment of `BulkLink`). A link is evaluated alone against its own raw values. Nothing that costs or traces (breaker trial, reservation, pseudonym, resolver) happens before dispatch starts it, so a deferred link holds nothing. The next link starts only once the last read of this one holds its permit, so reads are reserved in input order. No record is held after fetch returns. `follow` and the bulk share `translate`, `readKeys`, `resultOf` and `followFinish`.

**Amended rules** (orchestrator, 2026-12-29; see `DECISIONS.md`). Every read is reserved in input order whatever the state of its source, and what is not read is given back only after the dispatch has ended. `item` is the position in the `items` that a follow returns; a `REFUSED` item, and a link that a follow refuses whole, has none. `TargetCounts.truncatedLinks` counts the one-to-many links that were cut short, and is null when there are none. A link that a follow refuses is in no `truncatedLinks`. Section 5 of the design now says this (f-3r6n).

**Fix rounds.** Round 1 reserved every read in input order, made `item` follow the follow items, added `truncatedLinks`, and added tests for seals and half-open trials. Round 2 took a link that a follow refuses out of `truncatedLinks`, gave its exceptions no `item`, and added three missing tests (f-vky3, f-1fcc, f-0w53; f-5gd8 and f-9hw7 are fixed there).

**Mutations** (scratch copy, one at a time). The first sweep had 38, all killed, the five of AC12 included. Round 1 had 23 and round 2 six. Each, apart from one named below, failed a named test, in these groups: the pipeline skipped or its refusal dropped; counts added across targets; the drill-in's expiry, sealing and item position; the lock, size and exhausted-gate refusals; the relations the gate accepts; the order of reservations, what is given back and when, and breaker trials abandoned; deadlines of the bulk, of a link and of a resolver; budget refusals, deferrals and their audit events; event order, fields and the envelope; the choice and the cap of exceptions; `truncatedLinks`; values or counts in a log or the envelope; one counter per status; the reservation tests of `follow`. One survivor, equivalent: setting truncated for direct links too, because a direct read has one key and is never truncated. The tests were written before the code but not run red first, since the API did not exist; the sweep is the evidence that they can fail.

**Frozen lists.** `codes.txt` gains `call BULK_DEFERRED`, `call BULK_TOO_LARGE` and `not-a-code FOLLOW_BULK`; `enums.txt` gains the ten `BULK_LINKS_*` metrics and `BulkFollowResponse$DeferredBy`; `spi-signatures.txt` gains `ContextOrchestrator.followBulk`; `REVIEWED_PATHS` gains `"links"`. The round 1 merge of 342 brought only its three `not-a-code` lines.

**Choices.** An unknown `exceptionStatuses` value matches nothing. Every event has the names disposition, the envelope too. Reserved argument names are on the envelope only.

**Limits (for 349).**

1. A source whose page link could not be sealed, and a response that only its links take over a whole-call cap, are refused by `follow` and `ANSWERED` here.
2. A call that ignores its interrupt keeps its permit (finding 347-1), so later links can be `DEFERRED` though their target is healthy.
3. A translated link with several keys is read one key after another and holds back the next link until its last read starts.
4. With links off every link is invalid.
5. A `SCOPE_READ_BUDGET` link has no subject in its event, also when its resolver was called.
6. Source calls of a bulk call carry no caller MDC, as in a batch.
7. A one-to-many link whose every answer is refused, or that the finishing step refuses, is not in `truncatedLinks` (a follow refuses it).
8. While a bulk call runs, the scope holds reads it may give back, so a concurrent call of the same scope can be refused.
9. (f-xsqq) When the breaker of a target opens part-way through a one-to-many link and the budget is short, the bulk can count the link in `truncatedLinks` where a follow reports `CIRCUIT_OPEN` items and no `itemsTruncated`.

**CHANGELOG (281 and 349).** Added follow_bulk orchestration (ContextOrchestrator.followBulk), capability FOLLOW_BULK (granted by no default), metrics dataprism.bulk.links.<status>, audit codes BULK_TOO_LARGE and BULK_DEFERRED.

**MIGRATION (281 and 349).** LinkFollower.Refused gains exhausted and Authorised gains expiry; OrchestrationOptions gains bulk (old constructors kept).

**Follow-up:** f-7edp, in `PLAN.md`.
