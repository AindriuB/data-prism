# 372 — Split MemberCardTest and run the Hazelcast tests in two JVMs

**Repo:** .
**Release:** 0.9.0
**Depends on:** 363, 364, 366, 400
**Owns:**
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberFixture.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardWriteProtocolTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardVerificationTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardStartTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardTrackerTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/MemberCardWrappersTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalBoundedCleanupTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ApprovalCapAtomicityTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/CachingSyntheticValueSourceTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ClusterKeyMismatchTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ClusterLockTimeoutTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/HazelcastHardeningTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/HazelcastOversightTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/KeyedScopeEndTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/LegacyOversightStateTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PauseDocumentTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PauseSplitBrainTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PeerCards.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/ReidentificationSealingTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/UnverifiedMemberTest.java
- data-prism-hazelcast/pom.xml

## Goal
`MemberCardTest` has 99 tests in 2,932 lines, and 13 other classes borrow its fixture. It is hard to read, and as one class it sets the shortest possible time for the module. Split it by subject, then run the module's test classes in two JVMs.

## Context
Line numbers are at 8427d32d; 363 and 364 move them.
- The split, with the test counts of the review: write protocol 27, verification 23, start 20, tracker 10, wrappers 19.
- `MemberCardTest.Fixture` (:77) and the static helpers around it (`passOnExecutor`, `establishPauseDocument` and others) move to `MemberFixture` first, in a commit of their own.
- **Trial, 2026-12-25.** Three JVMs on homelab, with the changes of 363 and 364 only in part: 7 min 39 s for the module against about 22 minutes, no port failure, and one failure, the flake that 364 fixes.
- JUnit parallelism inside one JVM is not possible: static hooks, system properties and `Hazelcast.shutdownAll()`.
- Peak heap was about 260 MB in one JVM. The runner has 4 cores and 16 GB, and homelab caps a full run at 8 GB.
- `FilterRejectionGuard` and the "no instance left" assertions hold for one JVM each, so forks do not disturb them.
- 400 fixes the test that failed CI attempt 4 of 74cfb783, on `main` first; 372 then takes `main` in, moves the fixed bodies, and starts its five CI runs again at the new head.

## Acceptance
- [ ] AC1 The first commit only moves the fixture. The second only moves tests. Every test method keeps its name and body, except for renamed references, and the five classes together run as many tests as `MemberCardTest` had before this task (99 at 8427d32d).
- [ ] AC2 `MemberCardTest` is gone. No new class is over 900 lines.
- [ ] AC3 The Hazelcast module runs in two JVMs, each with a heap limit. No other module changes.
- [ ] AC4 The module runs the same number of tests as before, and each class once.
- [ ] AC5 Five full module runs in a row pass on homelab, and five CI runs of this branch pass on both JDKs. A failure is reported, not rerun.
- [ ] AC6 The Outcome gives the module time in CI before and after. If two JVMs save less than a minute there, leave the split and take the forks out again.
- [ ] AC7 `./mvnw -B verify` passes within the 8 GB limit.

## Checks
- `split` test — AC1, AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=MemberCard*Test -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 101  max-skipped: 0
- `moves` read — AC1, AC3
  how: `git diff --color-moved=dimmed-zebra` shows only moved lines and references in the first two commits.
- `repeats` read — AC4, AC5, AC6
  how: the Outcome has the counts, the run ids and the times.
- `verify` command — AC7
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Forks in any other module, and more than two JVMs.
- Changing, merging or renaming a test.
- The homelab script that splits the verify by hand lives outside the repository. Say in the Outcome that its class lists need an update.
