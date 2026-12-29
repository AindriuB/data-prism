# 380 — Show only the record's own compared values in `identity`

**Repo:** .
**Release:** 0.9.0
**Depends on:** 378, 379 (379: decided, orchestrator, 2026-12-28; the owner may still change it. They share files, and only the wave order kept them apart)
**Owns:**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/ContextResponse.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/ResponseSize.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java *(`fieldsByNamespace` and its one call only)*
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/CompareEntitySourcesTool.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/ContextResponseTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/ResponseSizeTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/RequestedIdCorrelationTest.java *(its one `fieldsFor` call only)*
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/CompareEntitySourcesIdentityTest.java *(new)*
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/CompareEntitySourcesToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ResponseLimitRefusalTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonFindingsTest.java
- data-prism-integration-tests/src/test/resources/characterisation/compare-entity-sources.text.json
- data-prism-integration-tests/src/test/resources/characterisation/compare-entity-sources.structured.json
- docs/tools.md

## Goal
`identity` in `compare_entity_sources` can show another person's pseudonym under the record's own field name, and fields that no comparison is about. Show only the record's own values that a comparison finding is about, each taken from a source where that field belongs to the record's own subject.

## Context
Line numbers are at 457367f6, the head of 378. This task fixes f-e58j, f-611k and f-7p94 of 378 (OD-378-3). Every value shown today is scrubbed: the fault is whose value it is, not a raw value.

- OD-378-4 (2026-12-27) changed whose value a field is: `ComparableValues.of` and `ownRootFields` take the requested id, and their line numbers below are from before that. Its test `RequestedIdCorrelationTest` calls `ContextResponse.fieldsFor`, which this task changes.

How a name gets into `identity`:
- `DefaultContextOrchestrator.fieldsByNamespace` (:496) asks `ComparableValues.ownRootFields` (:71) for each source's own root fields. That answer is right for each source. The method then joins them into one list for each namespace, and which source a name came from is lost.
- `ContextResponse.fieldsFor` (:112) returns that joined list.
- `CompareEntitySourcesTool.fieldNames` (:243) takes it for every kind of finding, and adds `finding.field()`. `identity` (:215) then looks each name up in every answered source, in ascending key order, and takes the first node.
- `ResponseSize.identity` (:179) repeats the same steps by hand, to count the bytes before the call is audited.

The probed cases. "First" is the source whose key sorts first.

| Finding | Input | `identity` today | Wanted |
|---|---|---|---|
| f-e58j, 1 | `holder` is the text Ann in one source, and an object `{id: G-9, name: Bea}` in the other | `holder` = `{id, name}` when the object source is first | `holder` = Ann's node, in both orders |
| f-e58j, 2 | one model, `guarantorName` with `subject=guarantorId`; `guarantorId` is C-1, the record itself, in one source and G-9 in the other | `guarantorName` = G-9's node when that source is first | the node of the C-1 source, in both orders |
| f-611k | one source, C-1 with name Ann, and a nested guarantor whose name is an instruction | `{name}` | `{}` |
| f-7p94 | the root field `guarantorName`, about G-9, holds an instruction | holds `guarantorName` | does not hold it |

Other facts:
- The label of a `SourceRecord` is the key of that source in `ContextResponse.sources` (`DefaultContextOrchestrator.java:635`).
- `EntityCorrelationService` is a public SPI, so a finding can come from an adopter's own code, with a null namespace too.
- `ResponseLimitRefusalTest.comparisonFindingsAreBoundedBeforeAllowIsAudited` (:107) fills `identity` with ten instruction findings on fields that its record does not declare. Neither option of OD-380-1 shows those, so the test needs declared fields and comparison findings.

## Contract
- A finding adds to `identity` only when it compares a namespace: its kind is not `SUSPECTED_INSTRUCTION_CONTENT`, and its namespace is neither null nor `NONE`. `finding.field()` is never used as a name to look up.
- For such a finding, a name is a candidate in one source only where it is that source's own root field in that namespace, as `ownRootFields` says. Its node is read from that source and no other.
- Sources are read in ascending key order. The first node that is not null is taken and copied as it is. A name already taken is kept. A name with no node is left out, never defaulted.
- One method of `ContextResponse` decides this. The tool and `ResponseSize` both call it, so the size counted is the size sent. It returns the scrubbed nodes, and the tool copies them.
- `get_entity_context` answers as before.

**Public types.** `ContextResponse` changes, on purpose and before the 0.9.0 freeze: the component `fieldsByNamespace` holds its names per source key, in the same place among the six components, and `fieldsFor` takes the source key too. A caller that passes `Map.of()` compiles unchanged. The component stays `@JsonIgnore`, and the new method must not be read by Jackson as a property. `ContextResponse` has no entry of its own in the frozen lists, so none of them changes. `ComparisonResponse`, `ConsistencyFinding` and the SPI do not change.

## OD-380-1 (decided (a), coordinator, 2026-12-27): what `identity` shows for an instruction finding
Decided (a), chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
Today it holds the flagged field itself. In the shipped example that is `note`, the full text of the suspected instruction.
- **(a), chosen:** nothing. The finding still names the source and the field, and `get_entity_context` still returns the text to a caller who may use it. `identity` then holds compared values only, and a suspected instruction is not repeated to the model. Cost: `note` leaves the shipped example, its two characterisation files and `docs/tools.md`.
- (b), rejected: the root field the finding names, where it belongs to the record's own subject, read from the source the finding names. The example does not change. Cost: fields with no namespace must be carried per source as well, `identity` holds text that nothing compared, and when two sources are flagged on one name only one text is shown.

Both options fix f-611k and f-7p94.

## Acceptance
- [ ] AC1 Each of the two inputs of f-e58j gives the wanted node of the table, with the source keys in both orders. Each is run through `CompareEntitySourcesTool` over a real `DefaultContextOrchestrator` and the real scrubbing engine. The first input is also tested for two configured JSON sources.
- [ ] AC2 The input of f-611k gives an empty `identity`, and still one finding, `guarantor.name`.
- [ ] AC3 The input of f-7p94 gives no `guarantorName` in `identity`, also when a second source makes `PERSON_NAME` a comparison finding. The record's own `name` is then there.
- [ ] AC4 (OD-380-1) An instruction finding adds nothing to `identity`, whatever its namespace. A field that is flagged and also compared is there because of the comparison.
- [ ] AC5 A finding from an adopter's own correlation service with a null namespace, with `NONE`, or with another person's field name as its `field` adds nothing and causes no error.
- [ ] AC6 Two sources that use different names for one namespace show both names. A refused source, and one that lacks the field, adds nothing. The existing tests of these rules in `CompareEntitySourcesToolTest` change only in how they build the `ContextResponse`.
- [ ] AC7 `ResponseSize` has no lookup of its own. For ASCII content, where the comparison body is the larger one, the smallest byte limit that lets a comparison through is exactly the size of the body sent. That holds in a case where a name is another subject's field in the first source.
- [ ] AC8 The two characterisation files of `compare_entity_sources` lose `note` from `identity` and change in nothing else, order included. Those of `get_entity_context` and every file under `freeze/` are not in the diff.
- [ ] AC9 The `identity` row of `docs/tools.md` (:323) says: the root fields, in a namespace that a comparison finding is about, that belong to the record's own subject; each copied as it is from the first answered source, in ascending key order, where it is the record's own and present; left out when no such source holds it. It says that another subject's field, a nested value and an instruction finding add nothing. The example (:352) loses `note`. The Javadoc of the tool and of `ContextResponse` says the same.
- [ ] AC10 In a scratch copy each mutation fails a named test: a name read from the first source that holds it, whoever it is about there; the kind of the finding not checked; `finding.field()` looked up again; `ResponseSize` counting the first source's node.
- [ ] AC11 `./mvnw -B verify` passes.

## Checks
- `identity` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=CompareEntitySourcesIdentityTest,CompareEntitySourcesToolTest,ResponseLimitRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*.xml`
  min-passing: 24  max-skipped: 0
- `json` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=ConfiguredJsonFindingsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*ConfiguredJsonFindingsTest.xml`
  min-passing: 26  max-skipped: 0
- `diff` read — AC6, AC7, AC8, AC9, AC10
  how: one method decides the names and nodes, and both callers use it; the characterisation diff is only `note`; no freeze file is in the diff; the page and the Javadoc say what AC9 asks; the Outcome names the test each mutation failed.
- `verify` command — AC8, AC11
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- What is compared, and which findings are given: 378 and 379. `ComparableValues` does not change.
- Showing nested values, or another subject's values, in `identity`.
- The changelog and migration lines (`ContextResponse`, `note`, and an adopter's own finding with no namespace): put them in the Outcome for 281.
- Not beside this task, as they share files:
  - `DefaultContextOrchestrator`: 340, 341, 343, 348, 356. 348 also owns `ResponseSize`, and 340 `ResponseLimitRefusalTest`.
  - The `mcp` and connector tests: 351. If 351 has landed, the new test gives its caller a source grant.
  - `ConfiguredJsonFindingsTest` and `docs/tools.md`: 379.
  - `docs/tools.md`: 281, 306, 349, 358, 359.
  - 382 runs after this task: it changes the tool, `ResponseSize`, their tests, the two characterisation files and `docs/tools.md` again.

## Outcome

Landed 2026-12-29, verified at `caf3bb11`. One clean code review at high effort and no fix round; acceptance approved. The whole verify at the head ran 7,024 tests with 0 failed and 42 skipped. It was not run together with 383; CI does that on the record pull request.

`ContextResponse.comparedValues()` now decides `identity` from field names held per source key, and both `CompareEntitySourcesTool` and `ResponseSize` call it. `ContextResponse.fieldsByNamespace` is held per source key and `fieldsFor` takes the source key too, a change to a public type made on purpose before the freeze. A caller that passes `Map.of()` compiles and gets an empty `identity`. An instruction finding adds nothing to `identity` (OD-380-1 (a)).

AC10 mutations, run once each in a scratch copy, and the tests each failed:

- A name read from the first source that holds it: `CompareEntitySourcesIdentityTest.aNameIsReadFromTheSourceWhereItIsTheRecordsOwn`, `.aTextIsShownRatherThanAnObjectHoldingAnotherPerson`, `.theByteLimitCountsTheNodeThatIsSent`, and `ConfiguredJsonFindingsTest.aNameThatOneJsonSourceHoldsAsAnObjectIsShownAsTheTextOfTheOther`.
- The kind of the finding not checked: `.aFlaggedNestedNameBringsNothingIn`, `.aFlaggedRootNameOfAnotherSubjectIsNotShown`, `.anInstructionFindingAddsNothingWhateverItsNamespace`.
- `finding.field()` looked up again: `.anAdoptersFindingWithNoNamespaceOrAForeignFieldAddsNothing`.
- `ResponseSize` counting the first source's node: `.theByteLimitCountsTheNodeThatIsSent`.

For 281, CHANGELOG (Fixed): `compare_entity_sources` `identity` shows only the values of the record itself that a comparison finding is about, each from a source where the field belongs to that record's own subject. It no longer shows the pseudonym of another person, a nested value, or a field that is only flagged as a suspected instruction (`note` in the shipped example).

For 281, migration: `ContextResponse.fieldsByNamespace` is now held per source key (`Map<String, Map<PrivacyNamespace, List<String>>>`), `fieldsFor` takes `(sourceKey, namespace)`, and `comparedValues()` is new. A caller passing `Map.of()` compiles unchanged but gets an empty `identity`. A finding from an adopter's own `EntityCorrelationService` adds to `identity` only when its kind is not `SUSPECTED_INSTRUCTION_CONTENT` and its namespace is neither null nor `NONE`; its `field()` is no longer looked up. The flagged text is still returned by `get_entity_context` to a caller who may use it.

Follow-up: f-gfzg (P3), no test holds that a null node is passed over.
