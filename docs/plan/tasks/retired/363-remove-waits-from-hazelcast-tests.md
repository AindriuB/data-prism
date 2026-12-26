# 363 — Remove the fixed waits from the Hazelcast tests

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/TestMembers.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/HazelcastReservationTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalBoundedCleanupTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalCreationTokenTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalExpiryTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalQuorumTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalRaceTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ClusterLockTimeoutTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ClusterCutoverTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ClusterKeyMismatchTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/HazelcastOversightTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/KeyedScopeEndTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/KeylessMemberIsolationTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/LegacyOversightStateTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PauseDocumentTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PrivacyClusterMembershipTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/UnverifiedMemberTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/seal/SealedWritesTest.java

## Goal
The Hazelcast module is about 18 of the 26 minutes of a CI job, and much of that is waiting, not testing. The first member of each test cluster looks for a peer that is not up yet, tear-downs close the oldest member first, and some tests wait out production limits of 2 and 5 seconds. Remove those waits. No assertion is dropped and no main code changes.

## Context
Line numbers are at 8427d32d.
- **Start.** Hazelcast 5.7.0 waits a fixed 1 s when a listed peer refuses the connection. `TestMembers.pair` (:55-66), `MemberCardTest.pair` (:261), `HazelcastOversightTest` (:69 and `Mesh.addresses` :658), `UnverifiedMemberTest`, `ClusterCutoverTest`, `ClusterKeyMismatchTest` (:31) and `SealedWritesTest` (:57) give the first member such a list. A first member that lists only itself starts at once, and the second still lists both.
- **Stop.** Closing the oldest member first makes the survivor claim mastership, about 1 s. `MemberCardTest.Fixture.closeAll` (:226) and the tear-down loops of the classes in `Owns` do that. Close in reverse order.
- **Trial, 2026-12-25.** Both changes in a throwaway copy, side by side with the unchanged code: five suites went from 833 s to 572 s, and all 192 tests passed.
- **Write timeout.** `Fixture.environment` (:149) passes the 5 s production limit, and 14 tests of `MemberCardTest` wait it out. `shortWriteEnvironment` (:1107) already uses 300 ms.
- **Lock timeout.** `PauseDocumentTest.TIMEOUT` (:127) is the 2 s default. Five tests (:548, :616, :641, :663, :732) spend about 35 s on it, and `HazelcastOversightTest` :1112 about 19 s.
- **Lost backup acknowledgement.** Some tests lose 5 s at random while the second member joins. `hazelcast.operation.backup.timeout.millis` at 1000 in the shared test config bounds it. `MemberCardTest` :1220 pins the default, so do not set it as a JVM property.
- `PrivacyClusterMembershipTest` :109-114 polls for 15 s that two members stay apart, but the join is decided before `newHazelcastInstance` returns. `KeylessMemberIsolationTest` :193 starts a member with discovery on, although the refusal reads only the config.

## Acceptance
- [ ] AC1 No first member in the classes of `Owns` lists a peer that is not running, except in tests about discovery, splitting and healing. The Outcome lists those exceptions. `PrivacyClusterMembershipTest` keeps one test in which both members list each other.
- [ ] AC2 Every tear-down in `Owns` closes the newest member first, through one shared helper.
- [ ] AC3 The tests that wait out a write or lock limit use 300 to 500 ms, set per test. The tests that are about the default values keep them.
- [ ] AC4 `PrivacyClusterMembershipTest` still proves that a `none` member refuses a joiner, and either asserts at once or shortens the merge search so that the wait covers one.
- [ ] AC5 No test is removed, disabled or merged: each class runs at least as many tests as at 8427d32d, and the module at least 994. No main source file is in the diff.
- [ ] AC6 The log of a module run has fewer than 20 `Starting mastership claim process` lines (it had about 190; the target was 10, see the amendment), and the Outcome names the tests they belong to.
- [ ] AC7 The Outcome gives the class times before and after, measured on the same machine one after the other.
- [ ] AC8 In a scratch copy, these faults still fail a named test after the change: a card write that ignores its timeout; a pause that reports success when its lock was never taken.
- [ ] AC9 `./mvnw -B verify` passes.

## Amendment (owner, 2026-12-26)
AC6 asked for fewer than 10 lines. The finished branch has 18, down from 192: 4 are stops that a test in `Owns` makes on purpose, and 14 come from classes outside `Owns`. The owner relaxed the limit to fewer than 20, because what is left costs about 20 seconds a run (an estimate) and another round of building and measuring would cost more. Follow-up: `ApprovalIdLockTest`, `CounterLeaseExpiryTest`, `PendingOwnershipTest`, `ClaimInterleavingTest`, `PendingCapLockTest` and `HazelcastHardeningTest` still seem to close the oldest member first; moving them to the shared helper should leave about 9 lines.

## Checks
- `cards` test — AC1, AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=MemberCardTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 99  max-skipped: 0
- `stores` test — AC1, AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=HazelcastReservationTest,ApprovalBoundedCleanupTest,ApprovalCreationTokenTest,ClusterLockTimeoutTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 93  max-skipped: 0
- `oversight` test — AC1, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=HazelcastOversightTest,PauseDocumentTest,UnverifiedMemberTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 164  max-skipped: 0
- `membership` test — AC1, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=PrivacyClusterMembershipTest,KeylessMemberIsolationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 71  max-skipped: 0
- `evidence` read — AC5, AC6, AC7, AC8
  how: the diff holds only test files; the Outcome has the test counts, the log count, the times and the failing test of each fault.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The open flakes and the `FreePorts` limit: 364. Fix no flake here, even in a file you own.
- The spike tests: 366. Splitting `MemberCardTest` and parallel JVMs: 372.
- Sharing one cluster between tests: worth little once these waits are gone.

## Outcome

Landed on 2026-12-26 as merge `c9636008`, verified at `2e8868e0`. The Hazelcast module went from 23:00 to 9:48, measured on homelab under load, one run after the other, with 994 tests in both and none skipped. Mastership claim lines went from 192 to 18. Only test files changed.

**Verification.** A full `verify` at `2e8868e0` in four parts: 6,596 tests, 0 failed, 3 skipped. The code review was clean in the first round; it also broke the main code on purpose and saw the three held-write tests fail.

**What changed.** A first member starts alone, tear-downs stop the newest member first, the waited-out write and lock limits are 500 ms, and the test member configs bound the backup timeout to 1,000 ms. The one AC1 exception is `PrivacyClusterMembershipTest.twoMembersWithTheSameNameClusterAndADifferentNameDoesNot`, where both members still list each other. Three held-write tests keep 5 s and no longer wait it out, because the tick that starts the held write now runs off the test thread.

**Mutations** (AC8). A card write that ignores its timeout fails `MemberCardTest.aTickOnACommonPoolThreadIsBoundedWhileTheCardKeyIsLocked`; other card tests can hang under that fault, because the unbounded join cannot be interrupted. A pause that reports success without its lock fails one `HazelcastOversightTest` test and three `PauseDocumentTest` tests.

**Limits.** AC6 was relaxed by the owner from fewer than 10 lines to fewer than 20 (the amendment above). Three notes need no action: `aWaiterOnATentativeRecordWaitsPastTheStartupBound...` still waits out the default 17 s start budget (f-7q47), three tests wait out an explicit 1 s lock limit that their assertions are tied to (f-5s0a), and `ClusterCutoverTest.java:146` stops members newest first without the shared helper (f-kygp).
