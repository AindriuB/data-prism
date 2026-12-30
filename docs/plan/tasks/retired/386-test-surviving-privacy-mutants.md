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

## Outcome

Landed 2026-12-30. Verified at `13857f2c`. The diff is eight new test classes and no main source file (AC5). The whole `./mvnw -B verify` ran at `3016af85`; the two later commits change two test classes and were carried to the head by narrow runs. At `3016af85` the new classes held 65 tests and took about 3 s together (AC6).

### Scores (killed plus timed out, over all mutants)

Measured at `3016af85` on base `ffbc0acf`, one module at a time, with `-Dthreads=2`. The mutation tool was not run again after the review fixes.

| Module | Before | After |
|---|---|---|
| pseudonymisation | 110 of 129, 85.3% | 118 of 129, 91.5% |
| validation | 133 of 179, 74.3% | 171 of 179, 95.5% |
| core (core, audit and oversight packages) | 3663 of 4302, 85.1% | 3751 of 4302, 87.2% |
| orchestration | 2079 of 2321, 89.6% | 2073 of 2321, 89.3% |

The orchestration score fell although the tests kill 14 more mutants. 20 mutants that counted as killed before survive in the second run: 19 were `TIMED_OUT` in the first (timeouts went from 113 to 81, and the first run ran beside other work), and `SourceTruncation.page` line 241 was `KILLED` before and `SURVIVED` after, so its kill is not stable. A timeout counts as killed, and how many mutants time out depends on the load of the machine.

### Open mutants in each class

| Class | Before | After |
|---|---|---|
| `SensitiveDataScanner` | 41 | 6 |
| `RawValueLeakValidator` | 4 | 1 |
| `HmacValueTokenSource` | 8 | 0 |
| `SourceRecordWalker` | 73 | 23 |
| `SourceModels` | 42 | 14 |
| `ComparableValues` | 8 | 1 |
| `SourceFanOut` | 29 | 17 |

### Mutations by hand

In a scratch copy, `ComparableValues` without `siblings.containsKey` in `namesSubject` fails `aSubjectFieldThatTheModelDoesNotDeclareMakesNothingTheRecordsOwn`; with a blank subject kept it fails `aBlankSubjectIsNoneAndSoMatchesNoBlankSibling`; without the array depth limit it fails `arraysAreReadAsDeepAsTheEngineGoesAndNoFurther`. These are the three guards of f-djdc and f-v5hp (AC4). `SourceRecordWalker` `LEAF_CLASS` returning false, which the tool reports as survived because a `ClassValue` keeps the first answer in its JVM, fails `SourceTreeJacksonParityTest`, `SourceTreeByteCapTest`, `SourceRecordWalkerParityTest` and others.

### Listed as equivalent

Names and line numbers are those of `ffbc0acf`.

- Validation: `luhnValid` 311 (a doubled digit is never 9) and 315 (the negated sum has the same remainder 0 test); `Walk.node` 144 and `RawValueLeakValidator.walk` 77 (reading past the end gives null, which is ignored); `Walk.scalar` 159 (never entered with the cap reached), 165 and 177 (the returned flag only shapes a path under a node that is then not read).
- `SourceRecordWalker`: `collectCounted` 914 and 933 and `collectRecord` 1014 (one index past the end throws into an empty catch after all work); `collectCounted` 947 and 951 and `leafNode` 514 and 520 (charging 0 units); `copyNode` 570, 576, 611 and 675 (the helper already returns null); `copyNode` 588 and 621 (Jackson iterator, and the count refuses right after `next`); `fits` 750 (no caller reaches it once stopped); `guarded` 817 (the message index is never 0); the `leafNode` lambda 509 and `LEAF_CLASS` true (`SourceTree.leaf` refuses what `leafClass` refuses); `record` 349 (the strict walk skips no component); `unbound` 1047, 1050 and 1053 (no type variable reaches the walk, and a wildcard always has an upper bound).
- `SourceModels`: `containsRecord` 462 to 469, `recordBeyondFirstArray` 510 to 517 and `walk` 432 and 433 (type variable branches: a generic record is refused before its components); two bounds in `refuseJacksonAnnotations` 231 (the other half of the condition holds it).
- `SourceFanOut`: `acquire` 778 and `runOnSlot` 716 and 717 (interrupt flag of a call thread that is ending); `awaitUnwind` 961 (an await of 0 returns at once); `callOne` 680 and `trackedSources` 187 (test hooks); `resolveRunning` 819 (the gate alone stops the call).

The review fixes took four entries off this list. `SourceModels.walk` 390 is not equivalent and `aRecordThatTheReaderCannotKeyIsRefusedAtStartup` kills it. `walk` 405 is not equivalent, because `leafClass` is skipped for a `Collection`, `Map`, `Optional` or `Enum`, and `aJdkCollectionThatTheReaderCannotBuildIsRefusedAtStartup` kills it. Both kills were checked by hand. `ComparableValues.Value.toString` returning empty text is not equivalent (f-fjpn). The two `SourceFanOut.invoke` 746 mutants are on the list for later (f-v7tb): if `fetch` throws `SourceCallRefusedException` and the clock then fails, the code reports `FAILED` with a breaker verdict and the mutant reports `REFUSED` without one (by reading, not run).

The same round made `aCallCancelledBeforeItReachedTheSourceSaysHowLongItWasHeld` wait for the call to end. With both gate checks disabled it failed 20 of 20 repeats, and without the mutation it passed 20 of 20 (f-05xk).

### For later

These are not on a branch that refuses, drops or redacts. `SourceFanOut.awaitUnwind` 967 and `run` 573 restore the caller's interrupt flag, and no test covers it. Without `ended.countDown` at `callOne` 678 a request waits the whole cancel grace. The two `invoke` 746 mutants are f-v7tb. Outside the four classes of AC4, open mutants remain in the other classes of core and orchestration, and one in `SensitivePatternValidator.recognise`.

### Seen and not fixed

No raw value is involved in either.

1. Startup accepts a record with a `Map` keyed by `StringBuilder`, `File` or `InetSocketAddress`, and every request with a non-empty map is then refused with `SOURCE_MODEL_NOT_A_RECORD`. It fails closed, but the comment in `SourceModels.refuseDeclaredKey` says such a key is checked at startup.
2. A comment in `SourceFanOut.invoke` says that a result is lost when the clock fails after the fetch, but a record that was read is still used.
