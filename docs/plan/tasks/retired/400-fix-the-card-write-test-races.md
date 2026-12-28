# 400 — Fix four races in the card-write tests

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/HazelcastOversightTest.java

## Goal
A card-write test failed in CI because a late pass on the wrapper's executor changed what the test was about to read. Fix it, and three more tests in which the same kind of race was forced. The defects are in the tests: the product does not lose the change.

## Context
Line numbers are at 6e179c17. T1 to T3 are in `MemberCardTest`, T4 is in `HazelcastOversightTest`; `:n` alone is `MemberCards.java`. The evidence is in the debugging session's scratch folder, which the orchestrator names in the brief to the agent: `Forced400` and `hook.py` (the forcing), one log for each run, and `fix/fix.diff`. Its copy is the branch of 372, where T1 to T3 are in `MemberCardWriteProtocolTest`; `MemberCards.java` is the same on `main`.
- **T1** `aWriteWhoseCallersWaitTimedOutLaterCompletesAndMarksTheMovedDigestSoTheNextPassWritesIt` (:2594). CI run 52201017827, attempt 4, build (21): "[X1's atomic step saw the digest move] Expecting value to be true but was false". `declarations.report(moved)` sets the mark itself (:482) and submits a pass (:487, :1042). If that pass runs after the held write cleared its flag, `beginWrite()` takes the mark (:350-355) and writes the moved digest before the test reads `marked()`. Forced: 10 of 10 fail. The old body also passes 10 of 10 without X1's mark (:438), and no other `MemberCard*Test` covers the digest half of that condition. **Fix, tried:** assert that the mark is clear, then set `declarations.reportedDigest = moved` directly.
- **T2** `severalChangesWhileAWriteIsHeldProduceExactlyOneFurtherWriteWithTheLatestDigestAndSequence` (:1568) waits for the flag, then reads `writesStarted()`, which the executor increments only later (:1191). With a 100 ms lag there, 10 of 10 fail. Likely fix: wait for `writesStarted() - before == 1`.
- **T3** `aChangeLandingBeforeOrAfterTheDigestReadIsPublishedBeforeTheHalfLeaseRefresh` (:2542): `report(d2)` wakes a pass, and its count can rise between two reads. With the pass held and a 3 ms lag, 5 of 10 fail. Likely fix: drain the executor before the read (`drainExecutorForTest`, :731), or set `reportedDigest` and call `markPending()`.
- **T4** `afterClosingAWrapperOfALapsedMemberTheOtherWrapperStillSeesTheTrackedPeerAsUncovered` (:1489): a late pass of B rewrites B's card after the test deletes it. With each pass 40 ms late, 4 of 10 fail. Likely fix: drain B's executor before the delete.
- T2 to T4 were seen only when forced, and no fix was tried. The commands for T2 and T3 are in no `batch*.sh`: reproduce the old failure first.

## Decisions
Both by the orchestrator, 2026-12-28; the owner may still change them.
- **OD-400-1:** T2 to T4 go in this task, because 372 runs the module in two JVMs and makes a late executor more likely.
- **OD-400-2:** the fix lands on `main` before 372, because 372 may not change a test body.

## Acceptance
- [ ] AC1 Each of the four passes 10 of 10 under the forcing that failed its old body. The Outcome gives the forcing and the counts of the old and the new body. The hooks stay in the scratch copy.
- [ ] AC2 With X1's mark (:438) removed in a scratch copy, T1 fails.
- [ ] AC3 Each fix keeps what its test proves: for each of the four, the Outcome names one mutation of the product, made in a scratch copy, that the new body fails on. For T1 it is AC2.
- [ ] AC4 No test is renamed, removed or weakened, and both classes run as many tests as before (99 and 48). No wait on real time is added; a bounded wait for a state is not one. Only the two files change.
- [ ] AC5 `MemberCardTest` and `HazelcastOversightTest` pass 10 runs in a row. A failure is reported, not rerun.
- [ ] AC6 `./mvnw -B verify` passes.
- [ ] AC7 The Outcome holds the text of the row or rows for `docs/plan/known-flakes.md`: T1 with its CI run, T2 to T4 as seen only when forced.

## Checks
- `cards` test — AC4, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=MemberCardTest,HazelcastOversightTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 147  max-skipped: 0
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`
- `read` read — AC1, AC2, AC3, AC4, AC5, AC7
  how: the diff, and the counts, mutations and rows in the Outcome.

## Out of scope
- Any change in `src/main`, and any other test. The split and the two JVMs: 372. The edit of `known-flakes.md`: the record.

## Outcome

Landed 2026-12-28, verified at `381a4e8ce54416483d9344d9070797294fcd976a`. Only `MemberCardTest` and `HazelcastOversightTest` changed. No change in `src/main`, and no lost change was found in the product: the four defects are in the tests. A whole `./mvnw -B verify` passed (6875 tests, 0 failures, 0 errors, 42 skipped), and acceptance was approved after one fix round.

The fixes: T1 asserts that the mark is clear and then sets `reportedDigest` instead of calling `report()`. T2 waits for the flag and for `writesStarted() - before == 1`. T3 drains the executor right after its first tick: `report(d2)` submits its pass inside that tick, the executor has one thread and nothing else submits a writing pass in the test, so the test thread is then the only writer. T4 drains the peer's executor before it deletes the peer's card. T3 and T4 now declare `throws Exception`.

Forced failures, 10 repeats each, old body and new body. The hooks stayed in the scratch copies.

| Test | Forcing | Old | New |
|---|---|---|---|
| T1 | the submitted pass held until the outstanding write clears | 10 | 0 |
| T2 | 100 ms lag before the write count on the executor | 10 | 0 |
| T4 | each submitted pass 40 ms late | 5 | 0 |

T3 was forced three ways, against the old body, the round-0 body (at `9c49ea14`) and the final body.

| T3 forcing | Old | Round 0 | Final |
|---|---|---|---|
| pass held after the write, 3 ms count lag | 6 | 1 | 0 |
| 5 ms stall between the due check and `beginWrite` | 6 | 10 | 0 |
| 200 ms stall there | 0 (the old body never saw the third write) | 10 | 0 |

Product mutations in a scratch copy, each failing the new body: for T1, X1 sets no mark on a moved digest or generation; for T2, `beginWrite` ignores the held flag; for T3, X1 clears the mark, and separately W1 keeps it (10 of 10 each on the final body); for T4, `close()` clears the instance's tracked map.

No test was renamed, removed or weakened, no wait on real time was added, and the two classes still run 99 and 48 tests. Both passed 10 runs in a row at the verified commit.

Limits: T2 to T4 were seen only when forced. The drain is an unbounded `get()` on the executor, as at its other callers, and T4 has no `@Timeout`. The T4 drain covers the passes queued by then, not one that a later document change on the peer would submit.
