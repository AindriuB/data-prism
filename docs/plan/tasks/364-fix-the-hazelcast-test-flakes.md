# 364 — Fix the Hazelcast test flakes and the port allocator

**Repo:** .
**Release:** 0.9.0
**Depends on:** 363
**Owns:**
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/FreePorts.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/FreePortsTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/SpikePorts.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PeerCards.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/HazelcastOversightTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/KeyedScopeEndTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/UnverifiedMemberTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/HazelcastReservationTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ClusterLockTimeoutTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/KeyedLockHoldTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalBoundedCleanupTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalRetentionTest.java

## Goal
Two Hazelcast tests have failed on `main` with a known cause that nobody has fixed, several more depend on the speed of the machine, and `FreePorts` gives up too early when two builds run side by side. Fix them in the tests. This replaces the two `MemberCardTest` rows of 322 and adds the flakes that 322 does not have.

## Context
Line numbers are at 8427d32d; 363 moves them.
- **Pause seen on the other member.** `HazelcastOversightTest.aPauseSetOnOneMemberIsObservedOnTheOther` (:111) failed in CI run 50887866510 and again in a local trial on 2026-12-25. Member A makes three pauses, and its card, written later, can still show an earlier digest when B resumes. B refuses, as designed. `KeyedScopeEndTest.awaitEveryPeerCardCoversTheStoredDocument` (:98-125) already waits for exactly this. Move it to a shared helper, `PeerCards`, and use it in both.
- **Departed members.** `MemberCardTest.whatIsRememberedAboutDepartedMembersIsPruned` (:1042) failed in run 43706250356. Likely cause: the join queues a look on the card executor, which can overlap the test's own `cards.tick()`. `passOnExecutor` (:700) queues a look behind it.
- **From 322.** The test that 303 fixed never asserts that the card was stale before the release (about :1841). `aSecondWrapperUsesTheSameMainDocument…` (:1901) waits on `pauseDigest() != null`, and the loop after it never submits a pass, so a left-over mark would time out.
- **Real-time limits.** `HazelcastReservationTest` :510 allows 3 s against a 20 s lock timeout. `ClusterLockTimeoutTest` :113 and `KeyedLockHoldTest` :131 allow timeout plus 500 ms; the first failed once at 876 ms. `ApprovalBoundedCleanupTest` :387-402 must finish a create inside a 300 ms lock wait, and failed on 2026-10-29. `ApprovalRetentionTest` :257 has the lease race already fixed in `ApprovalIdLockTest`.
- **Ports.** `FreePorts` tries three times (`claimPorts`), and a claim lasts until the JVM exits. One module run claims about 900 of 12,000 ports. A simulation beside a second full JVM gave a failure in 10 to 61 percent of runs, depending on how full that JVM's claims are; with 20 or more attempts there was none. `SpikePorts` holds a copy of the loop.

## Acceptance
- [ ] AC1 `aPauseSetOnOneMemberIsObservedOnTheOther` waits until A's card carries the stored digest before the resume. With A's card write held back in a scratch copy, the old test fails and the new one passes.
- [ ] AC2 The pruning test's look runs behind any queued look. With the join look held back in a scratch copy, the old test fails and the new one passes. If the old test does not fail, the Outcome says that the cause is not confirmed, and the row stays `open`.
- [ ] AC3 The two items from 322 are done: the stale card is asserted before the release, and the second-wrapper test waits for the digest it means.
- [ ] AC4 Each limit under "Real-time limits" is long enough that only the fault it guards can reach it. The Outcome gives, for each, the limit and what a faulty implementation would take.
- [ ] AC5 A port held by another JVM costs `FreePorts` no attempt it cannot spare: with 25 percent of the range locked by a second process, 1,000 claims of two consecutive ports all succeed. `SpikePorts` uses the same code or the same limit.
- [ ] AC6 A range with no free run left still fails with a clear message, and does not loop for ever.
- [ ] AC7 No assertion is dropped and no main source file is in the diff.
- [ ] AC8 Each test named above passes 20 times in a row, and 5 times with one CPU.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
- `ports` test — AC5, AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=FreePortsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 4  max-skipped: 0
- `flakes` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=HazelcastOversightTest,MemberCardTest,KeyedScopeEndTest,HazelcastReservationTest,ClusterLockTimeoutTest,KeyedLockHoldTest,ApprovalBoundedCleanupTest,ApprovalRetentionTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 277  max-skipped: 0
- `repeats` read — AC1, AC2, AC4, AC7, AC8
  how: the Outcome has the forced failures, the limits and the repeat counts.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- Since 366 the eight spikes are skipped unless `-Ddataprism.spikes=true` is set, and the checks above do not set it. A change to `SpikePorts.java` needs a spike run with it: add `-Dtest=*SpikeTest -Ddataprism.spikes=true`.

## For the record of this task
Corrections to `known-flakes.md`, found in CI history:
- `aPauseSetOnOneMemberIsObservedOnTheOther` is not local only: run 50887866510 on `main`, 2026-12-21, build (25), and a local three-JVM trial on 2026-12-25. Seen again on 2026-12-26 in the split verify of 338 at ac3f3719 (two builds side by side; it passed alone).
- It needs a row for `MemberCardTest.whatIsRememberedAboutDepartedMembersIsPruned:1042`: run 43706250356 on `main`, 2026-11-15, build (21).
- `ApprovalRaceTest:78` (run 40925073599) and `MultiMemberOperatorTest` (runs 40580722625 and 40650012684) have no row; later changes fixed both.
- These open rows were closed by later changes: the three with the serialisation-filter rejection (227), `SealedWritesTest` and the `UnverifiedMemberTest` set-ups (294), and `SourceCircuitBreakerTrialTest` (246).

## Out of scope
- The two other copies of the port loop: `OperatorHarness` is in 370 and `ClusterConfigurationTest` in 371.
- Letting an operator's resume succeed while a peer's card is stale: it fails closed by design.
- The rows of `known-flakes.md`: the record of this task updates them.
