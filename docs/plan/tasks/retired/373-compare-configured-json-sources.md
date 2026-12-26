# 373 — Compare configured JSON sources, so that a disagreement between them is reported

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/RecordView.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/ScrubbingEngine.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/EntityCorrelationService.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/spi/RecordViewTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/NamespaceCorrelationService.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonScrubbingEngine.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonFindingsTest.java
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt
- docs/protect-your-own-api.md

## Goal
When two configured JSON sources hold different names for one person, both records come back with the same pseudonym and no finding, so the answer looks cleaner than the data. A Java-first source beside a JSON one gets a false finding instead: `MISSING_IN_SOME_SOURCES`, although both hold the value. Give configured JSON sources the comparison and the instruction-content check that Java-first sources already have.

## Context
Line numbers are at 9677afd4.
- The cause: `NamespaceCorrelationService.correlate` and `DefaultContextOrchestrator.fieldsByNamespace` (:494) look field rules up by the record's class. Every configured source returns `ConfiguredJsonPayload`, a wrapper with a source name and a body and no classified field.
- Reproduced on 2026-12-26 through `DefaultContextOrchestrator`, wired as in `ConfiguredJsonSourceEndToEndTest`, which is the fixture to follow. The same wiring is in every tag from v0.1.0.
- `ScrubbingEngine.chainableView` and `ChainableView` are the shape to follow: the engine knows which source a record came from, the view holds raw values for the length of one call, and its `toString` is redacted. `ConfiguredJsonScrubbingEngine.chainableView` (:244) shows how a wrong or unknown source name is answered.
- `ConfiguredJsonFieldMetadataResolver.resolve` gives the root fields of one source.
- Records are compared before they are scrubbed, and only for sources that were not refused (`scrubAndValidate`, where `SourceRecord` is built with the label as its name). The engine needs the real source name, not the label.
- `ConfiguredJsonSourcesAutoConfiguration` needs no change: the orchestrator already holds the engine.

## Contract
| Name | Rule |
|---|---|
| `RecordView(JsonNode tree, Class<?> type, FieldMetadataResolver resolver, Optional<String> subject)` | the raw tree of one record; the type and resolver its fields are read with; and the value of the record's own subject identifier. `rootFields()` is `resolver.resolve(type)`; refuses null, prints nothing. 378 descends with the same four, so nothing changes here then |
| the view of a configured JSON record | `tree` is the response body as it arrived, never with the reserved key that `scrubWithSubject` adds; `subject` is the value at the source's subject path, also when that path is below the root |
| `ScrubbingEngine.recordView(String sourceName, Object record)` | default method, `Optional<RecordView>`; the default is empty |
| `EntityCorrelationService.SourceRecord` | gains a third component, `Optional<RecordView> view`, never null; the two-argument constructor stays and gives an empty view |
| a value that is compared (amended 2026-12-26) | text, a number or a boolean that is not blank, by the text form a token is made from. This holds for Java-first sources too |
| a reader of `SourceRecord` | uses the view when there is one, and the record's class otherwise, as today |
| a payload of another or an unknown source | a view with no fields, never empty: the class must not answer for a record this engine owns |
| any other record given to `ConfiguredJsonScrubbingEngine` | `Optional.empty()`, as `chainableView` gives |

## Acceptance
- [ ] AC1 Two configured JSON sources with different values in one namespace give `INCONSISTENT` with two agreement groups. Equal values give `CONSISTENT` on a comparison request and nothing on a plain one. `FORMATTING_ONLY`, `ABBREVIATION` and `MISSING_IN_SOME_SOURCES` each have a test over JSON sources.
- [ ] AC2 One Java-first and one JSON source give the same findings, apart from field names, as two Java-first sources holding the same values.
- [ ] AC3 An instruction-shaped text in a root text field of a JSON body gives `SUSPECTED_INSTRUCTION_CONTENT` with the declared field name, for a classified field and for a `nonSensitive` one.
- [ ] AC4 `ConfiguredJsonScrubbingEngine.recordView` answers a payload under a wrong or unknown source name with a view that has no fields, and any other record with an empty result. The view of a source whose subject is nested holds that subject's value, and no finding or field name shows the reserved key. `ContextResponse.fieldsFor` returns the JSON source's own field name for a compared namespace, so `compare_entity_sources` can show the pseudonym in `identity`.
- [ ] AC5 A JSON source that is refused, by its scrub or by validation, adds no finding and no field name.
- [ ] AC6 A Java-first record is compared as before, apart from numbers and booleans (amended 2026-12-26, AC13): no existing test in `data-prism-orchestration`, `data-prism-mcp` or `data-prism-connectors-rest` is in the diff.
- [ ] AC7 No raw value appears in a finding, the response, the audit event, `RecordView.toString` or a log line (every logger at TRACE).
- [ ] AC8 One test takes the `ContextOrchestrator` bean from a context built by `ConfiguredJsonSourcesAutoConfiguration` and gets the finding of AC1.
- [ ] AC9 `spi-signatures.txt` gains only `RecordView`, `ScrubbingEngine.recordView` and the new members of `SourceRecord`. `codes.txt` and `enums.txt` are not in the diff.
- [ ] AC10 `docs/protect-your-own-api.md` says which JSON fields are compared: those at the root of the response. A value under a nested path or in an array is not compared and not checked for instruction content, as for a Java-first model.
- [ ] AC11 In a scratch copy each mutation fails a named test: `recordView` left at its default; the label passed to it instead of the source name; `fieldsByNamespace` left on the class lookup; a wrong source name answered with an empty result.
- [ ] AC12 `./mvnw -B verify` passes.
- [ ] AC13 (added 2026-12-26) For JSON and for Java-first sources, a number and the same value as text give `CONSISTENT`, two different numbers or booleans give `INCONSISTENT`, and a number beside `null` gives `MISSING_IN_SOME_SOURCES`.

## Checks
- `findings` test — AC1, AC2, AC3, AC4, AC5, AC7, AC8
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=ConfiguredJsonFindingsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*ConfiguredJsonFindingsTest.xml`
  min-passing: 13  max-skipped: 0
- `view` test — AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core -am test -Dtest=RecordViewTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*RecordViewTest.xml`
  min-passing: 2  max-skipped: 0
- `diff` read — AC6, AC9, AC10, AC11
  how: the diff holds no existing test, and the frozen list gains only the names given; the Outcome names the test each mutation failed.
- `verify` command — AC12
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Nested values, lists, and a source with two fields in one namespace, where the last one wins today: 378.
- Moving the prohibited-value set to the view. `ConfiguredJsonScrubbingEngine` keeps its own leak check.
- `contract-register.md`: 375 adds the row for `RecordView`. The changelog and migration lines: put them in the Outcome for 281. An answer can now carry findings, and so more bytes, than in 0.8.

## Amendments
- 2026-12-26, owner decision (a) on review finding f-fhzh (outside review of PR 324): numbers and booleans are compared by their text form. Before, only text was read, so a number beside the same value as text gave a false `MISSING_IN_SOME_SOURCES`, and two different numbers gave no finding. It adds AC13 and changes AC6. Rejected: leaving the fix to 378; comparing text only and documenting it.

## Outcome

Landed on 2026-12-26 as merge `708baeb7`, verified at `dea5dd04`. Configured JSON sources are now compared with each other and with Java-first sources at their root fields, and their root text fields are checked for instruction content.

**Verification.** A full `verify` in four parts: 6,638 tests, 0 failed, 42 skipped.

**Mutations**, each in a scratch copy, in `ConfiguredJsonFindingsTest`:

| Mutation | Failed tests |
|---|---|
| `recordView` left at its default | `differentNamesInTwoJsonSourcesAreInconsistent` and 15 others |
| the label passed instead of the source name | `differentNamesInTwoJsonSourcesAreInconsistent` and 13 others |
| `fieldsByNamespace` left on the class lookup | `fieldsForNamesTheJsonSourcesOwnField`, `aSourceRefusedByItsScrubAddsNothing`, `aSourceRefusedByValidationAddsNothing` |
| a wrong source name answered with an empty result | `aWrongOrUnknownSourceNameGivesAViewWithNoFields` |

**After the merge.** f-fhzh was fixed in the record pull request (AC13). Without the fix, `numbersAndBooleansAreComparedByTheirTextForm` and `javaFirstNumbersAndBooleansAreComparedByTheirTextForm` in `ConfiguredJsonFindingsTest` fail; no existing test changed.

**For 281.** Changelog, Changed: numbers and booleans are now compared between sources, by their text form, so Java-first sources can give findings that they did not give in 0.8. Changelog, Fixed: configured JSON sources are now compared with each other and with Java-first sources, and their root text fields are checked for instruction content; a Java-first source beside a JSON one no longer reports a false `MISSING_IN_SOME_SOURCES`. Migration: an answer with configured JSON sources can now carry findings and so more bytes than in 0.8 (the `dataprism.limits` maximum response size applies); a custom `EntityCorrelationService` should read `SourceRecord.view()` when present, and a custom `ScrubbingEngine` that wraps `ConfiguredJsonScrubbingEngine` must delegate `recordView`.

**Limits.**

- A value under a nested path or in an array is not compared or checked, and its source is reported as not holding it. 378 takes this. If 378 slips from 0.9.0, the changelog should say so too.
- f-xpym (NOTE): the AC7 leak assertion does not list the subject id, which `RecordView.subject` now carries.
