# 339 — Add `describe_entity_model`: which key namespaces join the sources of an entity type

**Repo:** .
**Release:** 0.9.0
**Depends on:** 356, 376
**Owns:**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/CatalogQueries.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/EntityModelRelations.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/EntityModelTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/EntityModelRelationsTest.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DescribeEntityModelTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServer.java
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/describe_entity_model.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/describe_entity_model.output.json
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/DescribeEntityModelToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolValidatesInputTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolsListGoldenTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/CatalogToolSchemaTest.java
- data-prism-mcp/src/test/resources/io/github/aindriub/dataprism/mcp/golden/tools-list.json
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/CatalogWiring.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/CatalogConfigurationTest.java
- data-prism-architecture/src/test/resources/freeze/codes.txt
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolRefusalTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ListSourcesToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolAdmissionEnforcementTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/OversightConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ReidentificationConfigurationTest.java
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/operator/OperatorSurfaceTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/StdioCatalogToolsTest.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismPropertiesValidator.java *(the tool names of `UNKNOWN_OVERSIGHT_TOOL` only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java *(the hint of `UNKNOWN_OVERSIGHT_TOOL` only)*
- docs/configuration.md *(the three rows that list the names `approval-required-tools` accepts)*

## Goal
An agent that knows an entity type cannot see which field of one source is the key of another without asking `describe_source` about each. Add the read-only tool that shows it: the sources that serve the type, the key namespaces between them, and the value namespaces that can be compared. It returns declarations only, never data.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/catalog.md section 5 is the contract, schemas included. Section 8 item 14 is the test obligation. Decided: OD-C15 (a) with `comparableValues`, OD-C17 (a) registered with links off and showing `acceptedBy` only.
- `DescribeSourceTool` is the shape to follow, over `ToolGate` (376), which holds the steps before the tool's own work. `Capability.DESCRIBE_ENTITY_MODEL` exists.
- `LinkTargets.forNamespace` is the rule the link builder and `follow` both use, direct before translated. Build the relations on it, in `orchestration.links`, so that they cannot drift. It marks a target `eligible: false` when its entity type cannot be decided.
- `ContextOrchestrator.describe` gives each source's fields with their key and value namespaces, for Java and configured JSON sources alike, and gives key namespaces only while links are on.
- `CatalogQueries` has no resolvers today. `CatalogWiring` can take them from `OrchestrationOptions.links()`. Keep the existing constructor: `DataPrismAssembly` uses it.
- `SourceLabels.forRequest` decides what a caller may see: the grant of the called tool, then `SourceVisibility` (354).

## Where the code differs from the design
- Labels are capped at 64 (331), not 128.
- `producedBy` and `acceptedBy` can name the same source, as the design's example shows; the link builder never links a source to itself. The property test leaves those pairs out.
- `acceptedBy` lists an ineligible target, because it does declare the key. The property test compares eligible targets.

## Acceptance
- [ ] AC1 The tool is served whenever the catalog is, needs `DESCRIBE_ENTITY_MODEL`, and serves the two schemas of section 5 with 64-character labels.
- [ ] AC2 For generated estates, the direct and translated relations equal the links `LinkBuilder` issues for the same declarations, apart from the two exceptions above. A target that is direct is not also listed as translated. No relation uses two resolvers.
- [ ] AC3 With links off, `producedBy` and `reachesAs` are absent and `acceptedBy` is present.
- [ ] AC4 `comparableValues` lists a value namespace only when two or more permitted sources of the type have a `SYNTHETIC` or `TOKEN` field in it.
- [ ] AC5 Every list is in the ascending order of section 5. Two estates that differ only in registration order give the same body.
- [ ] AC6 A source the caller may not see appears nowhere, changes no other line, and is not counted (tested with a grant that leaves it out). No resolver name appears. Under aliases no real name appears.
- [ ] AC7 A type no source serves, and one that only hidden sources serve, are refused with the same text and code, `ENTITY_MODEL_NOT_AVAILABLE`. The audit tells them apart: `catalog` is `REFUSED:CATALOG_UNKNOWN_ENTITY_TYPE` or `REFUSED:CATALOG_NO_PERMITTED_SOURCE`.
- [ ] AC8 The body passes the response validators and the served schema's caps before it leaves. A failure, or a source that cannot be described, refuses with `ENTITY_MODEL_NOT_AVAILABLE` and returns no partial model.
- [ ] AC9 One audit event per call: `tool`, the audited entity type, the real names of the sources in the response, `names`, and `ALLOW` or `DENY:<code>`. No label sent by the client is copied into it.
- [ ] AC10 No adapter's fetch, no resolver and no read budget is touched (counting stubs).
- [ ] AC11 `tools-list.json` gains this tool only, `codes.txt` its two new codes only (354 added `CATALOG_NO_PERMITTED_SOURCE`), and `EveryToolValidatesInputTest` expects six tools.
- [ ] AC12 In a scratch copy each mutation fails a named test: visibility applied to `sources` but not to `acceptedBy`; translated preferred; a resolver name in the body.
- [ ] AC13 `./mvnw -B verify` passes.

## Amendments
- 2026-12-29, orchestrator: ten files join `Owns`, because a sixth tool now exists. `docs/configuration.md` quotes the hint, and a test compares the two. 381 changes the row below it, so whichever lands second resolves that one place. Seven are tests that list the tools exactly or need a row for each tool. Two hold the tool names that `dataprism.oversight.approval-required-tools` accepts: without `describe_entity_model` there, an operator who wants approval for it gets `UNKNOWN_OVERSIGHT_TOOL`. A test in `OversightConfigurationTest` holds that the name is accepted and that the tool then asks for approval. No criterion changes.
- 2026-12-29, orchestrator, on the second review (f-6a02): `reachesAs` is shown only for a namespace that has a `producedBy` in the same answer. The design bounds the new fact by what a link already tells (section 5, "How it avoids leaking", point 6), and no link starts from a namespace that no permitted source produces. It shows less, and AC2 stands: the relations equal the links that can be issued. The mutation that shows it again joins AC12.

## Checks
- `relations` test — AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=EntityModelRelationsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*EntityModelRelationsTest.xml`
  min-passing: 6  max-skipped: 0
- `model` test — AC4, AC5, AC6, AC7, AC8, AC10
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=EntityModelTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*EntityModelTest.xml`
  min-passing: 12  max-skipped: 0
- `tool` test — AC1, AC9
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=DescribeEntityModelToolTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*DescribeEntityModelToolTest.xml`
  min-passing: 6  max-skipped: 0
- `lists` read — AC11, AC12
  how: the diffs of the golden file and `codes.txt` hold only the additions named; the Outcome names the failing test of each mutation.
- `verify` command — AC13
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Per-source authorisation by role: 354 built it. This task adds no check of its own.
- Paging `producedBy` and `acceptedBy`. The Outcome records the body size of a generated 500-source estate, so that the owner can judge it.
- `docs/tools.md` and the register: 349. `DescribeSourceTool`, `list_sources` and the link builder's behaviour.

## Outcome

Landed 2026-12-29, verified at `53031383a396ddcaee9d13e137f3faa5b228277e`, where the whole verify ran 7,169 tests with 0 failed and 42 skipped. `describe_entity_model` is served with the catalog, needs `DESCRIBE_ENTITY_MODEL` and returns declarations only. It took two fix rounds; the third review, at high effort, found nothing to fix and acceptance approved.

**Choices the brief did not fix.** The listed namespaces are the input keys and the produced namespaces of the serving sources. `reachesAs` also lists ineligible targets, and only for a namespace with a `producedBy` in the same answer (Amendments). An empty `comparableValues` is omitted. A call with no caller audits an empty `entityType`. `dataprism.oversight.approval-required-tools` accepts `describe_entity_model`.

**Mutations**, each alone in a scratch copy:

| Mutation | Failing test |
|---|---|
| Visibility applied to `sources` but not to `acceptedBy` | `EntityModelTest.visibilityNarrowsEveryList` |
| Translated preferred | `EntityModelRelationsTest.aTargetThatIsDirectIsNotAlsoListedAsTranslated`, `everyListIsInAscendingOrder` |
| A resolver name in the body | `EntityModelTest.noResolverNameAndNoRealNameUnderAliases`, `theWholeModel`, three relations tests |
| Audit names labels instead of real names | `EntityModelTest.theAuditNamesRealSourcesUnderAliases` |
| The alias condition around the shown names dropped | `EntityModelTest.aShapedRealNameIsRefused` |
| Translations shown without a producer | `EntityModelTest.reachesAsNeedsAPermittedProducer` |
| Sources reached by translation not audited | `EntityModelTest.aSourceReachedByTranslationIsAudited` |
| Links off ignored | `EntityModelTest.theWholeModel` and others |
| Label cap removed | `EntityModelTest.theLabelCapIsChecked` |
| A label collision answered as not available | `EntityModelTest.aLabelCollisionIsRefused` |
| A label failure rethrown | `EntityModelTest.labelsThatFailAreRefused` |

**Limits.** The body for 500 sources (aliases, one namespace, one producer and one comparable field each) is 93,717 bytes. The model of one entity type is refused whole, with audit code `CATALOG_DESCRIPTION_REFUSED`, once its text passes the 262,144 characters of the shape scan: 500 sources with 8 fields each refuse, with 7 they pass (f-6tsy, accepted for 0.9). The tool tests were written with the tool and not seen red first. `PiiLogScanTest` and `AuditFilePiiScanTest` were not extended.

**Changelog lines** (281 writes `CHANGELOG.md`; 349 documents the tool).

- Added the `describe_entity_model` tool (capability `DESCRIBE_ENTITY_MODEL`), with the code `ENTITY_MODEL_NOT_AVAILABLE` and the audit-only code `CATALOG_UNKNOWN_ENTITY_TYPE`.
- `describe_entity_model` can be named in `dataprism.oversight.approval-required-tools`.

**Migration line.** A role that already holds `DESCRIBE_ENTITY_MODEL` can now call the tool.

**Left open.** f-cez1 (P3), f-zdxz (P3, the `ListSourcesTool` comments; its `docs/faq.md` part was corrected with this record) and f-1vhf (note, corrected in `design/catalog.md` with this record).
