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

## Outcome

Landed 2026-12-29, verified at `9ed23562`. One fix round, for tests, then a clean review; acceptance is approved. The whole verify ran 7,051 tests with 0 failed and 42 skipped at `79272284`. After it only one test class changed, and the narrow run passed at the head. 367 and 369 were not run together, nor with 337 and 356, before their merge; CI does that on the record pull request.

The cancel grace and the listener close waits can now be set through package-private constructors. The production values are unchanged and pinned by tests. `ProbeTransportTest` is deleted. There are no changelog or migration lines.

Times (AC7). Each figure is the summed class time of the classes in Owns, in seconds, from one run per measurement on a shared host with varying load, so the runs were paired. "Before" is a copy of `main` at `f8ca4a96`, not `8427d32d`.

| Pair | Before | After | Saved | Note |
|---|---|---|---|---|
| 1 | 37.2 | 13.1 | 24.1 | |
| 2 | 37.5 | 20.4 | 17.1 | the after run was under up to twice the load; this pair is short of the 20 s |
| 3 | 42.4 | 19.6 | 22.8 | like load |

At the head the classes take 16.3 s, against 37 to 42 s before.

Coverage of `ProbeTransport` (AC6): the probe rows of `DeclaredStartupRefusalTest`, `StaticHeadersTest.probeRefuses`, `OutboundHeaderGuardTest` and `RuntimeRefusalTypeTest` (both construct it), and each successful declared start-up in `DeclaredSourceRoutesTest`.

The review round replaced a real-time bound of 1,200 ms in `SourceFanOutStarvationTest` with an assertion on the held call slots and a 60 s hang guard, and the deaf adapter now moves a test clock from inside `fetch`.

Mutations, each in a scratch copy, and the test each failed:

| Mutation | Failing test |
|---|---|
| `awaitUnwind` returns at once, or the injected grace is ignored | `SourceFanOutDeadlineTest.theRequestWaitsForAnUnwindingCall` |
| `CANCEL_GRACE` 400 ms | `SourceFanOutTest.productionCancelGraceIsUnchanged` |
| report lock wait 200 ms to 100 ms | `AuditEventListenerTest.the_production_close_waits_are_unchanged` |
| no executor on the stub server | `OutboundCorrelationHttpTest.concurrentFetchesKeepTheirOwnId` |
| bulkhead of 1 | `SourceFanOutTest.sourcesRunInParallel` |
| synchronous delivery | `AuditEventListenerTest.a_single_blocked_record_returns_while_the_listener_is_still_blocked` |

Limits:

- No test asserts the 204 status itself that the deleted `ProbeTransportTest` named.
- No test proves that each injected close wait is honoured, only that the public constructor uses the production values.
- The AC2 test passes a wrong implementation only if that one needs more than 700 ms to return; a correct one cannot fail it.
- `returnsOnTimeWithADeafAdapter` keeps the production grace of about 0.5 s on purpose. It no longer catches a request that is only late (f-nf0e); `SourceFanOutDeadlineTest.anAdapterThatIgnoresInterruptDoesNotHangTheRequest` does.
