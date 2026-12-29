# 386 — Test the mutants that survive in the privacy code

**Repo:** .
**Release:** 0.9.0
**Depends on:** 341, 343, 380, 383, 403
**Owns:**
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/ScannerDetectorsTest.java *(new)*
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/ScannerWalkTest.java *(new)*
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/RawValueLeakValidatorMutantsTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/SourceRecordWalkerMutantsTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/SourceModelsMutantsTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/ComparableValuesMutantsTest.java *(new)*
- data-prism-pseudonymisation/src/test/java/io/github/aindriub/dataprism/pseudonymisation/PseudonymisationMutantsTest.java *(new)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/FanOutMutantsTest.java *(new)*

## Goal
Mutation testing becomes a gate in 0.9. A gate at today's scores would freeze known holes in the code that decides what is private. Close the ones that matter first.

## Context
Find a place by its name. Open means survived or without coverage. A score is killed plus timed out over all mutants.

**The modules**, from the weekly `mutation` run 52216883445 (2026-12-28, commit 0802b63d, before 341, 369 and 403):

| Module | Mutants | Score |
|---|---|---|
| core | 4,129 | 83.4% |
| orchestration | 1,477 | 84.8% |
| pseudonymisation | 129 | 85.3% |
| validation | 156 | 72.4% |

**The classes of this task**, counted again on `main` at 0583141c, which has 402 and 403. 343 changes none of them. "Before" is the first count, at 254f881c.

| Class | Before | Open now | Where |
|---|---|---|---|
| `SensitiveDataScanner` | 41 | 41 of 115 | the check digits (`ibanChecksumValid` 5, `luhnValid` 7, `ppsnCheckCharacterValid` 14); the walk (`node` 5, `scalar` 8); the constructor 1; `flagsPropertyName` 1 |
| `RawValueLeakValidator` | 1 | 4 of 44 | the name of the detection method can turn empty in both `matches` and in `matchesForm`; the end of the array loop in `walk` |
| `HmacValueTokenSource` | 8 | 8 of 8 | no test of its module calls the class |
| `SourceRecordWalker` | 102 | 70 of 424 | `copyNode` 11, `collectCounted` 10, `refusalIn` 7, `mapValueType` 4, the class lookups 6, others |
| `SourceModels` | 42 | 42 of 237 | `containsRecord` 7, `refuseSerializer` 6, `recordBeyondFirstArray` 5, `refuseDeclaredKey` 4, `leafClass` 4, `walk` 4, others |
| `ComparableValues` | new | 8 of 99 | the array depth limit in `Walk.value` 3; `ownRootFields` 3; `byName` 1; `toString` 1 |
| `SourceFanOut` | 42 | 32 of 216 | `callOne` 8, `acquire` 4, `resolveRunning` 3, others; the interrupts and latches of an aborted or expired call |

- The scanner decides whether a response still holds something shaped like a real identifier. Its check digits are the weakest part, as in the first run.
- Do not write again what others killed since the first count: 32 fewer are open in the walker (all of `collectMap` and most of `collectCounted`, mainly by 367) and ten fewer in the fan-out.
- `SensitiveDataScanner.flagsPropertyName` also decides what `RawValueLeakValidator` keeps out of a path.
- The three guards of f-djdc and f-v5hp in `ComparableValues` were checked again at 0583141c. The limit on array depth is among the open mutants above. The other two are not mutants of the tool, so it cannot show them: without `siblings.containsKey` in `namesSubject`, and with a blank subject no longer read as none, `ComparableValuesTest` still passes. Mutate these by hand.
- `CONTRIBUTING.md`, "Mutation testing", has the command. In a scratch copy, add an empty `.git` folder at the root first: `LinkLeakTest` looks for it, and the tool stops for the whole orchestration module when a test fails without a mutation. For one class, `test-compile org.pitest:pitest-maven:mutationCoverage -DtargetClasses=<class>*` with `-Pmutation` is enough. The class `SourceFanOut` alone takes about 25 minutes, because many of its mutants end by a timeout.

## Acceptance
- [ ] AC1 The Outcome has a fresh run on this task's base, and one after it, with scores for each module.
- [ ] AC2 In `SensitiveDataScanner` and its nested classes, and in `RawValueLeakValidator`, no mutant survives or lacks coverage, apart from those listed as equivalent with a reason each.
- [ ] AC3 The same holds for `HmacValueTokenSource`, by tests in its own module.
- [ ] AC4 In `SourceRecordWalker`, `SourceModels`, `SourceFanOut` and `ComparableValues` every open mutant on a branch that refuses, drops or redacts is killed or listed as equivalent. The others are listed for later. Each of the three guards of f-djdc and f-v5hp has a test that fails without it, shown by a mutation by hand in a scratch copy.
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
