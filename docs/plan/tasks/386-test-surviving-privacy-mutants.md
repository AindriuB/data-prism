# 386 — Test the mutants that survive in the privacy code

**Repo:** .
**Release:** 0.9.0
**Depends on:** 380, 383, 403 (it counts the open mutants of `RawValueLeakValidator`)
**Owns:**
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/ScannerDetectorsTest.java *(new)*
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/ScannerWalkTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/SourceRecordWalkerMutantsTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/SourceModelsMutantsTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/ComparableValuesMutantsTest.java *(new)*
- data-prism-pseudonymisation/src/test/java/io/github/aindriub/dataprism/pseudonymisation/PseudonymisationMutantsTest.java *(new)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/FanOutMutantsTest.java *(new)*

## Goal
Mutation testing becomes a gate in 0.9. A gate at today's scores would freeze known holes in the code that decides what is private. Close the ones that matter first.

## Context
Line numbers are at 1ca392c2.
The weekly `mutation` run 50721151798 (2026-12-21, commit 254f881c), killed plus timed out over all mutants:

| Module | Mutants | Score | Most open mutants |
|---|---|---|---|
| core | 3,881 | 82.9% | `AuditChainVerifierCli` 105, `SourceRecordWalker` 94, `AuditChainVerifier` 45, `SourceModels` 42, `ChainableFields` 25 |
| orchestration | 1,295 | 83.4% | `SourceFanOut` 40, `DefaultContextOrchestrator` 30, `CatalogQueries` 28, `ResponseSize` 26 |
| pseudonymisation | 129 | 85.3% | `HmacValueTokenSource` 8 |
| validation | 156 | 72.4% | `SensitiveDataScanner$Detector` 26, `SensitiveDataScanner$Walk` 13 |

- The scanner decides whether a response still holds something shaped like a real identifier. Its check digits are the weakest part, as in the first run.
- That run is older than 373 and 378. `ComparableValues`, which decides whose value a field is, did not exist then and is in no row. Two findings of 378 are open on it: f-djdc and f-v5hp, three guards of its walk that no test holds: the limit on array depth, the check in `namesSubject` that the sibling is declared, and a blank subject read as none. AC4 covers the class (decided, orchestrator, 2026-12-28; the owner may still change it).
- 367, 368 and 378 to 380 add tests of their own, so measure again before you write one.
- `CONTRIBUTING.md`, "Mutation testing", has the command.

## Acceptance
- [ ] AC1 The Outcome has a fresh run on this task's base, and one after it, with scores for each module.
- [ ] AC2 In `SensitiveDataScanner` and its nested classes, and in `RawValueLeakValidator`, no mutant survives or lacks coverage, apart from those listed as equivalent with a reason each.
- [ ] AC3 The same holds for `HmacValueTokenSource`.
- [ ] AC4 In `SourceRecordWalker`, `SourceModels`, `SourceFanOut` and `ComparableValues` every open mutant on a branch that refuses, drops or redacts is killed or listed as equivalent. The others are listed for later. Each of the three guards of f-djdc and f-v5hp has a test that fails without it.
- [ ] AC5 No main source file is in the diff. A mutant that shows a real fault is reported as a finding and not fixed here.
- [ ] AC6 `./mvnw -B verify` passes, and the new classes together add under 20 seconds to it.

## Checks
- `mutation` command — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=10G -p MemorySwapMax=0 ./mvnw -B -Pmutation verify -pl data-prism-core,data-prism-pseudonymisation,data-prism-validation,data-prism-orchestration -am`
- `read` read — AC5
  how: the diff has test files only.
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The threshold and the workflow: 387.
- The audit verifier's command line, whose mutants are mostly output text.
