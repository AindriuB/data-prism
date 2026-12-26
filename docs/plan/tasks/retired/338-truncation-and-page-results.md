# 338 — Cut a scrubbed source tree at record boundaries, and give the result its marker and page fields

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/limits/RequestLimits.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/limits/RequestLimitsTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/truncation/**
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/truncation/**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/SourceResult.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/ResponseSize.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/IssuedLink.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceResultTruncationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/ResponseSizeTest.java
- data-prism-architecture/src/test/resources/freeze/enums.txt

## Goal
D-RM-12 (a) lets one source contribute only so much, cut between records and never inside one, with a marker that says what is missing. This task builds the parts that need no pipeline: the cutter as a pure function over a scrubbed tree, the result fields, their size, and the two caps in `RequestLimits`. 340 puts them into the pipeline.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md section 4 (what is cut, the marker, round-robin) and section 3.2 (`_page`). Decided: OD-B13 (60 records, 64 KB), OD-B18.
- `ResponseSize` holds the one size rule and the one record count. The per-source measure reuses them; do not write a second rule.
- `RequestLimits` is a record that many tests build with eight arguments. Keep an eight-argument constructor that fills the two new values with the smaller of the default and the whole-call cap, so that no caller changes.
- `IssuedLink` requires a `namespace`. A page link has none.
- No new Jackson mapper (docs/conventions.md). The cutter copies nodes.

## Contract
A record is the source's top-level record, or an object that is an element of an array. A record's own part is everything in it except its arrays of objects.

| Step | Rule |
|---|---|
| Start | Keep the top-level record's own part, with every array of objects empty. It counts as one record |
| Rotate | Visit the open arrays in ascending path order and take the next record of each, in the source's order. A taken record adds its own part; its own arrays of objects open, empty, under their indexed path (`routes[2].stops`) |
| Close | An array closes when it has no more records, or when its next record, or the marker its cut needs, would pass a cap. A closed array never reopens, so what is kept is a prefix |
| Mark | Each closed array with records left gets one marker `{path, kept, omitted, reason, next}`, in ascending path order. `reason` is `RECORD_CAP` when the record cap closed it, else `SIZE_CAP`; `RECORD_CAP` when both apply |
| Size | The measured size is `entity` plus `_truncated`, each `next` counted at the configured `max-length` |

The cutter answers one of three: the tree fits (returned untouched), the cut tree with its markers still without `next`, or "cannot be cut" with the code `TOO_MANY_RECORDS` or `RESPONSE_TOO_LARGE`. The last covers a top-level own part over the cap, a path over 64 bytes, and a path the caller says may not be shown. It also covers a top-level own part whose arrays need more room for their markers than the size cap leaves, even when some of those arrays would fit whole (amended 2026-12-26): `RESPONSE_TOO_LARGE`.

A page (amended 2026-12-26) takes whole records of its array from the offset, up to the page size, and stays within both caps with its markers counted. When the first of them does not fit whole, the page holds that record alone, cut by the rules above, with room kept first for the marker of the paged array when records remain in it. Each nested array that is cut has its own marker, whose path carries the indexes of the source's tree (`routes[11].stops`), not those of the page. When a later record does not fit whole, the page ends before it. When even the first record's own part does not fit with the markers it needs, the answer is "cannot be cut".

## Acceptance
- [ ] AC1 A tree within both caps is returned unchanged, with no marker. At exactly a cap nothing is cut; at one record or one byte more it is.
- [ ] AC2 Only whole objects in arrays are removed. An array of strings, a scalar and a nested object are never changed, whatever their size.
- [ ] AC3 For every marked array, what is kept is a prefix in the source's order and `kept + omitted` is the original count. A property test covers random trees with nested arrays.
- [ ] AC4 Two arrays over the cap share it in turn: neither is empty while the other holds two records more.
- [ ] AC5 The result after the cut is within both caps, markers included.
- [ ] AC6 Each "cannot be cut" case above is answered with its code and names no value.
- [ ] AC7 Slicing for a page: given a path, an offset and a page size, the function returns only that array's records from the offset, under its ancestors with no sibling field, at most the page size and within both caps, markers included, and says whether records remain. For a nested array each ancestor array holds one element. A first record that does not fit whole is returned alone and cut, as the contract says. A property test over random trees starts from the cut and follows every marker until none is left: unless a step answers "cannot be cut", every record comes back exactly once, in the source's order.
- [ ] AC8 `SourceResult` can carry `_truncated` and `_page {path, offset, kept, last}`, only on an `ANSWERED` source with an `entity`. A marker without a `next` cannot be built. `last` is true exactly when `_truncated` has no marker for the path of `_page`; a page may also carry markers for arrays nested in its one record. Neither field is serialised when absent, so every existing result is byte for byte the same.
- [ ] AC9 `IssuedLink` allows no `namespace` only for `rel` `page`, and then does not serialise it.
- [ ] AC10 `ResponseSize` counts both new fields. For random results its answer is never below the serialised length.
- [ ] AC11 `RequestLimits` refuses a per-source cap that is not positive or is above its whole-call cap.
- [ ] AC12 `enums.txt` gains the truncation reason, classified as leaving the process. No other frozen list changes.
- [ ] AC13 In a scratch copy each mutation fails a named test: keep a suffix; cut a scalar array; leave the marker out of the size; drain one array before the next; refuse a page whose first record does not fit whole.
- [ ] AC14 `./mvnw -B verify` passes.

## Amendments
- 2026-12-26, owner decision 1a on review finding f-0ppz: a page returns a first record that does not fit whole alone, with its nested arrays cut and marked. Before, such a record could not be passed and its marker's `next` always refused. It changes the page contract, AC7, AC8 and AC13, and the page format in design section 3.2 (`_truncated` may hold more than one marker, `last` is about the paged array only). A page keeps to the record cap as well as the size cap. The design and 340 are amended in the record of this wave.
- 2026-12-26, owner decision 2a on review finding f-8mnh: a source whose arrays need more room for markers than the size cap leaves is refused, not cut. The contract says so now; the code does not change. Rejected: looking ahead for arrays that fit whole.

## Checks
The counts for existing classes start from their test methods at 8427d32d, or from the task that adds the class.
- `cutter` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=SourceTruncationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*SourceTruncationTest.xml`
  min-passing: 18  max-skipped: 0
- `result` test — AC8, AC9
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=SourceResultTruncationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*SourceResultTruncationTest.xml`
  min-passing: 6  max-skipped: 0
- `size` test — AC10
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=ResponseSizeTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*ResponseSizeTest.xml`
  min-passing: 8  max-skipped: 0
- `limits` test — AC11
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=RequestLimitsTest`
  report: `data-prism-core/target/surefire-reports/TEST-*RequestLimitsTest.xml`
  min-passing: 12  max-skipped: 0
- `lists` read — AC12, AC13
  how: `enums.txt` is the only frozen list in the diff; the Outcome names the failing test of each mutation.
- `verify` command — AC14
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `DefaultContextOrchestrator`, sealing a `next`, and the drift check: 340.
- The two configuration keys and `INVALID_REQUEST_LIMITS`: 345.
- How large an audit entry may be: designed separately. Nothing here changes the audit.

## Outcome

Landed on 2026-12-26 as merge `0b8db342`, verified at `ac3f3719`. `SourceTruncation` cuts and pages a scrubbed tree at record boundaries, `SourceResult` can carry `_truncated` and `_page`, `ResponseSize` counts them, and `RequestLimits` has per-source caps of 60 records and 64 KB. Nothing calls the cutter yet: 340 puts it into the pipeline, so no response changes.

**Verification.** A full `verify` in four parts: 6,661 tests, 1 error, 42 skipped. The error was the known flake `HazelcastOversightTest.aPauseSetOnOneMemberIsObservedOnTheOther`, which passed alone. One fix round, for the owner's decision 1a.

**Mutations**, each in a scratch copy, in `SourceTruncationTest`:

| Mutation | Failed tests |
|---|---|
| keep a suffix | `oneRecordOverTheCapIsCut`, `everyCutKeepsAPrefixAndStaysWithinBothCaps` |
| cut a scalar array | `scalarsScalarArraysAndNestedObjectsAreNeverChanged` |
| leave the markers out of the size | `theMarkersCountAgainstTheSizeCap` |
| drain one array before the next | `arraysShareTheCapInTurn` |
| refuse a page whose first record does not fit whole | `aFirstRecordThatDoesNotFitWholeIsReturnedAloneAndCut`, `followingEveryMarkerGivesEveryRecordBackOnceAndInOrder` |
| no last-page branch | `aLastPageThatFitsOnlyWithoutAMarkerIsNotTruncated` |
| no release of a marker's room | `aCompletedArrayGivesItsMarkerRoomToTheOthers` |
| plain addition in place of the saturating sum | `anUnmeasurableValueNeverPassesTheSizeCap` |

**For 281.** Changelog: `RequestLimits` gains `maxRecordsPerSource` and `maxSourceResponseBytes` (defaults 60 and 64 KB; the eight-argument constructor stays); `SourceResult` gains `_truncated` and `_page`, absent unless set (the six-argument constructor stays); `IssuedLink.namespace` may be null for `rel` `page`. No migration.

**For 340.** The API of `SourceTruncation.page` is in the Context of its brief.

**Limits.** f-n3aj (NOTE): one null or non-object element in an array makes a source over a cap refused, not cut.
