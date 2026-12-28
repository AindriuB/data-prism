# 351 — Give the mcp, orchestration and connector tests a source grant

**Repo:** .
**Release:** 0.9.0
**Depends on:** 350, 362, 376, 378
**Owns:**
- data-prism-mcp/src/test/java/**
- data-prism-connectors-rest/src/test/java/**
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/AuditedEntityTypeOrchestratorTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestratorTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/DenialAuditFailureTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/DenyDecisionCodeTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/ExternalCorrelationPropagationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/PerSourceBudgetChargeTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/PerSourceValidationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/PreSendRefusalOrchestratorTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/RequestedIdCorrelationTest.java *(added 2026-12-27: 378 wrote it with an old constructor)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/ResponseLimitsTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceAliasingTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceRecordRefusalTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/UndeclaredKeyRefusalPathTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/CatalogQueriesTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/LabelsAndTargetingTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/SourceCatalogTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/FollowTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/LinkBuilderTest.java

## Goal
354 denies a source that no pattern grants and removes the constructors without a grant. Move every fixture of these three modules to the constructors of 350 first, so that the enforcement diff holds enforcement alone and a missed fixture is a compile error there.

## Context
- 350 added `SourceGrant`, the three-argument `SecurityPolicy`, and the grant component of `AuthorizationDecision` and `InvestigationContext`.
- At 8427d32d the old constructors are used in 21 test classes of `data-prism-mcp`, 17 of `data-prism-orchestration` and 7 of `data-prism-connectors-rest`. `declared/Harness.java` and the `Env` and `Rig` helpers feed many more.
- The tests that restrict sources do so with a `SourceVisibility` stub. They keep it: 354 leaves the predicate in place beside the grant.

## Acceptance
- [ ] AC1 In a scratch copy without the old constructors of `SecurityPolicy`, `AuthorizationDecision` and `InvestigationContext`, the test sources of the three modules compile.
- [ ] AC2 A fixture that restricts nothing today grants `*` to every role that has a tool capability. A role with only `EXPOSE_SOURCE_NAMES` gets no pattern, because 354 refuses one.
- [ ] AC3 No assertion, test name or number of tests changes, and no main class is in the diff.
- [ ] AC4 `./mvnw -B verify` passes.

## Checks
- `compile` read — AC1
  how: the Outcome gives the scratch-copy command, `./mvnw -B -pl data-prism-mcp,data-prism-orchestration,data-prism-connectors-rest -am test-compile` with the constructors deleted, and its result. A failure in a module this task does not own is named and left.
- `diff` read — AC2, AC3
  how: every changed line builds a policy, a decision or a context, or imports `SourceGrant`.
- `verify` command — AC4
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- New tests of the grant: 354. The fixtures of the Spring, server, integration-test, load-test and example code: 352 and 353.
- Tidying a test on the way.

## Outcome
Landed 2026-12-28, verified at `d59ac171`. The whole verify ran 6,858 tests with 0 failed and 42 skipped. One clean code review, no fix round, and acceptance approved.

Every `SecurityPolicy` and `InvestigationContext` fixture in the test sources of `data-prism-mcp`, `data-prism-orchestration` and `data-prism-connectors-rest` (49 files) now uses the constructors with a source grant. Nothing refuses a role without a pattern yet; 354 turns that on.

AC1 was run in a scratch copy with the three old constructors deleted: `test-compile` with `-pl data-prism-mcp,data-prism-orchestration,data-prism-connectors-rest,data-prism-processor -am` succeeded for the three modules. Four test files of the old constructors themselves, in modules this task does not own, were set aside for that compile and are left for 354: `InvestigationContextTest` (core), `AuthorizationDecisionTest`, `AuthorizationServiceTest` and `ScopeResolverTest` (security).

Trap: `-Dtest=<package>/**/*Test` skips the classes directly in the package.

Follow-up: f-bpp1 (P3), a redundant import of `SourceGrant` in `ResponseLimitsTest`.
