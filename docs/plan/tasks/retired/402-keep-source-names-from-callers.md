# 402 — Keep the name of a source from a caller who may not know it

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354, 379, 381
**Owns:**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/SourceDescriptionChecks.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/SourceCatalog.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/SourceCatalogTest.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonScrubbingEngine.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/JsonTreeScrubbingEngine.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/JsonTreeScrubbingEngineTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonUndeclaredKeyRefusalTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonPathScrubbingTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonRootLeafShapeTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/ConfiguredJsonNestedHttpTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/SourceNameInRefusalHttpTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java *(the hint of `SOURCE_DESCRIPTION_LEAKS_NAME` only)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/CatalogConfigurationTest.java
- docs/configuration.md
- docs/protect-your-own-api.md
- docs/plan/design/catalog.md

## Goal
Two texts can tell a caller the real name of a source it should not learn. Close both. A second security review of 354 found them on `main`, and both were run. The access rule itself held.

## Context
Line numbers are at fab320ff.

**1. A real description names another source.** `SourceDescriptionChecks.check` looks for the names of other sources in the alias text only. The design (`catalog.md`, below the table of section 2) left the real text out, because only a caller who sees real names is shown it, and before 354 such a caller could see every source. Now a role may grant `public-*` only. If the real description of `public-news` says "A nightly copy of hr-pay", `list_sources` and `describe_source` tell that caller that `hr-pay` exists.

**2. A refusal path starts with the source's real name.** `ConfiguredJsonScrubbingEngine` puts `sourceName` in front of the path in six places (`rg -n 'sourceName' ` finds them), and `JsonTreeScrubbingEngine.scrub` uses the class name of the model as the path of `MODEL_NOT_EXPOSED` and `NOT_AN_OBJECT`. `ToolCalls.refused` sends the path to the client. When a configured JSON source sends a structure where the catalogue declares a scalar, and no other source is left to answer, a caller who sees aliases gets `refused: NESTED_LEAF_NOT_SCALAR at customer-nested-api$.address.ssn`. 0.8.0 does the same. `follow` rethrows the same refusal; that route was read, not run.

## OD-402-1 (decided (a), owner, 2026-12-28): a real description that names another source
- **(a), chosen by the owner:** refuse to start, with `SOURCE_DESCRIPTION_LEAKS_NAME`, as for an alias description. One rule, and some operators must reword a description when they upgrade.
- (b), rejected: show the alias description where the real one names a source the caller may not see. The swap itself hints that something is hidden.
- (c), rejected: a warning at startup. The leak stays until somebody acts on it.

## OD-402-2 (decided, orchestrator, 2026-12-29; the owner may still change it): which finds of another name are excused
Found by the code review (f-r29x, f-znjd). The Contract forbids another source's name and excuses only one that is a part of the source's own name. Two cases were left open.
- **Chosen:** a find is excused only where it lies whole inside the source's own name. One that overlaps the own name only in part refuses: with sources `ap` and `payroll`, "matched to a payroll run" holds `ap` by accident. The adapter class and the host excuse nothing: with the host `hr-pay` beside a source `hr-pay`, the text would tell a caller that `hr-pay` exists. Both may be named as long as they hold no other source's name.
- Rejected: counting an own name only where the text writes it as words of its own. It still lets the host through, and is a second rule to explain.
- Rejected: leaving both and documenting them. A later release could not start refusing them. The cost of the choice is that an operator rewords a description.

## Contract
- A real description may name its own source, its adapter class and its host, as today. It may not contain the name of another source of the estate, by the comparison rule 5 uses for alias texts.
- A text that names its own source does not fail because another source's name is a part of that name: `parcel-service` may call itself that beside a source `parcel`. Its own name is taken out first, and what is left on either side of it is not joined.
- The message names the source and the rule, never the text and never the other source.
- No refusal path that reaches a client holds the name of a source, of a model class or of an adapter class. A path starts at `$`.
- The operator still finds the source: the audit entry of the refused call names it as it does today. Codes do not change, and no code is added.

## Acceptance
- [ ] AC1 A real description that contains another source's name refuses startup with `SOURCE_DESCRIPTION_LEAKS_NAME`: as written, in other letter case, with other punctuation (`hr pay`, `HR_Pay`), from a JSON source file and from an adapter's `description()`. The refusal text holds neither the other name nor the description.
- [ ] AC2 A real description with its own source's name, adapter class or host still starts, also where another source's name is a part of its own name. Own name taken out does not join its neighbours into another source's name.
- [ ] AC3 Every shipped example, fixture, compose file and the load-test configuration starts. The Outcome names the search and what had to be reworded, if anything.
- [ ] AC4 Over HTTP, for a caller who sees aliases: a stale shape, an undeclared key, a reserved key and a failed raw-value check of a configured JSON source, each the only source, give a refusal whose text and structured content hold no source name. The same for `follow`. The code is the one of today, and the path starts at `$`.
- [ ] AC5 The audit entry of each case of AC4 still names the source and the code.
- [ ] AC6 `MODEL_NOT_EXPOSED` and `NOT_AN_OBJECT` have the path `$`. A test goes over the constructors of `PrivacyRefusedException` in the main code, or the Outcome lists each one, and shows that no other path holds a source, model or adapter name.
- [ ] AC7 `docs/configuration.md` (the `real-description` row, the row of the code, the hint) and `docs/plan/design/catalog.md` (rule 5 and the paragraph on the real text) say the new rule and give 354 as the reason. `docs/protect-your-own-api.md` shows the new refusal text, taken from a run.
- [ ] AC8 In a scratch copy each mutation fails a named test: rule 5 left out for the real text; own name not taken out; own name taken out with its neighbours joined; the source name put back in one path.
- [ ] AC9 `codes.txt` and the characterisation files are not in the diff, and `./mvnw -B verify` passes.

## Checks
- `catalog` test — AC1, AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=SourceCatalogTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*SourceCatalogTest.xml`
  min-passing: five more than on `main` when the task starts  max-skipped: 0
- `http` test — AC4, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=SourceNameInRefusalHttpTest,ConfiguredJsonNestedHttpTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*SourceNameInRefusalHttpTest.xml`
  min-passing: 5  max-skipped: 0
- `read` read — AC3, AC6, AC7, AC8
  how: the diff and the Outcome.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- A source's name in free text that rule 5 does not catch, such as half of a name: the accepted limit of rule 5.
- The minor findings of the same review: an application's own `ContextOrchestrator` or `AuthorizationService` bean, the `"*"` grant in the published image, and re-identification, which source grants do not limit. They are in `PLAN.md`.
- The changelog and migration lines: put them in the Outcome for 281 and 358. A 0.8 configuration whose real description names another source no longer starts, and a refusal path no longer starts with the source's name.
- Not beside this task, as they share files: 281, 306, 349, 358, 359, 371.

## Outcome

Landed 2026-12-29, verified at `f8bb393a` after two fix rounds. The whole verify at that head, with 341 merged in, ran 7,551 tests, 0 failed, 42 skipped. The closing full review at high effort was clean and acceptance was approved.

**What the rounds changed.** Round 1: another source's name is excused only where it lies whole inside the source's own name, and the adapter class and host excuse nothing (OD-402-2, findings f-r29x and f-znjd); the test of the refusal paths walks only the main sources, since walking more could make it flake (f-e0xw). Round 2: 341 was merged in, and its path `items` of `BATCH_TOO_LARGE` was added to the reviewed list; every other refusal of 341 passes `$` or an expression already listed. f-na8a (`docs/extending.md`, `docs/operations.md`) was corrected in the record commit.

**AC3 search.** Tracked Java, YAML, properties and script files outside `docs` and the tests, the compose files, the examples, the load-test `SourceGenerator` and the integration `application.yaml` were searched for `real-description`, `realDescription` and `new SourceDescription`. Only the two stub adapters declare a real text, and each names itself only. No shipped YAML, compose file or load-test configuration holds one. Nothing was reworded. The compose stacks and the load test were not started.

**Served texts and paths.** Descriptions reach a caller through `list_sources` and `describe_source` only; `describe_entity_model` serves no description text. `everyRefusalPathIsReviewed` reads every main source and compares the path argument of each `PrivacyRefusedException` constructor call, `super` calls included, with a reviewed list by file. It reads the expression, not the value of a variable such as `path`.

**Mutations (AC8).** Each named mutation and the further ones, run in scratch copies, failed a named test, in these groups: rule 5 left out for the real text; the bounds, overlap and normalisation of the own-name excuse; own name not taken out, or taken out with its neighbours joined; the class or host excusing again; the alias rule's own or other names left out; a source name or model class name put back in a path. One was not run: removing the empty-name guard of round 0 would loop without end, and round 1 removed the guard, as a source name is never empty.

**Limits.**

1. An accidental hit of the own name across a word boundary still excuses another name that is a part of the own name.
2. Names that compare alike (`hr-pay`, `hrpay`) cannot be told apart, so naming the own one is allowed.
3. A short source name is found inside a longer word and refuses.
4. Field paths, key namespaces and entity types are not checked for source names.
5. Some paths still do not start at `$`, none holding a source, model or adapter name: `NO_SOURCE_DATA` and `SCOPE_READ_BUDGET` (caller or entity type), link, `NO_TOKEN_SOURCE` (privacy namespace) and `UNKNOWN_SUBJECT_FIELD` (field name).
6. Configured JSON refusals now carry the source in the exception message, and `MODEL_NOT_EXPOSED` and `NOT_AN_OBJECT` the class. No tool sends the message; an embedding application that shows exception messages to callers would show it, as before.

**CHANGELOG (281, 358):** A source description may no longer name another source: a configuration whose real-description names one, also inside a longer word, across punctuation or as part of its own adapter class or host, now refuses to start with SOURCE_DESCRIPTION_LEAKS_NAME; only a name lying whole inside the source's own name is allowed. A refusal path no longer starts with the name of a configured JSON source or of a model class; it starts at $.

**MIGRATION (281, 358):** Before upgrading from 0.8, remove other source names from every real-description (compared without case or punctuation), including where the name is the source's host or a part of its adapter class. Anything that parsed the source name out of a refusal path must read it from the audit entry.
