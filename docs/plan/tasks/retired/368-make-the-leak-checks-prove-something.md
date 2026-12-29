# 368 — Make the log-leak checks fail when nothing was captured

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354
**Owns:**
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/AlteredSubjectTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/AlteredSubjectDeclaredTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/SubjectRefusalTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/RestDataSourceAdapterDotSegmentTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/MalformedRefusalCodeTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolInputTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolInputStdioTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/FollowToolRefusalTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/SourceCatalogTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/ResolverInvokerTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/FollowLeakTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/PerSourceValidationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/PreSendRefusalOrchestratorTest.java
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/GenericElementTypeCollisionTest.java

## Goal
Eleven checks say that nothing leaked into the log, but they also pass when the capture is empty, so a broken capture would hide a leak. Three more tests cannot fail for the fault they are named after. Give each a control that proves the check is live.

## Context
Line numbers are at 8427d32d; 351 and 354 move some of them.
- **Empty captures.** `AlteredSubjectTest` :123, `AlteredSubjectDeclaredTest` :714, `SubjectRefusalTest` :222, `RestDataSourceAdapterDotSegmentTest` :116, `MalformedRefusalCodeTest` :147, `ToolInputTest` :99, `ToolInputStdioTest` :435, `FollowToolRefusalTest` :174, `SourceCatalogTest` :330, `ResolverInvokerTest` :464 and `FollowLeakTest` :85.
- Several of the classes under test log nothing at all today, so the control has to be a line that the test itself logs through the captured logger. `PreSendRefusalOrchestratorTest` (`theExceptionMessageReaches…`) shows one form.
- `FollowLeakTest` :167 and :172 never assert that the follow failed.
- `PerSourceValidationTest` :176 and `PreSendRefusalOrchestratorTest` :170 count withheld sources with one refused and one answered, so counting the wrong one also gives 1.
- `GenericElementTypeCollisionTest` runs the two validators at :201, but every case is refused earlier. It killed none of the 156 mutants of its module. `NestedContainerLeakTest` shows how to build the leaking tree by hand.
- No module's test classes are a dependency of another's, so a shared helper would mean a new artifact. Keep the control local to each class.

## Acceptance
- [ ] AC1 Each of the eleven checks fails if its capture holds no line, and asserts that a control line was captured at the level the check covers.
- [ ] AC2 In a scratch copy, detaching the appender or raising the level fails each of the eleven.
- [ ] AC3 `FollowLeakTest` asserts the refusal before it looks at the response.
- [ ] AC4 The two counting tests have one refused and two answered sources, and fail if the answered ones are counted.
- [ ] AC5 `GenericElementTypeCollisionTest` reaches both validators with a value that the engine did not protect, and each validator refuses it on its own. The Outcome gives the module's mutation score before and after.
- [ ] AC6 No test is removed, no main source file is in the diff, and `./mvnw -B verify` passes.

## Checks
- `rest` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=AlteredSubjectTest,AlteredSubjectDeclaredTest,SubjectRefusalTest,RestDataSourceAdapterDotSegmentTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*.xml`
  min-passing: 115  max-skipped: 0
- `mcp` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=MalformedRefusalCodeTest,ToolInputTest,ToolInputStdioTest,FollowToolRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*.xml`
  min-passing: 30  max-skipped: 0
- `orchestration` test — AC1, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=SourceCatalogTest,ResolverInvokerTest,FollowLeakTest,PerSourceValidationTest,PreSendRefusalOrchestratorTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*.xml`
  min-passing: 88  max-skipped: 0
- `validators` test — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-validation -am test -Dtest=GenericElementTypeCollisionTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-validation/target/surefire-reports/TEST-*.xml`
  min-passing: 7  max-skipped: 0
- `controls` read — AC1, AC2, AC5
  how: each check has its control in the diff; the Outcome lists the forced failures and the scores.
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `OutboundCorrelationHttpTest`, which never overlaps its two calls: 369.
- The leak scans in integration-tests: each one read has a control already.

## Outcome

Landed 2026-12-29, verified at `19de17a9` with no fix round: the code review was clean and acceptance approved. The whole verify at that head ran 7,272 tests, 0 failed, 42 skipped. Only test files changed and no test was removed.

**AC1 and AC2, the eleven log checks.** Each now logs a control line through the captured appender and the logger under check, and asserts that it was captured. Checks that set no level now set TRACE and restore it. Each was run in a scratch copy with two mutations, the appender detached and the level raised (TRACE to DEBUG, or INFO to WARN in the two stdio tests), and failed at its control under both.

| Check | Control |
|---|---|
| `AlteredSubjectTest.aRefusalByTheRestAdapterSaysNothingAboutTheSubject` | TRACE on `RestDataSourceAdapter`, INFO on `RestClient` |
| `AlteredSubjectDeclaredTest.noRefusalOfAnyBindingKindShowsTheSubject` | TRACE on the adapter, INFO on `RestClient` |
| `SubjectRefusalTest.aRefusalSaysNothingAboutTheSubjectOrTheApplicationException` | TRACE on the adapter, INFO on `RestClient` |
| `RestDataSourceAdapterDotSegmentTest.refusalLeaksNothing` | TRACE on `RestDataSourceAdapter` |
| `MalformedRefusalCodeTest`, the five refusal-code tests | TRACE on `ToolGate`, per tool |
| `ToolInputTest.messageIsNotLogged` | TRACE on `ToolInput` |
| `ToolInputStdioTest.noClientTextEscapes` | INFO on `ToolGate` |
| `FollowToolRefusalTest.theLinkEscapesNowhere` | INFO on `ToolGate` |
| `SourceCatalogTest.sentinelNeverEscapes` | TRACE on `SourceCatalog` |
| `ResolverInvokerTest.theKeyAppearsInNoOutcomeExceptionLogOrMetric` | TRACE on `ResolverInvoker` |
| `FollowLeakTest`, `assertClean` in all nine tests | TRACE on `DefaultContextOrchestrator` |

**AC3.** `FollowLeakTest` asserts the refusal code, or the `RESOLVER_FAILED` status, before it looks for leaks. It was made to fail by removing the scrub failure, replacing the forged link with a good one, replacing the denied target with `depot-api`, stopping the resolver from throwing, and removing the budget override.

**AC4.** With the orchestrator changed to count answered sources as withheld, `PerSourceValidationTest.aWithheldSourceIsCounted` and `PreSendRefusalOrchestratorTest.aSourceRefusedBeforeSendingIsWithheldWhileTheOtherSourcesAnswer` (renamed) fail.

**AC5.** The new test `GenericElementTypeCollisionTest.eachValidatorRefusesTheUnprotectedEnvelopeValue` fails when `RawValueLeakValidator` or `SensitivePatternValidator` always answers ok. The mutation score of `data-prism-validation` did not change: 122 of 165 before (at `3d5d61b6`) and after. `GenericElementTypeCollisionTest` killed 0 mutants before and 57 after, none that no other test kills.

**Noticed.** The `tryRead` override in the budget test of `FollowLeakTest` is never called: the refusal comes from the default `ScopeBudget.reserve`. Sibling log checks outside the eleven still have no control (f-5ew9).
