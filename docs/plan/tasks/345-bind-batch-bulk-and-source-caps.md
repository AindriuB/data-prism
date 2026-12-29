# 345 — Bind the batch, bulk and per-source cap settings, and refuse bad ones at startup

**Repo:** .
**Release:** 0.9.0
**Depends on:** 281, 339, 340, 341, 343, 381, 404
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/EmptySettings.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/EmptySettingRefusalTest.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/BatchProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/BulkProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/LimitsProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/DataPrismProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/CatalogWiring.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismPropertiesValidator.java
- data-prism-spring-boot-autoconfigure/src/main/resources/META-INF/additional-spring-configuration-metadata.json
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/BatchAndBulkConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/LimitsConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/LinksConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/SharedReadBudgetTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/io/github/aindriub/dataprism/spring/boot/frozen-property-names.txt
- data-prism-spring-boot-autoconfigure/src/test/resources/configuration-metadata-gaps.txt
- data-prism-architecture/src/test/resources/freeze/codes.txt
- docs/configuration.md

## Goal
340, 341 and 343 run on built-in defaults. Give an operator the keys the design names, refuse bad values at startup with a stable code, and document each key in the commit that adds it, because the metadata and refusal-guide tests require that.

## Context
Line numbers are at 8427d32d.
- 381 refuses a setting that is present but empty, and `EmptySettingRefusalTest` fails for a bound key that is neither in its table (`EmptySettings`) nor in its list of exceptions with a reason. Place each new key there.
- docs/plan/design/batch-and-bulk-follow.md: the tables "Batch size, ceiling and the refusal code", "Per-source caps" and "Bulk size and cost". Decided: OD-B8, OD-B11, OD-B13 to OD-B15.
- `LimitsProperties.toRequestLimits` and `PagingProperties` are the shapes to follow: a bad value names the property, never the value.
- `CatalogWiring.dataPrismOrchestrationOptions` (:158 onward) builds the options that carry both settings values.
- `DataPrismPropertiesValidator.LINK_ISSUING_TOOLS` lists the tools that force `follow` to be approval-gated. `get_entity_contexts` issues links too.
- `ConfigurationMetadataDocumentedTest` wants one row per key in `docs/configuration.md`. `RefusalGuideCoverageTest` wants a hint and an index row per startup code.
- 281 rewrites the tables of `docs/configuration.md` first. Insert rows in the form it leaves.

## Contract
| Key | Default | Refused |
|---|---|---|
| `dataprism.limits.max-records-per-source` | 60, or `max-records` if that is smaller | not positive; set above `max-records` |
| `dataprism.limits.max-source-response-size` | 64KB, or `max-response-size` if that is smaller | not positive; set above `max-response-size` |
| `dataprism.batch.default-size` | 16 | not positive; above the ceiling |
| `dataprism.batch.ceiling` | 64 | not positive |
| `dataprism.batch.scope-sizes` | empty | an entry that is not `<scope pattern>=<size>`; a size not positive or above the ceiling |
| `dataprism.batch.max-response-size` | `dataprism.limits.max-response-size` | below that key |
| `dataprism.batch.deadline` | PT30S | below `per-source-timeout` |
| `dataprism.bulk.max-links` | 100 | not positive |
| `dataprism.bulk.max-exception-links` | 20, or `max-links` if that is smaller | not positive; set above `max-links` |
| `dataprism.bulk.deadline` | PT30S | below `per-source-timeout` |

Codes: `INVALID_REQUEST_LIMITS` (existing), `INVALID_BATCH_SETTING`, `INVALID_BULK_SETTING`. An unset per-source cap follows a smaller whole-call cap so that a 0.8 configuration with `max-records: 50` still starts; the design refuses a per-source cap above the whole-call one and does not consider this case.

## Acceptance
- [ ] AC1 With nothing set, the context starts and the three operations run with the defaults of the table.
- [ ] AC2 Each key reaches the running behaviour: a changed value changes the answer of the orchestrator bean, not only a getter.
- [ ] AC3 Each refusal in the table has a test at the boundary: the last good value starts, the next one refuses with its code. The text names the property and not the value.
- [ ] AC4 A 0.8 configuration with `max-records` 50 or `max-response-size` 32KB, and no per-source key, starts once its roles have `role-sources` (354).
- [ ] AC5 With links on, an approval-gated `get_entity_contexts` without `follow` refuses with `FOLLOW_NOT_APPROVAL_GATED`. So does a gated issuing tool when a role holds `FOLLOW_BULK` and `follow_bulk` is not gated: the bulk would reach the same targets without an approval.
- [ ] AC6 Two contexts that share a cluster budget cannot together pass the scope total with batches run at the same time.
- [ ] AC7 The frozen property list gains exactly the ten keys. `codes.txt` gains exactly the two startup codes. No bean is added, removed or reclassified.
- [ ] AC8 `docs/configuration.md` has a row for each key and an index row for each code. It says that the per-source caps cut only while links are on, that 0.8's whole-call refusal of one over-large source became a refusal of that source alone, and how `scope-sizes` picks its entry.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
The counts for existing classes start from their test methods at 8427d32d, or from the task that adds the class.
- `settings` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=BatchAndBulkConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*BatchAndBulkConfigurationTest.xml`
  min-passing: 24  max-skipped: 0
- `gating` test — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=LinksConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*LinksConfigurationTest.xml`
  min-passing: 37  max-skipped: 0
- `shared-budget` test — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=SharedReadBudgetTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*SharedReadBudgetTest.xml`
  min-passing: 6  max-skipped: 0
- `docs` read — AC7, AC8
  how: the two lists and the page hold what the criteria name; the bean inventory files are not in the diff.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- `SharedReadBudgetTest` starts Hazelcast members: run no other Hazelcast build at the same time.

## Out of scope
- `dataprism.bulk.max-group-elements`: 348 adds it with the feature, so that no key exists without an effect.
- A default role that grants a new capability. Keys for per-source authorisation or audit-entry size: designed separately.
- `docs/tools.md`, the migration notes and the changelog: 349.
