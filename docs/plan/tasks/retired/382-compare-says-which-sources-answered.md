# 382 — Say in `compare_entity_sources` which sources did not answer

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354, 379, 380
**Owns:**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/CompareEntitySourcesTool.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/ResponseSize.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/ResponseSizeTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/CompareEntitySourcesToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/CompareEntitySourcesStatusTest.java *(new)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/CompareEntitySourcesWorkedExampleTest.java
- data-prism-integration-tests/src/test/resources/characterisation/compare-entity-sources.text.json
- data-prism-integration-tests/src/test/resources/characterisation/compare-entity-sources.structured.json
- docs/tools.md
- docs/plan/design/contract-register.md

## Goal
This is the change that the usage review of D-RM-13 (a) asks for. The tool drops the status of every source. If one of five sources times out and the other four agree, the answer is `CONSISTENT` and nothing in it says that a source is missing. That makes the data look cleaner than it is, which the project forbids. Add the statuses before the schema freezes.

## The review (D-RM-13 (a))
Evidence at 1ca392c2, read again at 0802b63d:
- **Use.** No repository file outside the tests, the integration-test application and the docs grants `COMPARE_ENTITY_SOURCES`. The Docker images, the starter examples and the load test do not. No usage data exists, because the project collects none.
- **What only this tool does.** It reports agreement. `get_entity_context` leaves the `CONSISTENT` findings out. It also returns no records, so it is the smaller disclosure of the two.
- **What it lacks.** `ComparisonResponse` has `entityType`, `subject`, `identity` and `findings`. `ContextResponse.sources` holds every status, and the tool does not copy them. When one source of several answers, `findings` can be empty, which reads the same as nothing to compare. Found by reading, not run.
- **Overlap with the new tools.** `get_entity_contexts` returns contexts, `describe_entity_model` returns no data and `follow_bulk` returns counts. None reports agreement on one entity.

## OD-382-1 (decided, coordinator, 2026-12-27): what happens to the tool
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- **Chosen:** keep the tool, its name, capability and arguments, and add the status of each source.
- Rejected: retiring it, which loses the only report of agreement; leaving it as it is, which hides a missing source.

## Order
380 goes first. Both change `CompareEntitySourcesTool`, `ResponseSize`, their two tests, the two characterisation files and `docs/tools.md`. 380 moves the choice of `identity` into `ContextResponse` and takes `note` out of the example; this task starts from that result.

## Contract
The result gains `sources`: an object from source label to `{"status": <code>}`, for every source that was asked, in ascending key order, between `subject` and `identity`. The labels and the codes are those of `get_entity_context`. It holds no entity, link or marker.

## Acceptance
- [ ] AC1 For sources that end `ANSWERED`, `NO_DATA`, `TIMED_OUT`, `FAILED` and `REFUSED` in one call, `sources` has one entry for each with its status and nothing else.
- [ ] AC2 One of three sources times out and the other two agree: the finding is `CONSISTENT` and `sources` shows the timeout. With one source answering out of three, `sources` shows the other two.
- [ ] AC3 The labels are aliases or real names under the same rule as in `get_entity_context`, and equal the labels in `agreementGroups`.
- [ ] AC4 `ResponseSize` counts the new field: for ASCII content where the comparison body is the larger one, the smallest limit that lets it through is exactly the size of the body sent.
- [ ] AC5 The two characterisation files gain `sources` and change in nothing else. Those of `get_entity_context` and the golden `tools-list.json` are not in the diff.
- [ ] AC6 `docs/tools.md` has the row, an updated example from a real run, and one sentence: read `sources` before you read agreement as complete. Its "Arguments" paragraph says that `targetSources` is accepted; today it says that nothing else is.
- [ ] AC7 The register has the field, its row for the review in 6.5 is closed with this outcome, and so is the review's part of S6.
- [ ] AC8 In a scratch copy each mutation fails a named test: only answered sources listed; the entity copied along; the field not counted.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
- `status` test — AC1, AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=CompareEntitySourcesStatusTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*CompareEntitySourcesStatusTest.xml`
  min-passing: 5  max-skipped: 0
- `size` test — AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=ResponseSizeTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*ResponseSizeTest.xml`
  min-passing: one more than on `main` when the task starts  max-skipped: 0
- `read` read — AC5, AC6, AC7, AC8
  how: the diff and the Outcome.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `identity` and the findings: 378 and 380.
- An output schema for this tool and for `get_entity_context`. Adding one later breaks no client.
- The changelog line: put it in the Outcome for 281.

## Outcome

Landed 2026-12-29, verified at `e5d71983`. Two code reviews and one fix round, for a sleep in a test, then clean; acceptance is approved. The whole verify ran 7,049 tests with 0 failed and 42 skipped at `7ae356f9`. After it one test class changed (a latch in place of the sleep), and the narrow run passed at the head.

`compare_entity_sources` returns `sources` between `subject` and `identity`: from source label to `{"status": <code>}`, one entry for every source that was asked, in ascending key order, with the labels and codes of `get_entity_context`. It holds no entity, link or marker, and `ResponseSize` counts it. The example in `docs/tools.md` is from a run of the stdio fixture server (`ExampleApplication`). The record change corrects the "Arguments" paragraph of `get_entity_context` in the same page, which did not name `targetSources` (f-sdye).

Limits:

- A source that no role of the caller grants, or that `targetSources` leaves out, is not in `sources`, and nothing marks that it is missing (the decision of 354). The sentence "read `sources` before you read agreement as complete" is therefore about the sources that were asked. 358 has a follow-up to say so (f-mrk0).

Mutations (AC8), each in a scratch copy with `ResponseSizeTest`, `CompareEntitySources*Test` and `ResponseLimitRefusalTest`, and the tests each failed:

- Only answered sources listed: `CompareEntitySourcesStatusTest.everyStatusIsListedAndNothingElse`, `anAgreementStillShowsTheSourceThatTimedOut` and `oneAnswerOfThreeShowsTheOtherTwo`.
- The entity copied along: `CompareEntitySourcesStatusTest.everyStatusIsListedAndNothingElse`, `CompareEntitySourcesIdentityTest.theByteLimitCountsTheNodeThatIsSent` and `ResponseLimitRefusalTest.comparisonFindingsAreBoundedBeforeAllowIsAudited`.
- The field not counted: `ResponseSizeTest.theComparisonBodyCountsEachSourceStatusAndNoEntity`, `CompareEntitySourcesIdentityTest.theByteLimitCountsTheNodeThatIsSent` and `ResponseLimitRefusalTest.comparisonFindingsAreBoundedBeforeAllowIsAudited`.

AC3 and the source that no role grants are held by `CompareEntitySourcesStatusTest.labelsAreThoseOfGetEntityContextAndOfTheAgreementGroups` and `aSourceNoRoleGrantsIsNotListed`.

Changelog line for 281, under Added: `compare_entity_sources` returns `sources`, the status of every source that was asked, so an agreement can be read against the sources that did not answer.
