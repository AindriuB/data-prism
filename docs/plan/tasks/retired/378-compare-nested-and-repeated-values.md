# 378 — Compare nested values, lists, and several values of one kind

**Repo:** .
**Release:** 0.9.0
**Depends on:** 338, 373, 374
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/ComparableValues.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/SourceValues.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/ConsistencyFinding.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/ComparableValuesTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/model/ConsistencyFindingTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/NamespaceCorrelationService.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/NamespaceCorrelationServiceTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonFindingsTest.java
- data-prism-architecture/src/test/resources/freeze/enums.txt
- data-prism-integration-tests/src/test/resources/characterisation/get-entity-context.text.json
- data-prism-integration-tests/src/test/resources/characterisation/get-entity-context.structured.json
- data-prism-integration-tests/src/test/resources/characterisation/compare-entity-sources.text.json
- data-prism-integration-tests/src/test/resources/characterisation/compare-entity-sources.structured.json
- docs/tools.md
- docs/protect-your-own-api.md
- docs/agents/stdio.md
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/EntityCorrelationService.java *(added 2026-12-27 for OD-378-4)*
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt *(added 2026-12-27 for OD-378-4)*
- docs/plan/design/contract-register.md *(added 2026-12-27 for OD-378-4; the new component only)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/RequestedIdCorrelationTest.java *(added 2026-12-27 for OD-378-4; new)*

## Goal
The comparison reads only text at the root of a record, and keeps one value per namespace and source. So two sources that disagree on a nested name give no finding, and two sources that agree can be reported as `INCONSISTENT` because one of them also holds a second name. Compare every value that belongs to the record's own subject, wherever it sits, and compare what each source holds as a set.

## Context
Line numbers are at 9677afd4.
- `NamespaceCorrelationService.correlate` reads `tree.get(fieldName)` for the root fields, and `put(alias, value)` keeps the last value of a namespace. The false `INCONSISTENT` was reproduced on 2026-12-26 with two Java-first sources: both held one same name, and one held a second.
- The instruction-content check runs in the same loop, so it misses nested text too.
- 373 gives a configured JSON record a `RecordView`: its raw tree, the type and resolver its fields are read with, and its subject. For any other record use `SourceTree.of(record)`, the record's class and the service's resolver, in `correlate` and in `fieldsByNamespace`.
- `JsonTreeScrubbingEngine` is the walk to follow: `scrubObject`, and `scrubArray` (:345), which reads text at any array depth but no object inside an inner array. Reuse `nestedType` from `SourceValues`; do not add a fourth copy.
- Numbers and booleans are skipped today (373 f-fhzh): the number 12345678 beside the text `12345678` gives a false `MISSING_IN_SOME_SOURCES`, and two different numbers give no finding. A fix in the pull request of 373 (`21e31d66`, reverted) compared `asString`, the form a token is made from. Its review found, and probes confirmed: a Java-first `BigDecimal` of 1200 reads as `1.2E+3` and a JSON 10000000.5 as `1.00000005E7`, so each differed from the same number written plainly; with one value kept per namespace, a number replaced a text and hid that two texts differ; and the balance of the shipped example, held by one source of three, gave a new finding.
- `scrubObject` (:235) also says whose value a field is, through `subjectValue`, which throws when a named sibling is missing. The walk must not throw.
- `ContextResponse.fieldsFor` feeds `identity` in `CompareEntitySourcesTool` and `ResponseSize`. Both look a name up at the root of a record.

## Contract
A value is compared when it is text, a number or a boolean, not blank, in a namespace other than `NONE`, not an identifier, at a position the scrubber's type rules would reach, and belongs to the record's own subject. Position is decided by the declared types alone, whatever the policy does with the field.

A number is compared by its value, as plain digits with no exponent and no trailing zeros after the decimal point: 1200, 1200.00 and 1.2E+3 are one value. A text is compared as it is written, so the text `1200` equals that number and the text `1200.00` does not. A number whose plain form would be longer than 64 characters keeps its short form, so that a large exponent cannot fill memory. A boolean is `true` or `false`. A token is made from another text form of a number, and that does not change here: two sources can agree on a number and still show different tokens.

A JSON number with a decimal point or an exponent is compared by the double it is read as (OD-378-2): digits beyond a double's precision are lost, and a number outside its range is read as infinity or as 0. A JSON integer and a Java-first `BigDecimal` are exact.

Whose value it is:
- An object's subject is the value of its `internalIdentifier()` field, never of a mere `identifier()`, else the enclosing object's subject. The root's is `RecordView.subject`, or its own `internalIdentifier()` value.
- A field with a `subjectField` belongs to the value of that sibling. A missing or unknown sibling leaves the field out.
- A record with no subject compares only what sits in objects without an identifier of their own.
- So another person is left out only where the model says so, by `subject=` or by an own `@InternalIdentifier`. A `@SubjectIdentifier` alone does not change the subject, as in the scrubber.
- (Added 2026-12-27, OD-378-4) A position belongs to the record's own subject when its subject is the root's subject **or the id this source was asked for**. That holds for a field's `subjectField` sibling, for a nested object's `internalIdentifier()`, and for a record with no subject of its own. Any other subject stays out, a guarantor's included.
- (Added 2026-12-27, OD-378-4) The id asked for is the key of that source's own request: the key after identity expansion, and the key the target is read by when a link is followed. It is not the caller's `subjectId` where the two differ.
- (Added 2026-12-27, OD-378-4) A root field without `subject=` is decided as before. A caller that does not say what was asked for gets the rule as it was.

(Added 2026-12-27, OD-378-4) `EntityCorrelationService.SourceRecord` carries the requested id as a new optional component. Its two present constructors stay and leave it empty. It is a raw id: it never reaches a finding, a log line or an exception.

For each namespace, each source holds a set of such values. The loose form is the one `ComparisonForm` gives. With two or more sources that hold a value, the first row that fits applies:

| The sets | Kind |
|---|---|
| are equal | `CONSISTENT` |
| are equal in loose form | `FORMATTING_ONLY` |
| have exactly one loose form each, in a name-like namespace, and every form is the longest one or shortens it | `ABBREVIATION` |
| have at least one loose form that is in every one of them | `PARTIAL_OVERLAP` (new, OD-378-1) |
| anything else | `INCONSISTENT` |

`agreementGroups` puts sources with equal raw sets together. `distinctValues` counts the distinct raw values of all of them. `MISSING_IN_SOME_SOURCES` is as today. With one text value per source, every answer is the one given today.

The instruction-content check reads every text at such a position, whoever it belongs to. It gives one finding per source and field path: the declared names joined by `.`, with one `[]` per array level (`address.note`, `orders[].note`).

## OD-378-1 (decided (a), owner, 2026-12-26)
How to report sources that share a value while one holds more:
- **(a), chosen:** a new kind, `PARTIAL_OVERLAP`, that counts as a disagreement. It says what is known, and 0.9.0 is the last release that can add a kind before the freeze.
- (b), rejected: `INCONSISTENT`, as before. No new kind, but it says that agreeing sources disagree.
- (c), rejected: `MISSING_IN_SOME_SOURCES`. No new kind, but its documented meaning becomes wider.

## OD-378-2 (decided (a), owner, 2026-12-26)
A JSON number with a decimal point or an exponent has already been read as a double before this task compares it (f-jkda). Observed over HTTP: 1234567890123456.78 beside 1234567890123456.80, 1E1000000000 beside 1E999999999, and 1E-1000000000 beside 0 each give `CONSISTENT`; a Java-first `BigDecimal` 12345678901234567.89 beside the same JSON number gives `INCONSISTENT`.
- **(a), chosen:** accept the limit here and state it in full in both docs pages. Reading such numbers exactly is a task of its own, 379, to land before 0.9.0.
- (b), rejected: widen this task to read them exactly.
- (c), rejected: accept the limit for good.

## OD-378-3 (decided (a), owner, 2026-12-26)
`identity` in `compare_entity_sources` can still show a root field that no comparison is about (f-611k, f-7p94), or another person's node under the record's own field name, because it looks a name up in the first source that answered (f-e58j). All values shown are scrubbed. The code is in `CompareEntitySourcesTool` and `ResponseSize`, outside this task.
- **(a), chosen:** accept the gap of f-611k here, as AC7 states it. One task, 380, fixes all three findings before 0.9.0, by looking `identity` up per source.
- (b), rejected: fix it inside this task.
- (c), rejected: accept both for good.

## OD-378-4 (decided (a), owner, 2026-12-27)
A field with `subject=` counts as the record's own only when its sibling equals the root's `@InternalIdentifier`; the id the source was asked for is never consulted (f-g3zp). Reproduced with two Java-first sources asked for `C-1`: `crm` holds `customerId` `C-1` and `name`; `loans` holds `applicationId` `APP-7` (`@InternalIdentifier`), `applicantId` `C-1` (`@SubjectIdentifier`) and `applicantName` (`subject=applicantId`). Before this task another name gave `INCONSISTENT` and the same one `CONSISTENT`; now both give `MISSING_IN_SOME_SOURCES`, which hides a disagreement.
- **(a), chosen:** a value also belongs to the record's own subject when its subject is the id the source was asked for. A value about anyone else stays out. `SourceRecord` carries that id, added before the 0.9.0 freeze.
- (b), rejected: keep the rule, document the limit, and fix it later.

## Acceptance
- [ ] AC1 Two sources with different values in one nested field give `INCONSISTENT`, for Java-first and for configured JSON sources. The same holds for a value in a list of texts and in a list of objects.
- [ ] AC2 Each row of the table has a test. Order and repeats in a list change nothing. `{A}`, `{A, B}` and `{C}` give `INCONSISTENT`, and three names of which one does not fit are not `ABBREVIATION`.
- [ ] AC3 The reproduced case, `{A}` against `{A, B}`, gives `PARTIAL_OVERLAP`, and never `INCONSISTENT`.
- [ ] AC4 Each subject rule has a test, for Java-first and, where it can occur, for configured JSON: a nested object with its own different identifier is left out, and one that repeats the record's is compared; a `subjectField` that names the record's own identifier is compared, one that names another is not, and a missing sibling is left out without an exception; a JSON source whose subject is below the root compares that subject's object.
- [ ] AC5 A nested text shaped like an instruction gives one finding per source and path. A path holds declared names only, never a key from the payload.
- [ ] AC6 No value is read where the scrubber would not descend: an undeclared structure, an object in an array inside an array, or a depth beyond the engine's limit. Text in an array inside an array is read. The walk throws nothing on such a record.
- [ ] AC7 `fieldsFor` returns only root fields that belong to the record's own subject. A finding about a nested value adds nothing to `identity`. (Amended 2026-12-26, OD-378-3) One exception is accepted: an instruction finding on a nested value in a namespace still adds that namespace's own root field, scrubbed, to `identity` (f-611k).
- [ ] AC8 No raw value or payload key appears in a finding, a log line or an exception (every logger at TRACE).
- [ ] AC9 (amended 2026-12-26) The four characterisation files under Owns change only by what the `FINANCIAL_VALUE` balance adds: a `MISSING_IN_SOME_SOURCES` finding, and its redacted entry in the `identity` of `compare_entity_sources`. The other characterisation files, `WorkedExampleTest` and the existing tests of `CompareEntitySourcesTool` are not in the diff, and pass.
- [ ] AC10 `enums.txt` gains only the new kind. `docs/tools.md` describes it, corrects the places that count the kinds (:324, :438, :452), says that sets are compared, and says that another subject's values are not. Both pages drop the limits that 373 wrote (nested values; numbers and booleans) and give the number rule. (Amended 2026-12-26, OD-378-2) Both pages state the limit on JSON numbers with a decimal point or an exponent in full, as plainly as a feature: different numbers can be reported as agreeing, equal ones as differing, and a number outside the range of a double is read as infinity or as 0. The example answers for customer 123 in `docs/tools.md` and `docs/agents/stdio.md` are captured again.
- [ ] AC11 In a scratch copy each mutation fails a named test: the last value kept instead of the set; a guarantor's name compared; lists skipped; the path built from a payload key.
- [ ] AC12 `./mvnw -B verify` passes.
- [ ] AC13 (added 2026-12-26) For Java-first and for configured JSON sources: a number and its plain digits as text give `CONSISTENT`; so do `BigDecimal` 1200.00, long 1200 and JSON 1200, and JSON 10000000.5 and the text `10000000.5`; two different numbers, and `true` beside `false`, give `INCONSISTENT`. A text and a number in one namespace are both kept: `{X, 1}` against `{Y, 1}` gives `PARTIAL_OVERLAP`, never `CONSISTENT`. A number with an exponent of a billion is compared without an error and within the memory limit of the test. (Amended 2026-12-26, OD-378-2) A JSON number with a decimal point or an exponent is compared by the double it is read as, so none of this is asked of it beyond a double's precision or range.
- [ ] AC14 (added 2026-12-27, OD-378-4) The id a source was asked for counts as the record's own subject:
  - The reproduced case gives `INCONSISTENT` for another name and `CONSISTENT` for the same one, with the applicant named by `subject=` and with the applicant as a nested object with its own identifier.
  - The guarantor on the same loan stays out of the comparison, of `fieldsFor` and of `identity`.
  - The orchestrator passes the key of each source's own request. A test shows it with a source whose key differs from the caller's `subjectId`. For a followed link the diff shows it, because `follow` runs no comparison that a test could observe.
  - The old constructors give the old rule. `spi-signatures.txt` gains only the lines of the new component. `docs/tools.md` and `docs/protect-your-own-api.md` both state the rule.
  - In a scratch copy each mutation fails a named test: the requested id not consulted for a field; not consulted for a nested object; the caller's `subjectId` passed instead of the source's key.

## Checks
- `values` test — AC4, AC5, AC6, AC13, AC14
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core -am test -Dtest=ComparableValuesTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*ComparableValuesTest.xml`
  min-passing: 12  max-skipped: 0
- `kinds` test — AC1, AC2, AC3, AC8, AC13, AC14
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=NamespaceCorrelationServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*NamespaceCorrelationServiceTest.xml`
  min-passing: 22  max-skipped: 0
- `json` test — AC1, AC5, AC7, AC13
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=ConfiguredJsonFindingsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*ConfiguredJsonFindingsTest.xml`
  min-passing: 16  max-skipped: 0
- `requested-id` test — AC14 (added 2026-12-27)
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=RequestedIdCorrelationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*RequestedIdCorrelationTest.xml`
  min-passing: 2  max-skipped: 0
- `diff` read — AC9, AC10, AC11, AC14
  how: the diff changes the characterisation files only as AC9 says; the pages say what AC10 asks; the Outcome names the test each mutation failed.
- `verify` command — AC12
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Reading a JSON number with a decimal point or an exponent exactly: 379-read-json-numbers-exactly.
- Looking `identity` up per source: 380-show-only-own-values-in-identity.
- Comparing two sources' values about another subject, such as the same guarantor in both.
- Showing nested values in `identity`.
- `contract-register.md`: 350 adds the new kind. The changelog and migration lines: put them in the Outcome for 281.

## Outcome

Landed on 2026-12-26 as merge `d2fb3875`, verified first at `457367f6` and, after a fourth fix round on the record branch (pull request 326, OD-378-4), at `f3450328`. The comparison reads every value of the record's own subject, nested or listed, numbers and booleans included, and compares what each source holds as a set; `PARTIAL_OVERLAP` is a new finding kind. This fixes f-fhzh of 373.

**Verification.** Four fix rounds. After the third, the review was clean and acceptance was approved; a full `verify` at `457367f6` ran 6,771 tests, 0 failed, 42 skipped (39 of them the Hazelcast spikes that run on an upgrade only), without 364, 336 or 350. The outside review of pull request 326 then found f-g3zp (P2), and the fourth round fixed it: the code review was clean, and a full `verify` at `f3450328`, with 336, 350, 364 and 378 together, ran 6,858 tests, 0 failed, 42 skipped.

**`identity` probe of round 4.** An applicant named by `subject=` gives `identity` = `{name, applicantName}`, an applicant as a nested object gives `{name}` (root fields only), and no guarantor field or object appeared in any of the four cases.

**Mutations**, each in a scratch copy:

| Mutation | Failed tests |
|---|---|
| keep the last value instead of the set | `NamespaceCorrelationServiceTest.aSharedValueIsAPartialOverlap`, `aTextAndANumberAreBothKept`, `equalSetsAreConsistent` and 2 more |
| compare the guarantor's name | `ComparableValuesTest.aNestedObjectWithAnotherIdentifierIsLeftOutAndOneThatRepeatsTheRecordsIsCompared` and 2 more |
| skip lists | `ComparableValuesTest.nestedValuesAndValuesInListsAreComparedUnderTheirDeclaredPath`, `NamespaceCorrelationServiceTest.nestedAndListedValuesAreCompared` and more |
| build the path from a payload key | `ComparableValuesTest.nothingIsReadWhereTheScrubberWouldNotDescend` |
| drop the one-loose-form condition of `ABBREVIATION` | `NamespaceCorrelationServiceTest.oneNameEachShortenedIsAnAbbreviation` |
| round 4: do not consult the requested id for a field | `ComparableValuesTest.theRequestedIdIsTheRecordsOwnSubjectForASiblingANestedObjectAndARecordWithNone`, `RequestedIdCorrelationTest.anApplicantNamedBySubjectIsComparedAndTheGuarantorIsNot` and `theOrchestratorPassesTheKeyOfEachSourcesOwnRequest` |
| round 4: do not consult it for a nested object | the same `ComparableValuesTest` method and `RequestedIdCorrelationTest.anApplicantWithAnIdentifierOfItsOwnIsComparedAndTheGuarantorIsNot` |
| round 4: pass the caller's `subjectId` instead of the source's key | `RequestedIdCorrelationTest.theOrchestratorPassesTheKeyOfEachSourcesOwnRequest` |

**For 281, changelog.** The source comparison now reads nested objects and lists, numbers and booleans, and compares what each source holds as a set; new finding kind `PARTIAL_OVERLAP`; values of another subject are left out. It also reads values about the id a source was asked for, such as an applicant on a loan record (OD-378-4). `EntityCorrelationService.SourceRecord` gains `requestedId`, and its `toString` prints neither it nor the record.

**For 281, migration.** Handle `PARTIAL_OVERLAP` where `ConsistencyFinding.Kind` is switched on. Expect new findings (the example gains `MISSING_IN_SOME_SOURCES` on `FINANCIAL_VALUE` and `balance` in `identity`). The field of an instruction finding can be a path such as `orders[].note`. `fieldsFor` returns only root fields of the own subject. f-y04j (NOTE, corrected by OD-378-4): a Java-first model with no `@InternalIdentifier` whose field says `subject=` a `@SubjectIdentifier` is compared when that sibling holds the id the source was asked for, and not otherwise. A custom `EntityCorrelationService` receives `requestedId`, a raw id that must never be logged. Code that deconstructs `SourceRecord` with a record pattern needs the fourth component. The two shorter constructors give the old rule.

**Limits.**

- A JSON number with a decimal point or an exponent is compared by the double it is read as (OD-378-2; 379).
- A token is made from another text form of a number than the comparison uses (OD-379-1).
- Values about another subject are not compared between sources, and undeclared properties are not read.
- An id is matched as text, so a record that names the person by another of their ids is left out, and another person's value counts as the record's own when that person's id is the same text as the id the source was asked for.
- `identity` shows root fields only, and can show a field no comparison is about or another person's node (f-611k, f-7p94, f-e58j; 380).

**Follow-ups.** f-djdc and f-v5hp (P3): three guards of the walk have no test that fails without them (the array depth limit off by one, `siblings.containsKey` in `namesSubject`, a blank subject read as none). f-trze (NOTE): `RecordView.rootFields()` has no caller in main code and is public in `core.spi`; decide before the 0.9.0 freeze. f-yhxn was fixed by this record.
