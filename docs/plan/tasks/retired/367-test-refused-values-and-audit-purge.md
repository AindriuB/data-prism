# 367 — Test the refused values, the read budget and the audit purge that no test covers

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354
**Owns:**
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/SourceRecordProhibitedValuesTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/audit/retention/AuditRetentionHashedAnchorsTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/audit/verify/AuditChainVerifierCliTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/audit/verify/AuditChainVerifierCliAcceptCrashLineTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/RefusedSourceValueTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceFanOutAbortChargeTest.java

## Goal
The mutation report found privacy, budget and audit code that can be broken without a test failing. The code looks right today. Add the tests, so that it stays right.

## Context
Line numbers are at 8427d32d. The mutants are from the report of 2026-12-21; its orchestration lines are older than HEAD, and the lines here are HEAD.
- **Refused values.** When one source is refused, its raw values stay prohibited so that a second source cannot release them (`DefaultContextOrchestrator.java:547`, `:586`). In a refused position only text and bytes are tested. Uncovered or surviving: `SourceRecordWalker.java` :437, :787, :797-813, :837-853 and :879-894 (JSON nodes, optionals, enums, arrays, maps, and numbers, dates, decimals and UUIDs).
- **Read budget.** When a request is aborted or interrupted, reads that never started are handed back. Survivors: `SourceFanOut.java` :476, :514, :515, :893, :895, :899. A wrong count gives back a read that happened, which loosens the scope's budget. `tickObserver` is the hook to abort from.
- **Audit purge.** `AuditRetention.firstBadOffset` (:622) keeps everything from the first unverified line. Every test has one such line, or two on one day, so "the earliest wins" is not tested (`AuditChainVerifier.java` :280, :1300, :1468).
- **Verifier exits.** Exit 0 means "intact" or "accepted" to a script. Five error exits of `AuditChainVerifierCli.java` have no test: :172, :284, :292, :303 and :319.

## Acceptance
- [ ] AC1 For a long, a `BigDecimal`, a `LocalDate`, a `UUID`, an enum, an `OptionalLong`, an `Object[]`, a map's keys and values, and a JSON node, each under a refused position, the value's text is in the prohibited set. So is the value stored under a refused map key.
- [ ] AC2 Through the orchestrator: source A is refused, and source B carries A's account number, a number and not a text, in a field declared `@NonSensitive`. B is withheld, and the number is nowhere in the response or the log.
- [ ] AC3 With two sources and one call slot, one call inside its adapter and one queued, an aborted request reports one read not started, charges one read, interrupts the running call and never calls the queued one. The same holds when the caller's thread is interrupted.
- [ ] AC4 With unverified lines of two instances on two different days, a purge deletes neither day. The same with one writer.
- [ ] AC5 Each of the five error exits returns its documented non-zero code, and leaves the store byte for byte as it was.
- [ ] AC6 In a scratch copy, each mutant line named in Context, changed as the report describes, fails a test of this task. The Outcome lists line, change and test. A line that cannot be reached gets one sentence on why.
- [ ] AC7 No main source file is in the diff, and `./mvnw -B verify` passes. If a new test fails on the unchanged code, stop and report it: that is a defect.

## Checks
- `values` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=SourceRecordProhibitedValuesTest`
  report: `data-prism-core/target/surefire-reports/TEST-*.xml`
  min-passing: 18  max-skipped: 0
- `orchestrator` test — AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=RefusedSourceValueTest,SourceFanOutAbortChargeTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*.xml`
  min-passing: 3  max-skipped: 0
- `audit` test — AC4, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=AuditRetentionHashedAnchorsTest,AuditChainVerifierCliTest,AuditChainVerifierCliAcceptCrashLineTest`
  report: `data-prism-core/target/surefire-reports/TEST-*.xml`
  min-passing: 132  max-skipped: 0
- `mutants` read — AC6
  how: the table in the Outcome covers every line named in Context.
- `verify` command — AC7
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Other survivors: response size with links (`ResponseSize.java:124`, `:135`, `:239`), page-link expiry (`CatalogQueries.java:335`), the served-schema gate (`CatalogQueries.java:551-598`) and `toNamespace` in the validated tree (`DefaultContextOrchestrator.java:465`). 338 to 340 change that code first.
- The verifier's removed `println` survivors: harmless.

## Outcome

Landed 2026-12-29, verified at `d12243f5`. Two fix rounds, both for tests, then a clean review; acceptance is approved. The whole verify ran 7,070 tests with 0 failed and 42 skipped at `b7e5f95d`. After it only three test classes changed, and the narrow run passed at the head. 367 and 369 were not run together, nor with 337 and 356, before their merge; CI does that on the record pull request.

The change is in tests only, and no main source file changed. Every new test passed on the unchanged main code. There are no changelog or migration lines.

Mutants (AC6). Lines are given as brief line / head line. SVT is `SourceRecordProhibitedValuesTest`, ART is `AuditRetentionHashedAnchorsTest`. Rows marked (*) take the result from review probes on `9264b67f` and were not rerun.

`SourceRecordWalker` (SVT):

| Line | Change | Failing test |
|---|---|---|
| 437/453 | depth+1 to depth-1 | `theValueUnderARefusedKeyKeepsItsDepth` |
| 437/453 | drop the `collectAll` call | `theValueUnderARefusedKeyIsCollected` |
| 787/880 | invert the copy's null check | `aRefusedJsonNodeIsCollected` |
| 797-808/890-901 | invert `isPresent`, drop `addText` | `refusedOptionalsAreCollected` |
| 813/908 | drop the enum name | `refusedLeavesAreCollected` |
| 837/933 | invert the length test; invert the stopped test (*) | `refusedElementsAreCollected` |
| 838/934 | drop the call | `refusedElementsAreCollected` |
| 838/934 | depth+1 to depth-1 | `refusedArraysStopAtTheDepthLimit` |
| 841/937 | depth+1 to depth-1 | `refusedListsStopAtTheDepthLimit` |
| 841/937 | drop the call | `refusedElementsAreCollected` |
| 842/938 | invert the platform check (*) | `refusedMapKeysAndValuesAreCollected`, `aRefusedMapStopsAtTheNodeCap` |
| 843/939 | drop the call | `refusedMapKeysAndValuesAreCollected` |
| 843/939 | depth+1 to depth-1 | `refusedMapsStopAtTheDepthLimit` |
| 848/950 | invert the `byte[]` test (*) | `refusedElementsAreCollected`, `refusedLeavesAreCollected` |
| 852-853/957-958 | invert the `POJONode` check, drop the leaf add | `refusedLeavesAreCollected` |
| 879/984 | invert the map loop (the stopped one is (*)) | `refusedMapKeysAndValuesAreCollected` |
| 880-882/985-987 | drop `beforeRead`, drop the count | `aRefusedMapStopsAtTheNodeCap` |
| 885-887/994-996 | invert `key==null` (*), invert the text null check, drop the key add | `refusedMapKeysAndValuesAreCollected` |
| 894/1003 | drop the map value | `refusedMapKeysAndValuesAreCollected` |

`SourceFanOut` (`SourceFanOutAbortChargeTest`):

| Line | Change | Failing test |
|---|---|---|
| 475/476 | drop `launched.set` | `anAbortedRequestChargesOnlyTheCallThatStarted` |
| 885/893 | invert the CAS, invert `==CANCELLED` | the same |
| 887/895 | invert `==SKIPPED`, invert the gate CAS | the same |
| 891/899 | drop the interrupt | the same |
| 513-514/514-515 | invert the CAS, drop the interrupt | `anInterruptedCallerChargesOnlyTheCallThatStarted` |

`AuditChainVerifier` (ART):

| Line | Change | Failing test |
|---|---|---|
| 280 | `unhashed<0` to `<=0` | `aSkippedRecordAtOffsetZeroOutranksALaterEditedOne` |
| 280 | invert `writerUnhashed<unhashed` | `aSkippedRecordBeforeAnotherWritersEditedOneKeepsBothDays` |
| 280 | `writerUnhashed>=0` to `>0` (found by review) | `anEditedRecordAtOffsetZeroIsTheLowestUnhashedOne` |
| 1300 | `lowest[0]<0` to `<=0` | `aSkippedRecordAtOffsetZeroOutranksALaterSkippedOne` |
| 1300 | invert `offset<lowest[0]` | `skippedRecordsOfTwoWritersOnTwoDaysKeepBothDays` |
| 1468 | `unhashedComplete<0` to `<=0` | `anEditedRecordAtOffsetZeroIsTheLowestUnhashedOne` |
| 1468 | invert `offset<unhashedComplete` | `twoUnverifiedRecordsOfOneWriterOnTwoDaysKeepBothDays` |

`AuditChainVerifierCli`, each return changed to 0:

| Line | Failing test |
|---|---|
| 172 | `twoKeyFilesWithOneKeyIdExitUnreadableAndChangeNeitherFile` |
| 284 | `acceptWithAMissingArgument...` |
| 292 | `acceptWithAnUnreadableOrRepeatedKeyFile...` |
| 303 | `acceptOverADirectoryThatCannotBeRead...` |
| 319 | `acceptThatCannotAppendToTheStore...` |

Lines that no test can reach, because the mutant behaves as the original does:

- 837/933 `i<length` to `i<=length`: the extra `Array.get` throws after every element is collected, and the method's catch swallows it with nothing left to do.
- 280 `writerUnhashed<unhashed` to `<=`, 1300 `offset<lowest[0]` to `<=` and 1468 `offset<unhashedComplete` to `<=`: on equality each assigns the value the variable already has.

In the refused-source catch of `DefaultContextOrchestrator.scrubAndValidate`, two further mutants that put a refused record into a throwable's message each fail `RefusedSourceValueTest.aRefusedSourcesNumberCannotLeaveThroughAnotherSource`.

Limits:

- The mutants at 1468 and at 280 `>=0` cannot change what a purge deletes, because a break already refuses at an offset no later. Their tests assert `firstUnhashedCompleteOffset` of `verifySegmentsHashed`.
- The test for the verifier exit at 319 uses POSIX permissions and is skipped as root or without POSIX.
- AC2 needs a third answering source: with only two sources, both refused, the whole request is refused.
