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
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/OversightConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/LinksConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/SharedReadBudgetTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/io/github/aindriub/dataprism/spring/boot/frozen-property-names.txt
- data-prism-spring-boot-autoconfigure/src/test/resources/configuration-metadata-gaps.txt
- data-prism-architecture/src/test/resources/freeze/codes.txt
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/CollectionTruncationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/batch/EntityContextBatchLinksTest.java
- docs/configuration.md

## Goal
340, 341 and 343 run on built-in defaults. Give an operator the keys the design names, refuse bad values at startup with a stable code, and document each key in the commit that adds it, because the metadata and refusal-guide tests require that. Also stop cutting a source for a caller that may not call `follow`: it loses records that 0.8 returned.

## Context
Line numbers are at 8427d32d.
- `OVERSIGHT_TOOLS` in `DataPrismPropertiesValidator` must gain `get_entity_contexts` (342) and `follow_bulk` (344), or neither can be approval-gated and AC5 cannot be tested. The hint and the row of `UNKNOWN_CAPABILITY` must gain `GET_ENTITY_CONTEXTS` and `FOLLOW_BULK`; both are stale since 341.
- 381 refuses a setting that is present but empty, and `EmptySettingRefusalTest` fails for a bound key that is neither in its table (`EmptySettings`) nor in its list of exceptions with a reason. Place each new key there.
- docs/plan/design/batch-and-bulk-follow.md: the tables "Batch size, ceiling and the refusal code", "Per-source caps" and "Bulk size and cost". Decided: OD-B8, OD-B11, OD-B13 to OD-B15.
- `LimitsProperties.toRequestLimits` and `PagingProperties` are the shapes to follow: a bad value names the property, never the value.
- `CatalogWiring.dataPrismOrchestrationOptions` (:158 onward) builds the options that carry both settings values.
- `DataPrismPropertiesValidator.LINK_ISSUING_TOOLS` lists the tools that force `follow` to be approval-gated. `get_entity_contexts` issues links too.
- `ConfigurationMetadataDocumentedTest` wants one row per key in `docs/configuration.md`. `RefusalGuideCoverageTest` wants a hint and an index row per startup code.
- 281 rewrites the tables of `docs/configuration.md` first. Insert rows in the form it leaves.

For OD-345-1, line numbers at 4bf4cd00:
- `DefaultContextOrchestrator.fetchAndScrub` (:661) picks what happens to an over-large source: whole for a comparison, `CollectionPages.limit` at the whole-call caps while `pages` is null (links off), else `pages.cut` at the per-source caps from `caps` (:541). 341 moves this choice into `shaperFor`, which the single call and each batch item share. `issueLinks` (:437) builds `_links` and decides no cut.
- `InvestigationContext.capabilities` is what all roles of the caller grant together, so `caller.has(Capability.FOLLOW)` answers the question. No new parameter or option is needed.
- `FOLLOW` can be missing only because no role of the caller grants it. No setting ties a capability to a scope. The auto-configuration registers `follow` and sets `pages` from the same `dataprism.links.enabled`, so an unregistered `follow` means that nothing is cut.
- An approval is bound to the capabilities (`ToolCalls.binding`), so one given with `FOLLOW` does not cover the call without it.
- `CollectionTruncationTest.Rig.caller()` holds no `FOLLOW` and serves the page, leak and batch link tests too. Give it `FOLLOW` there, once. The orchestrator tests of AC2 need a caller with `FOLLOW` for the per-source keys.

## OD-345-1 (decided (a), owner, 2026-12-29): the per-source caps for a caller without `FOLLOW`
With links on, 340 cuts a source at 60 records and seals a link to the next page. A caller whose role lacks `FOLLOW` cannot open that link, and loses records that 0.8 returned.
- **(a), chosen:** such a caller gets no per-source cut. Only the whole-call limits (`max-records`, `max-response-size`) apply, as while links are off.
- **(b):** leave it, and document that a role needs `FOLLOW` to read on.

"As in 0.8" is about the records, not about the refusal. In 0.8 one source that alone passed a whole-call limit refused the call. Since 340 (OD-B18, its AC8) it is refused alone while links are off, and that is the behaviour here too. It is never cut at the whole-call limits, because that cut would again need a link.

**Not covered (decided (a), owner, 2026-12-29: leave it and document it, AC8):** a caller that holds `FOLLOW` from a role that does not name the source. `follow` checks the source under its own grant, so the page link is `LINK_INVALID` and the records past the cut are lost to this caller too. The orchestrator cannot see it: the context holds only the grant of the called tool. Section 4 of the per-source authorisation spec accepts the refused link. Rejected (b), to close it in code: `AuthorizationDecision` (a frozen signature), `InvestigationContext` and the approval binding would need the grant of `follow` as well, and that interface freezes at 0.9.0.

## Contract
| Key | Default | Refused |
|---|---|---|
| `dataprism.limits.max-records-per-source` | 60, or `max-records` if that is smaller | set below 2 (with 1, every next page is refused: f-damw); set above `max-records`. A default taken from a `max-records` of 1 still starts |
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

What happens to one source while links are on (OD-345-1):

| Call | Caller with `FOLLOW` | Caller without it |
|---|---|---|
| `get_entity_context`, and each item of `get_entity_contexts` | over a per-source cap: cut and marked, as 340 built it | the per-source caps do not apply; over a whole-call cap by itself: `REFUSED` alone with `TOO_MANY_RECORDS` or `RESPONSE_TOO_LARGE`; never cut |
| `compare_entity_sources` | never cut | the same |
| `follow`, direct, translated or a page | unchanged | not reached: the tool needs `FOLLOW` |
| `follow_bulk` | unchanged | unchanged: it returns no record, and its status is what a single `follow` reports (343) |

- The rule sits in `shaperFor` only, not in `caps`, which `follow` and `follow_bulk` use as well.
- `FOLLOW_BULK` does not stand in for `FOLLOW`: `follow_bulk` takes no page link.
- `_links` stay as they are: a caller without `FOLLOW` still gets them. It is not the same fault, because no record is left out for them. That they show how sources relate is an older open item in `PLAN.md` (archive:314).

## Acceptance
- [ ] AC1 With nothing set, the context starts and the three operations run with the defaults of the table.
- [ ] AC2 Each key reaches the running behaviour: a changed value changes the answer of the orchestrator bean, not only a getter.
- [ ] AC3 Each refusal in the table has a test at the boundary: the last good value starts, the next one refuses with its code. The text names the property and not the value.
- [ ] AC4 A 0.8 configuration with `max-records` 50 or `max-response-size` 32KB, and no per-source key, starts once its roles have `role-sources` (354).
- [ ] AC5 With links on, an approval-gated `get_entity_contexts` without `follow` refuses with `FOLLOW_NOT_APPROVAL_GATED`. So does a gated issuing tool when a role holds `FOLLOW_BULK` and `follow_bulk` is not gated: the bulk would reach the same targets without an approval.
- [ ] AC6 Two contexts that share a cluster budget cannot together pass the scope total with batches run at the same time.
- [ ] AC7 The frozen property list gains exactly the ten keys. `codes.txt` gains exactly the two startup codes. No bean is added, removed or reclassified.
- [ ] AC8 `docs/configuration.md` has a row for each key and an index row for each code. It says that the per-source caps cut only while links are on and only for a caller that holds `FOLLOW`, that a role that grants `FOLLOW` must also name the source for its next page to open, that 0.8's whole-call refusal of one over-large source became a refusal of that source alone, and how `scope-sizes` picks its entry.
- [ ] AC9 `./mvnw -B verify` passes.
- [ ] AC10 With links on, `get_entity_context` returns a source over `max-records-per-source`, and one over `max-source-response-size`, whole to a caller without `FOLLOW`: every record, in the source's order, and no `_truncated`. The same source is cut for a caller with `FOLLOW`. A caller with `FOLLOW_BULK` and not `FOLLOW` gets it whole.
- [ ] AC11 For a caller without `FOLLOW`, a source at exactly `max-records` or `max-response-size` by itself is not refused by its own size, and one record or one byte more makes it `REFUSED` alone with `TOO_MANY_RECORDS` or `RESPONSE_TOO_LARGE`, while the other sources answer. If it is the only source that answered, the call is refused with that code. Sources that pass a whole-call cap only together refuse the call.
- [ ] AC12 AC10 and the refusal alone of AC11 hold for an item of a batch whose caller has `GET_ENTITY_CONTEXTS` and not `FOLLOW`. `compare_entity_sources` answers the same with and without `FOLLOW`. No assertion of an existing test is edited; `CollectionPageFollowTest` and `CollectionPageLeakTest` are not in the diff.
- [ ] AC13 For sources within the per-source caps, a caller without `FOLLOW` gets the same `_links` as one with it: the same `rel`, `target` and `field`, in the same order.
- [ ] AC14 Audit and metrics agree with what left. For a source returned whole over a per-source cap, the event is `ALLOW` with the source `ANSWERED` and no `<source>:<refused>`, and `dataprism.links.issued` rises by exactly the number of `_links` in the response. For a source refused alone, the event has `<source>:<refused>` = `REFUSED:<code>` and no other disposition of it, `dataprism.privacy.source.withheld` rises by one, and no link of it is counted.
- [ ] AC15 In a scratch copy each mutation fails a named test: cut whoever asks; cut only for a caller without `FOLLOW`; ask for `FOLLOW_BULK` instead; refuse at the per-source caps instead of the whole-call ones; no limit at all for a caller without `FOLLOW`; no `_links` for a caller without `FOLLOW`.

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
- `caller` test — AC10, AC11, AC12, AC13, AC14 (23 tests at 4bf4cd00 and 10 new ones)
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=CollectionTruncationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*CollectionTruncationTest.xml`
  min-passing: 33  max-skipped: 0
- `caller-batch` test — AC12 (4 tests on the branch of 341 at ac52ef90 and 2 new ones)
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=EntityContextBatchLinksTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*EntityContextBatchLinksTest.xml`
  min-passing: 6  max-skipped: 0
- `mutations` read — AC12, AC15
  how: the Outcome names the failing test of each mutation; the diff edits no existing assertion and neither of the two page classes.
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
- `_links` for a caller without `FOLLOW`, and a caller whose `FOLLOW` role does not name the source: both unchanged (OD-345-1).
- A default role that grants a new capability. Keys for per-source authorisation or audit-entry size: designed separately.
- `docs/tools.md`, the migration notes and the changelog: 349.
