# 369 — Shorten the real waits in the core, orchestration and connector tests

**Repo:** .
**Release:** 0.9.0
**Depends on:** 351, 354
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/audit/AuditEventListeners.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/audit/AuditEventListenerTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/SourceFanOut.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceFanOutTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceFanOutLeftoverCallsTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceFanOutDeadlineRacesTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceFanOutDeadlineTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceFanOutStarvationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/PerSourceBudgetChargeTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/OutboundCorrelationHttpTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/MutualTlsRestClientsHttpsTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourceRoutesTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/Harness.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/ProbeTransportTest.java

## Goal
About 27 seconds of each CI job go on fixed waits in these three modules, and one of the waits hides a test that does not test what it says. Make the waits injectable or remove them, with the production values unchanged.

## Context
Line numbers are at 8427d32d.
- `SourceFanOut.java:77`: `CANCEL_GRACE` is 500 ms, and tests wait it out 21 times (about 10 s). The package-private constructor (:117) is the place to pass it. Removing `awaitUnwind` (:909) breaks no test today.
- `AuditEventListeners.java` has fixed waits of 1,000 ms (:42, :251, :268) and 200 ms (:152). Four tests wait them out, about 6 s. The package-private constructor (:67) already takes other times.
- `AuditEventListenerTest` :248 asserts that recording took under 200 ms of real time. :183 proves the same thing with latches.
- `OutboundCorrelationHttpTest` :149-162: the stub `HttpServer` has no executor, so it handles one request at a time. The first handler waits its full 5 s, the two calls never overlap, and the test passes.
- `MutualTlsRestClientsHttpsTest` :71-103 starts 12 `keytool` processes for two tests. `DeclaredSourceRoutesTest` :217-247 waits for a server that sleeps 2.5 s.
- `SourceFanOutTest` :117 wants three 200 ms sleeps to finish in 450 ms, and `SourceFanOutStarvationTest` :153-182 gives its probe 200 ms while every core spins. Both can fail on a slow runner.
- `ProbeTransportTest` asserts a constant. Every start-up probe test runs through the same class.

## Acceptance
- [ ] AC1 The cancel grace and the listener waits can be set only through package-private constructors. The production values are the same constants as before, and a test pins each.
- [ ] AC2 A new assertion fails if a request returns before its grace while a call is still unwinding.
- [ ] AC3 In `OutboundCorrelationHttpTest` both requests are inside the handler at the same time, and the test asserts it.
- [ ] AC4 The TLS stores are made once for the class, at run time, with two `keytool` processes at most. No key material is committed.
- [ ] AC5 No test in `Owns` asserts that work finished within a real time under 1 s, unless a wrong implementation could not finish at all.
- [ ] AC6 `ProbeTransportTest` is deleted, and the Outcome names the tests that cover its class. Nothing else is removed.
- [ ] AC7 The Outcome gives the class times before and after. The three modules' classes in `Owns` take at least 20 s less than their local times at 8427d32d.
- [ ] AC8 `./mvnw -B verify` passes, with no change to the freeze lists.

## Checks
- `listeners` test — AC1, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=AuditEventListenerTest`
  report: `data-prism-core/target/surefire-reports/TEST-*.xml`
  min-passing: 25  max-skipped: 0
- `fan-out` test — AC1, AC2, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=SourceFanOut*Test,PerSourceBudgetChargeTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*.xml`
  min-passing: 80  max-skipped: 0
- `rest` test — AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=OutboundCorrelationHttpTest,MutualTlsRestClientsHttpsTest,DeclaredSourceRoutesTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*.xml`
  min-passing: 20  max-skipped: 0
- `times` read — AC1, AC6, AC7
  how: the constants are unchanged in the diff; the Outcome has the times.
- `verify` command — AC8
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `SourceTreeNodeCapTest`: its cap is a safety limit, and 2 seconds do not justify a seam in the walker.
- Any change to a production timeout.
- 341 also edits `SourceFanOut.java`, so this must merge before 341 starts, or wait until it has landed.
