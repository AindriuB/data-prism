# 361 — Prove end to end that a person gets a different pseudonym in each scope

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/McpHttpEndToEndTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/EndToEndTest.java

## Goal
A person must read as a different synthetic identity in each privacy scope. Two end-to-end tests claim to prove it, but they only assert that two whole responses differ. Source labels are scope-local aliases, so the responses differ even if the person's pseudonym is the same everywhere. Compare the pseudonym itself.

## Context
Line numbers are at 8427d32d.
- `McpHttpEndToEndTest.differentCaseIdsIsolateThePseudonym` (:285) and `EndToEndTest.scopeIsolationHoldsAcrossCallers` (:122) both end in `isNotEqualTo` on the text of the response.
- `SourceAliasing.java:21-24` describes the alias. The `investigator` role does not hold `EXPOSE_SOURCE_NAMES`, so its labels are aliases.
- `McpHttpEndToEndTest.java:254-256` already reads `subject` and `customerName` from the parsed answer. Reuse that.
- The identity shows in more than one place: `subject`, `customerName`, `holderName`, and the bracketed suffix of a name.
- `EndToEndTest.distinctSubjectsReadDifferently` has the same weakness for two people in one scope.

## Acceptance
- [ ] AC1 For one subject and two `case_id` claims, over HTTP and in process, `subject` differs between the two answers, and so does `customerName`.
- [ ] AC2 In the same test, a second call in the first scope gives the same `subject` and `customerName` as the first call. A difference therefore comes from the scope and not from a random value.
- [ ] AC3 `distinctSubjectsReadDifferently` compares `subject` and `customerName` too.
- [ ] AC4 Each compared value is first asserted to be present, and `subject` to start with `SUBJ-`.
- [ ] AC5 In a scratch copy, a synthetic generator that ignores the scope fails both scope tests. The Outcome says that the old assertions passed under the same mutation, or that they did not.
- [ ] AC6 No main source file is in the diff, and `./mvnw -B verify` passes.

## Checks
- `http` test — AC1, AC2, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=McpHttpEndToEndTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*.xml`
  min-passing: 9  max-skipped: 0
- `in-process` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=EndToEndTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*.xml`
  min-passing: 10  max-skipped: 0
- `mutation` read — AC5
  how: the Outcome names the mutated line and the tests that failed.
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The fixtures' role sources: 353 changes them later, which is why this lands first.
- If AC1 fails on the unmutated code, stop: that is a privacy defect, not a test change.
