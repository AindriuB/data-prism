# 331 — Refuse a source name outside the grammar on every route and cap source labels at 64

**Repo:** `.`
**Release:** 0.9.0 (refuses names that start today and narrows three tool schemas, so it must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 279 has merged
**Depends on:** 279 (creates `RefusalGuide.java`; edits `docs/configuration.md` and the register)
**Blocks:** 281; also runs before 280
**Decisions:** f-82pg (stale register row) closes here. The refusal is OD-C18 (c) and the 64 cap is OD-200-4, both long decided. OD-331-1 below was decided by the owner on 2026-12-22. None is open.
**Owns:**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/SourceCatalog.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/SourceNames.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/CatalogQueries.java *(`MAX_SOURCE_CHARS` only)*
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolCalls.java *(`MAX_TARGET_LABEL_CODE_POINTS` and its Javadoc only)*
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/describe_source.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/describe_source.output.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/list_sources.output.json
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/CatalogWiring.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java *(the `INVALID_SOURCE_NAME` entry only)*
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/metrics/Metric.java *(the gauge's constant only: OD-331-1)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/metrics/PrivacyMetricsTest.java *(the gauge only: OD-331-1)*
- data-prism-architecture/src/test/resources/freeze/enums.txt *(OD-331-1: the constant leaves the `Metric` line, :29)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/LinkKeysHealthTest.java *(the gauge only: OD-331-1)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/SourceCatalogTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/CatalogPagingTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/CatalogQueriesTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/LabelsAndTargetingTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/LinkBuilderTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/LinkTargetsTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ListSourcesToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/TargetSourcesToolTest.java
- data-prism-mcp/src/test/resources/io/github/aindriub/dataprism/mcp/golden/tools-list.json
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/JsonSourceStartupRefusalTest.java *(`digitFirstNameStillStarts` only)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/CatalogConfigurationTest.java
- docs/configuration.md *(the WARN sentence at about :721-724, and the `INVALID_SOURCE_NAME` row of 279's index)*
- docs/operations.md *(the WARN sentence at :103-104 and the gauge row at :154)*
- docs/tools.md *(the 128/64 statements at :544, :593 and :627-629)*
- docs/extending.md *(the `sourceName()` bullet of the hand-written adapter, about :287)*
- docs/plan/design/contract-register.md *(the `INVALID_SOURCE_NAME` row and the gauge's row)*

## Goal
A source name becomes a label, an audit key, a property name and part of a link. The owner decided that from the 0.9 freeze a name outside `[a-z][a-z0-9-]{0,63}` refuses startup with `INVALID_SOURCE_NAME`. Today only `@DataPrismSource` enforces that; other routes log a count and start. Enforce it once, where every route meets, and lower the source-label caps from 128 to 64 as decided for the same moment.

## Context
Line numbers are at 8c0a2601 (329's head, which adds `core.refusal.StartupRefusalException`). "Run" means a scratch copy compiled and tested outside the repository on 2026-12-22, without Maven.
- **Every route meets in `SourceCatalog.build`** (`SourceCatalog.java:70-106`): `CatalogWiring.dataPrismSourceCatalog` (:78-96) for every adapter bean (hand-written, `@DataPrismSource`, `json-sources:`), `DefaultContextOrchestrator.java:174` when no catalog is given (no Spring, or adapters that are not beans), and the integration-tests launcher. `dataprism.sources.<name>` cannot add a name: `DataPrismContractValidator.java:59-80` refuses a key with no adapter.
- Two earlier checks stay, because they run before a property lookup that would fail raw: `DeclaredSourcesRegistrar.nameOf` (whole grammar) and 329's `rejectTransportDisagreement` (names Spring cannot use). A `json-sources:` name such as `9customers` passes the second and reaches `build` (run).
- **The connector also runs without the starter.** Its own orchestrator (`ConfiguredJsonSourcesAutoConfiguration.java:237-245`) then reaches `build` directly, so a plain `IllegalArgumentException` would surface with no type an analyser knows (run). With the starter, `CatalogWiring` builds the catalog first.
- `CatalogWiring.catalogRefusal` (:144-153) reports any code it does not list as `INVALID_SOURCE_DESCRIPTION`.
- **A lazy start would swallow the refusal** (run). `dataPrismCatalogSignals` (:236-251) resolves the catalog inside `catch (RuntimeException)`, so with `spring.main.lazy-initialization=true` the context starts. With the `getBean` call moved before the `try`, it refuses, and no other autoconfigure, connectors-rest or server unit test changed.
- The analyser block never prints the message (279). It prints `where`, and only for the core type. The message of a failed bean method does reach the log: in Spring's WARN line, or, in a web application, in Boot's `Error starting Tomcat context` line (run with the starter, 2026-12-23).
- **Nothing shipped is refused.** No example, compose file, YAML fixture, quickstart or doc uses such a name (whole tree scanned). Only the tests below do.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Fixtures are invented; domains are `.invalid` or `.example`. Mutations run in a scratch copy.

## Decisions
| | Decided by the planner within OD-C18 and OD-200-4 | Rejected |
|---|---|---|
| D1 | One check in `SourceCatalog.build`, before the duplicate and description checks. It names the first bad name in byte order and throws `StartupRefusalException` (an `IllegalArgumentException`), with `where` the shown name, as 329 does. `CatalogWiring` lets it through as it is, so that the block prints `Where: <name>` with the starter too (orchestrator, 2026-12-23). | Turning it into a `DataPrismConfigurationException`, as `CatalogWiring` does its other refusals: that type has no `where`, so the block would not name the source. A check in `CatalogWiring` only: it misses the two routes above that do not use it. A plain `IllegalArgumentException`. One check per route. |
| D2 | The message shows the name as `StrictYaml.shown` does and states the rule, including "at most 64 characters": a longer name is shown cut to 64 and would look valid. | Showing no name: `catalog.md:781` says that only of the 0.8 log line, and the operator must know which source to rename. |
| D3 | A lazy start refuses too: resolve the catalog outside the `catch`. Other catalog refusals (`MISSING_PAGING_KEY`, `SOURCE_DESCRIPTION_LEAKS_NAME`) then also refuse at a lazy startup, not at first use. | Leaving it: "refuses startup" would be false. |
| D4 | The 64 cap is in this task. `DECISIONS.md:182` ties it to the refusal, it is safe only once longer names cannot start, and both changes rewrite the same tests. | A task of its own: same files edited twice; if it slipped, the freeze would fix 128. |

**OD-331-1 (decided by the owner, 2026-12-22): (a).** Remove the gauge `dataprism.catalog.source_names.nonconforming`, its `Metric` constant and `nonconformingNameCount()`. It can only read 0 once such names are refused, and 0.9.0 is the last release where a name can go without breaking the frozen surface. Cost: a dashboard that reads it loses a series. Rejected: (b) keep it, always 0, and freeze it; (c) keep it as deprecated and remove it in 1.0 as an announced exception to the freeze.

## Existing tests that change
| Test | Change and reason |
|---|---|
| `SourceCatalogTest` | `nameGrammar` asserts that bad names start: it becomes the refusal. `orderIsStable` uses `Zulu`: conforming name. `emptyNormalisedName` uses `---`: deleted, a legal name starts with a letter. |
| `CatalogPagingTest` | `longNamesFirst`, `allLong`, `batchExampleOne`, `batchExampleTwo`, `fittingEndIsNotExtended` use 70-character names: take the long label from a stub `ValueTokenSource` alias, as `CatalogQueriesTest.ShapedTokens` does. |
| `CatalogQueriesTest` | `nameCapCountsCodePoints` and `aBodyOverTheSchemaCapsIsRefused`: 64/65 through an alias. `aShapedRealNameIsRefused`: use `org-1234567a`, which conforms and still has a PPSN shape (run). |
| `LinkBuilderTest`, `LinkTargetsTest` | `aTargetNameOver64CharactersGetsNoLinkAndCountsAsOmitted` and `aNameOver64BytesIsListedAsIneligible`: deleted, such a source cannot exist. The multi-type cases still cover both outcomes. |
| `LabelsAndTargetingTest`, `ListSourcesToolTest`, `TargetSourcesToolTest` | The cap becomes 64. `longLegacyNameIsSelectable`: 67 characters becomes 64. `outputOverTheSchemaIsRefusedBeforeTheAudit`: names of 128 and 129 become aliases of 64 and 65. `schema`, `invalidArgumentsAreRejected`, `longLegacyLabelsAreAccepted`, `limitCountsCodePoints`: 128 becomes 64. |
| `JsonSourceStartupRefusalTest` | `digitFirstNameStillStarts`: now refused; two rows. |
| `CatalogConfigurationTest` | The fixture `Plain_Name` gets a conforming name (four tests); the WARN assertion goes. |
| `PrivacyMetricsTest`, `LinkKeysHealthTest` | The gauge's name and assertion go (OD-331-1). |

## Acceptance
- [ ] AC1 `SourceCatalog.build` refuses with a `StartupRefusalException`, code `INVALID_SOURCE_NAME`, a name of 65 characters, one with an upper-case letter, one with a leading digit and one with an underscore. It accepts one of 64 characters.
- [ ] AC2 Of two bad names the first in byte order is reported, whatever the registration order, and ahead of a duplicate name or a bad description. A 100-character name with a control character is shown as `StrictYaml.shown` shows it, in the message and in `where`, and the message says "at most 64 characters".
- [ ] AC3 A context with a hand-written adapter bean of such a name fails with `StartupRefusalException`, code `INVALID_SOURCE_NAME` and `where` the shown name, on a normal start and with `spring.main.lazy-initialization=true`.
- [ ] AC4 A `json-sources:` file with the source `9customers`, or one of 65 letters, fails with `StartupRefusalException`, that code and `where` the shown name, in a context without the starter.
- [ ] AC5 Every source label in the three schemas and in the `targetSources` items has `maxLength` 64, with no "64 from 0.9" comment. A label of 65 code points is refused as an argument and is never served; one of 64 is served and selected. The golden file differs only in those lines.
- [ ] AC6 No WARN line counts source names: its text ("serves them all the same") would be false. The gauge, its `Metric` constant and `nonconformingNameCount()` are gone from the code, `enums.txt` and `docs/operations.md`; the register's row says that it was removed in 0.9.0. The other catalog gauges are registered as before.
- [ ] AC7 The user pages in Owns state the refusal and the 64 cap and no longer speak of 0.8 or of a warning. The guide entry and its index row name all three places: `@DataPrismSource`, `DataSourceAdapter.sourceName()` and the `json-sources:` key. The register row is `shipped`, 0.9.0, for every route.
- [ ] AC8 Red first: the rows of AC1 to AC4 and the changed cap tests fail on the base. In a scratch copy each mutation fails a named test. M1: the check is only in `CatalogWiring` (AC1). M2: the bound is 65 (AC1). M3: the first bad name in registration order (AC2). M4: the check runs after the description checks (AC2). M5: the name is shown uncut (AC2). M6: `CatalogWiring` hands it to `catalogRefusal` (AC3). M7: the catalog is resolved inside the `catch` (AC3, lazy). M8: `MAX_SOURCE_CHARS` stays 128 (AC5). M9: `MAX_TARGET_LABEL_CODE_POINTS` stays 128 (AC5).
- [ ] AC9 The Outcome gives the CHANGELOG line for 281, the removal of the gauge included, and says what a rename changes (`catalog.md:807`): the configuration keys, the name in the audit, the alias, and links already issued.
- [ ] AC10 `./mvnw -B verify` passes.

## Checks
Counts were taken by running the classes at 8c0a2601. 126 = `SourceCatalogTest` 36 (35 - 1 + 2 for AC2) + `CatalogPagingTest` 17 + `CatalogQueriesTest` 25 + `LabelsAndTargetingTest` 14 + `LinkBuilderTest` 27 (28 - 1) + `LinkTargetsTest` 7 (8 - 1). 44 = 11 + 22 + 5 + 5 + 1, in the order of the command, all existing. 95 = 94 (70 at 8c0a2601 + 24 that 330 adds) - 1 replaced + 2 rows. 32 = `CatalogConfigurationTest` 25 (23 + 2 for AC3) + `LinkKeysHealthTest` 7.
- `catalog` test — AC1, AC2, AC5
  run: `./mvnw -B -pl data-prism-orchestration -am test -Dtest=SourceCatalogTest,CatalogPagingTest,CatalogQueriesTest,LabelsAndTargetingTest,LinkBuilderTest,LinkTargetsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*.xml`
  min-passing: 126  max-skipped: 0
- `label-cap` test — AC5
  run: `./mvnw -B -pl data-prism-mcp -am test -Dtest=TargetSourcesToolTest,ListSourcesToolTest,DescribeSourceToolTest,CatalogToolSchemaTest,ToolsListGoldenTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*.xml`
  min-passing: 44  max-skipped: 0
- `json-route` test — AC4
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=JsonSourceStartupRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*JsonSourceStartupRefusalTest.xml`
  min-passing: 118  max-skipped: 0
- `wiring` test — AC3, AC6
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=CatalogConfigurationTest,LinkKeysHealthTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*.xml`
  min-passing: 32  max-skipped: 0
- `docs-register-and-outcome` read — AC6, AC7, AC8, AC9
  how: the reviewer reads the pages, the guide entry and the register rows against the decisions, and the Outcome for the red run, M1 to M9 and the CHANGELOG line.
- `full-verify` command — AC10
  run: `./mvnw -B verify`

## Out of scope
- The two earlier checks named in Context, and any other connector main code.
- The length guards in `CatalogQueries`, `LinkTargets` and `LinkCodec`: they stay, because an alias from a custom `ValueTokenSource` can still be long.
- Mapping an old name to a new one (OD-C18 (d), rejected). `CHANGELOG.md` and `docs/migration-0.9.md` (281); the design documents, which record the decisions as made.

## Outcome
Verified at `ea5d6ac8c7f8d2ac5a353f15a51bf71d07e645ba` and merged into the record branch as `db21faf3` on 2026-12-23. `SourceCatalog.build`, which every route reaches, now refuses a source name outside `[a-z][a-z0-9-]{0,63}` with `INVALID_SOURCE_NAME`, the source labels are capped at 64, and the gauge is gone.

**Checks.** At `ea5d6ac8` the full verify passed: 6,406 tests, 0 failed, 3 skipped (two `AuditRetentionConfigurationTest` cases that need a case-insensitive filesystem, and the opt-in `LinkTimingSoakTest`). It ran in four parts, as for 332. The code review is clean and the acceptance check approved, both at `ea5d6ac8`. The branch was tested without 332's merge; the two share no file, and CI on the pull request tests them together.

**Red first (AC8)**, on base `12ba139` with the tests only (n-pxc4): `SourceCatalogTest` `nameGrammar`, `firstBadNameInByteOrder` and `badNameIsShownCut`; `JsonSourceStartupRefusalTest.nameOutsideTheGrammarIsRefused` (2 rows); the normal and lazy refusals in `CatalogConfigurationTest`; `CatalogQueriesTest` `nameCapCountsCodePoints` and `aBodyOverTheSchemaCapsIsRefused`; `TargetSourcesToolTest` `schema`, `invalidArgumentsAreRejected`, `limitCountsCodePoints` and `theLongestLabelIsAccepted`; `ListSourcesToolTest.outputOverTheSchema`; `ToolsListGoldenTest`; and `PrivacyMetricsTest.exactMetricNameSet`.

**Mutations**, in a scratch copy, each failed: M1 `nameGrammar` and two more in `SourceCatalogTest`; M2 `nameGrammar`; M3 and M4 `firstBadNameInByteOrder`; M5 `badNameIsShownCut` and `nameGrammar`; M6 the normal and lazy rows of `CatalogConfigurationTest`; M7 `a_lazy_start_refuses_a_name_outside_the_grammar_too`; M8 `nameCapCountsCodePoints` and `aBodyOverTheSchemaCapsIsRefused`; M9 four tests in `TargetSourcesToolTest` and `ToolsListGoldenTest`. Both fix rounds changed only `firstBadNameInByteOrder`. After the last one (n-8x6d), a case-insensitive order fails row 1, the first bad name in registration order (M3) fails row 2, the check inside the duplicate loop fails row 3, and the check after the description checks fails row 4 (with row 3 removed, since row 3 fails first).

**For 281's CHANGELOG (AC9).** "Breaking: a source name outside `[a-z][a-z0-9-]{0,63}` now refuses startup with `INVALID_SOURCE_NAME` on every route (`@DataPrismSource`, `DataSourceAdapter.sourceName()`, a `json-sources:` key), also on a lazy start; source labels in the tool schemas and `targetSources` entries are capped at 64 (was 128); the gauge `dataprism.catalog.source_names.nonconforming`, its `Metric` constant, `SourceCatalog.nonconformingNameCount()` and the startup WARN are removed."

**What a rename changes** (`docs/plan/design/catalog.md:807`): the configuration keys (`dataprism.sources.<name>` and the `json-sources:` key), the name in the audit (`sourceSystems` and the `<source>:` disposition keys, so older records no longer match), the alias, which is derived from the name, and links already issued, which stop resolving after the restart.

**Also for 281.** With the starter, a lazy start now raises the other catalog refusals at startup too (D3). A custom `ValueTokenSource` whose aliases have 65 to 128 code points worked in 0.8; `list_sources` now refuses when it is called, not at startup, and `targetSources` rejects such a label, while `get_entity_context` and `compare_entity_sources` put no cap on the label they use as a key (f-sa0k; read, not run).

**Findings.** f-82pg is closed: the register row is `shipped`. f-643c is moot, since those names are now refused. f-4x7a is fixed in the register's section 3.5 with this record.

**Follow-ups.** f-7kak, f-wfs0 and f-ty23 (P3), f-avye, f-q56j and f-5be0 (NOTE) are in `PLAN.md`. f-sa0k is in 281.
