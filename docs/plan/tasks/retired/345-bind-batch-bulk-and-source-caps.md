# 345 — Bind the batch, bulk and per-source cap settings, and refuse bad ones at startup

**Repo:** .
**Release:** 0.9.0
**Depends on:** 281, 339, 340, 341, 342, 343, 381, 404
**Start:** only from a `main` that has 281, and on which no other open task edits `DefaultContextOrchestrator`.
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
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/bulk/BulkRig.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/bulk/BulkFollowTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/bulk/BulkSettings.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/CollectionTruncationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/UnknownRawValuesTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/batch/EntityContextBatchLinksTest.java
- docs/configuration.md
- docs/migration-0.9.md
- CHANGELOG.md

## Goal
340, 341 and 343 run on built-in defaults. Give an operator the keys the design names, refuse bad values at startup with a stable code, and document each key in the commit that adds it, because the metadata and refusal-guide tests require that. Also stop cutting a source for a caller that may not call `follow`: it loses records that 0.8 returned.

## Context
Read at 0583141c (`main`, with 342 and 404) and 4d16ee28 (343). Find a place by its name.
- docs/plan/design/batch-and-bulk-follow.md: the tables "Batch size, ceiling and the refusal code", "Per-source caps" and "Bulk size and cost". Decided: OD-B8, OD-B11, OD-B13 to OD-B15.
- The values have a place already: the last two components of `RequestLimits` (340), `BatchSettings` with `ScopeSize` (341, `OrchestrationOptions.withBatch`) and `BulkSettings` (343, `withBulk`). `CatalogWiring.dataPrismOrchestrationOptions` builds the options. The eight-argument constructor of `RequestLimits` fills an unset cap as the contract asks, and its constants are private: build with it, and read the default from the result.
- They throw a plain `IllegalArgumentException` that names no property. The properties classes check first, in the shape of `LimitsProperties.toRequestLimits` and `PagingProperties`: a bad value names the property, never the value. The design refuses a batch size that is no whole number with the code, so bind the sizes as text, as `PagingProperties` does.
- `scope-sizes` is a list of texts, not a map: the first pattern that matches wins, and 404 checks no map. Split an entry at its last `=`. `ScopeSize` checks the pattern, with the grammar of `real-names-scopes`.

**Tools and capabilities by name.** Every place below is stale since 341 and 342, or becomes so with 343 and 344.

| Place | Gains |
|---|---|
| `OVERSIGHT_TOOLS` in the validator, the text of its refusal, the hint of `UNKNOWN_OVERSIGHT_TOOL` and its two rows in `docs/configuration.md` | `get_entity_contexts`, `follow_bulk` |
| `LINK_ISSUING_TOOLS`, the text under `dataprism.links`, and the two rows of `FOLLOW_NOT_APPROVAL_GATED` | `get_entity_contexts`. Not `follow_bulk`: it returns only links that it was given. The refusal text, the hint and the rows also name the second case of AC5 and the tool to add |
| The hint of `UNKNOWN_CAPABILITY` and its row | `GET_ENTITY_CONTEXTS`, `FOLLOW_BULK` |

- `OversightConfigurationTest.accepts_every_tool_...` lists the tools too. The names are plain texts, so this task does not wait for 344. The roles for AC5 are those of the effective `SecurityPolicy` bean, which an application may replace: ask it where `CatalogWiring.checkRoleSources` does, not only the properties.

**Empty and dropped settings (381, 404).**
- `EmptySettingRefusalTest` fails for a bound key of a type that the binder empties to null (`Duration`, `DataSize`, a boxed number) until it is in `EmptySettings.CODES` or in the test's exceptions with a reason. Put each such key in the table, with its own code, and in the table "Empty settings" of `docs/configuration.md`. A key bound as text or as an `int` refuses an empty value by itself: show it.
- `EmptySettings.lists()` walks the bound classes, so a gap in `DATAPRISM_BATCH_SCOPE_SIZES_<n>` refuses with `INVALID_CONFIG_SHAPE` with no edit. `dashedLists` in the test counts seven such lists; it becomes eight (OD-345-4).

**The approval warning (281).** `docs/migration-0.9.md`, under the new tools and capabilities, and the two entries for `get_entity_contexts` and `follow_bulk` under Added in `CHANGELOG.md` say that neither tool can be listed in `approval-required-tools` yet, and that a role whose reads need an approval must not get their capability. This task makes both listable, so it corrects those sentences, and only those: an approval on `get_entity_context` or `follow` still does not cover the new tools, so list them too. Change nothing else in the two files.

**Merged since this brief was read.** 405 gave `DefaultContextOrchestrator` one method that collects raw values, `prohibitedBy`: leave it alone. 344 serves `follow_bulk`.

**Documents.** `ConfigurationMetadataDocumentedTest` wants one row per key, `RefusalGuideCoverageTest` a hint and an index row per startup code. 281 rewrites the tables of `docs/configuration.md` first: insert rows in the form it leaves. The paragraph under `dataprism.limits` that says the per-source caps "cannot be configured yet" goes. The row of `dataprism.batch.deadline` says that it does not bound the final scan of the batch (f-cr6r).

**For OD-345-1**, in `DefaultContextOrchestrator`:
- `shaperFor` picks what happens to an over-large source: whole for a comparison, `CollectionPages.limit` at the whole-call caps while `pages` is null (links off), else `pages.cut` at the per-source caps from `caps`. The single call and each batch item share it. `issueLinks` builds `_links` and decides no cut. `cutUnsealed` and `sourceCaps` serve `follow` and `follow_bulk`: leave them.
- `InvestigationContext.capabilities` is what all roles of the caller grant together, so `caller.has(Capability.FOLLOW)` answers the question. No new parameter or option is needed.
- `FOLLOW` can be missing only because no role of the caller grants it. The auto-configuration registers `follow` and sets `pages` from the same `dataprism.links.enabled`. An approval is bound to the capabilities, so one given with `FOLLOW` does not cover the call without it.
- `CollectionTruncationTest.Rig.caller()` holds no `FOLLOW` and serves the page, leak and batch link tests too. Give it `FOLLOW` there, once. The orchestrator tests of AC2 need a caller with `FOLLOW` for the per-source keys. `BulkRig` has a caller of its own and does not change.

## OD-345-1 (decided (a), owner, 2026-12-29): the per-source caps for a caller without `FOLLOW`
With links on, 340 cuts a source at 60 records and seals a link to the next page. A caller whose role lacks `FOLLOW` cannot open that link, and loses records that 0.8 returned. So such a caller gets no per-source cut: only the whole-call limits (`max-records`, `max-response-size`) apply, as while links are off. Rejected (b): leave it, and document that a role needs `FOLLOW` to read on. In 0.8 one source that alone passed a whole-call limit refused the call. Since 340 (OD-B18) it is refused alone while links are off, and here too. It is never cut at those limits, because that cut would again need a link.

**Not covered (decided (a), owner, 2026-12-29: leave it and document it, AC8):** a caller that holds `FOLLOW` from a role that does not name the source. `follow` checks the source under its own grant, so the page link is `LINK_INVALID` and the records past the cut are lost to this caller too. The orchestrator cannot see it: the context holds only the grant of the called tool. Rejected (b), to close it in code: it needs the grant of `follow` in `AuthorizationDecision` (a frozen signature), `InvestigationContext` and the approval binding.

## Decided before the start (2026-12-29: OD-345-2 and OD-345-3 by the orchestrator, and the owner may still change them; OD-345-4 by the owner)
- **OD-345-2, decided (a): a deadline that nobody set.** A 0.8 configuration with a `per-source-timeout` above 30 seconds would stop starting, because the two unset deadlines are `PT30S`. (a) Recommended: an unset deadline is `PT30S`, or `per-source-timeout` if that is longer, as the unset caps follow theirs. (b) As the table stands, with a migration line. AC4 is about the caps and does not name this case.
- **OD-345-3, decided (a): `follow` gated and `follow_bulk` not.** AC5 looks at the issuing tools only. With `follow` alone on the list, a role with `FOLLOW_BULK` still reads the same targets without an approval, and gets their statuses. (a) Recommended: refuse this too, with the same code, since a later release could not start to. (b) Leave it, and document it.
- **OD-345-4, decided (a) by the owner, 2026-12-29: AC12 and the count of lists.** AC12 allows no edit of an existing assertion, and `dashedLists` must go from seven to eight. That number is the one exception. Rejected (b), none: then `scope-sizes` could not be a list.
- **OD-345-5, decided by the orchestrator, 2026-12-30: one more test file.** `UnknownRawValuesTest` came with 405, after this brief was read. Its caller holds no capability, so by OD-345-1 its page-link cases get no cut and no link. The caller gets `FOLLOW` there, as in `CollectionTruncationTest.Rig`. No assertion changes, so AC12 stands as written.
- **From the outside review of PR 352 (P3), both in this task because it edits the class and documents the setting.** 352-1: a one-to-many link whose later key fails with an unexpected exception counts one `REFUSED` too few, and the number depends on the order of the keys; count the key that was being read. 352-2: the Javadoc of `BulkSettings` says that the deadline only bounds the starts, but it ends running reads too, as in `BatchSettings`.

## Contract
| Key | Default | Refused |
|---|---|---|
| `dataprism.limits.max-records-per-source` | 60, or `max-records` if that is smaller | set below 2 (with 1, every next page is refused: f-damw); set above `max-records`. A default taken from a `max-records` of 1 still starts |
| `dataprism.limits.max-source-response-size` | 64KB, or `max-response-size` if that is smaller | not positive; set above `max-response-size` |
| `dataprism.batch.default-size` | 16 | not a whole number; not positive; above the ceiling, also when only the ceiling is set |
| `dataprism.batch.ceiling` | 64 | not a whole number; not positive |
| `dataprism.batch.scope-sizes` | empty | an entry that is not `<scope pattern>=<size>`; a size not positive or above the ceiling |
| `dataprism.batch.max-response-size` | `dataprism.limits.max-response-size` | below that key; more bytes than an `int` holds |
| `dataprism.batch.deadline` | PT30S | below `per-source-timeout` |
| `dataprism.bulk.max-links` | 100 | not positive |
| `dataprism.bulk.max-exception-links` | 20, or `max-links` if that is smaller | not positive; set above `max-links` |
| `dataprism.bulk.deadline` | PT30S | below `per-source-timeout` |

Codes: `INVALID_REQUEST_LIMITS` (existing), `INVALID_BATCH_SETTING`, `INVALID_BULK_SETTING`. An unset per-source cap follows a smaller whole-call cap, so that a 0.8 configuration with `max-records: 50` still starts.

What happens to one source while links are on (OD-345-1):

| Call | Caller with `FOLLOW` | Caller without it |
|---|---|---|
| `get_entity_context`, and each item of `get_entity_contexts` | over a per-source cap: cut and marked, as 340 built it | the per-source caps do not apply; over a whole-call cap by itself: `REFUSED` alone with `TOO_MANY_RECORDS` or `RESPONSE_TOO_LARGE`; never cut |
| `compare_entity_sources` | never cut | the same |
| `follow`, every form | unchanged | not reached: the tool needs `FOLLOW` |
| `follow_bulk` | unchanged | unchanged: it returns no record, and its status is what a single `follow` reports (343) |

- The rule sits in `shaperFor` only, not in `caps`. `FOLLOW_BULK` does not stand in for `FOLLOW`: `follow_bulk` takes no page link.
- `_links` stay as they are: a caller without `FOLLOW` still gets them. It is not the same fault, because no record is left out for them. That they show how sources relate is an older open item in `PLAN.md` (archive:314).

## Acceptance
- [ ] AC1 With nothing set, the context starts and the three operations run with the defaults of the table.
- [ ] AC2 Each key reaches the running behaviour: a changed value changes the answer of the orchestrator bean, not only a getter.
- [ ] AC3 Each refusal in the table has a test at the boundary: the last good value starts, the next one refuses with its code. The text names the property and not the value. Each key that is set but empty refuses with its code, `scope-sizes` apart; a blank entry of `scope-sizes` refuses, and so does a gap in its variables.
- [ ] AC4 A 0.8 configuration with `max-records` 50 or `max-response-size` 32KB, and no per-source key, starts once its roles have `role-sources` (354).
- [ ] AC5 Both new tools can be listed in `approval-required-tools`. With links on, an approval-gated `get_entity_contexts` without `follow` refuses with `FOLLOW_NOT_APPROVAL_GATED`. So does a gated issuing tool when a role holds `FOLLOW_BULK` and `follow_bulk` is not gated: the bulk would reach the same targets without an approval. It holds for the roles of an application's own `SecurityPolicy` too.
- [ ] AC6 Two contexts that share a cluster budget cannot together pass the scope total with batches run at the same time.
- [ ] AC7 The frozen property list gains exactly the ten keys, and the lines of the two sections that hold them. `codes.txt` gains exactly the two startup codes. No bean is added, removed or reclassified.
- [ ] AC8 `docs/configuration.md` has a row for each key and an index row for each code. It says that the per-source caps cut only while links are on and only for a caller that holds `FOLLOW`, that a role that grants `FOLLOW` must also name the source for its next page to open, that 0.8's whole-call refusal of one over-large source became a refusal of that source alone, and how `scope-sizes` picks its entry. The approval warning on the migration page and in the changelog is true again.
- [ ] AC9 `./mvnw -B verify` passes.
- [ ] AC10 With links on, `get_entity_context` returns a source over `max-records-per-source`, and one over `max-source-response-size`, whole to a caller without `FOLLOW`: every record, in the source's order, and no `_truncated`. The same source is cut for a caller with `FOLLOW`. A caller with `FOLLOW_BULK` and not `FOLLOW` gets it whole.
- [ ] AC11 For a caller without `FOLLOW`, a source at exactly `max-records` or `max-response-size` by itself is not refused by its own size, and one record or one byte more makes it `REFUSED` alone with `TOO_MANY_RECORDS` or `RESPONSE_TOO_LARGE`, while the other sources answer. If it is the only source that answered, the call is refused with that code. Sources that pass a whole-call cap only together refuse the call.
- [ ] AC12 AC10 and the refusal alone of AC11 hold for an item of a batch whose caller has `GET_ENTITY_CONTEXTS` and not `FOLLOW`. `compare_entity_sources` answers the same with and without `FOLLOW`. No assertion of an existing test is edited, except that the count in `dashedLists` of `EmptySettingRefusalTest` goes from seven to eight (OD-345-4); `CollectionPageFollowTest` and `CollectionPageLeakTest` are not in the diff.
- [ ] AC13 For sources within the per-source caps, a caller without `FOLLOW` gets the same `_links` as one with it: the same `rel`, `target` and `field`, in the same order.
- [ ] AC14 Audit and metrics agree with what left. For a source returned whole over a per-source cap, the event is `ALLOW` with the source `ANSWERED` and no `<source>:<refused>`, and `dataprism.links.issued` rises by exactly the number of `_links` in the response. For a source refused alone, the event has `<source>:<refused>` = `REFUSED:<code>` and no other disposition of it, `dataprism.privacy.source.withheld` rises by one, and no link of it is counted.
- [ ] AC15 In a scratch copy each mutation fails a named test: cut whoever asks; cut only for a caller without `FOLLOW`; ask for `FOLLOW_BULK` instead; refuse at the per-source caps instead of the whole-call ones; no limit at all for a caller without `FOLLOW`; no `_links` for a caller without `FOLLOW`.
- [ ] AC16 (352-1, 352-2) With three resolved keys, all read, the last or the first of which breaks the scrubber, the target counts `REFUSED` 3, in both orders. The Javadoc of `BulkSettings` says that the deadline bounds the whole call, reads included.

## Checks
The counts for existing classes start from their tests at 0583141c: 34, 5, 23 and 4 (`LinksConfigurationTest`, `SharedReadBudgetTest`, `CollectionTruncationTest`, `EntityContextBatchLinksTest`).
- `settings` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=BatchAndBulkConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*BatchAndBulkConfigurationTest.xml`
  min-passing: 24  max-skipped: 0
- `empty` test — AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=EmptySettingRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*EmptySettingRefusalTest.xml`
  min-passing: 200  max-skipped: 0
- `gating` test — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=LinksConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*LinksConfigurationTest.xml`
  min-passing: 37  max-skipped: 0
- `shared-budget` test — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=SharedReadBudgetTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*SharedReadBudgetTest.xml`
  min-passing: 6  max-skipped: 0
- `caller` test — AC10, AC11, AC12, AC13, AC14 (10 new ones)
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=CollectionTruncationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*CollectionTruncationTest.xml`
  min-passing: 33  max-skipped: 0
- `caller-batch` test — AC12 (2 new ones)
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
- `docs/tools.md`, and the migration notes and changelog lines of this task's own keys: 349, from the lines in this Outcome. The one exception is the approval warning, below.

## Outcome

Landed 2026-12-30, verified at `27b4973d` with every declared check and the whole verify at that commit. All 16 criteria are met. After the implementer's notes (written at `8f5a8a03`) the branch took `main` with 386 and gave the caller of `UnknownRawValuesTest` the capability `FOLLOW` (OD-345-5), which met AC9.

The ten keys are bound and refused at startup, a caller without `FOLLOW` gets no per-source cut, the new tools can be listed in `approval-required-tools`, and 352-1 and 352-2 are fixed.

**Limits.**
- All ten keys are bound as text, so every bad spelling refuses with a code and no value, and no `EmptySettings` entry was needed. Numbers are read by `Integer.parseInt` after `strip`, as paging does, so `+5`, `007` and non-ASCII digits are accepted.
- A deadline above 365 days counts as 365 days.
- A broken read counts every reserved key as `REFUSED`, so that AC16 holds in both orders; the audit event still lists only the keys read.
- A scalar key spelt two ways in the environment follows Spring, where one wins, as for every existing key. Lists refuse.
- AC6 uses two members joined over loopback.
- The follow-ups are in `PLAN.md`, "345 follow-ups".

**Mutations** (scratch copy, one at a time).
- AC15: cut whoever asks, cut only without `FOLLOW`, ask `FOLLOW_BULK`, and refuse at the per-source caps each fail `CollectionTruncationTest.aCallerWithoutFollowGetsASourceOverTheRecordCapWholeAndOneWithFollowGetsItCut`. No limit fails `withoutFollowTheOnlySourceThatAnsweredOverTheCapRefusesTheCallWithItsCode`. No links without `FOLLOW` fails `aSourceReturnedWholeOverThePerSourceCapIsAuditedAsAnsweredAndItsLinksAreCounted`.
- 352-1: four mutations, killed by `BulkFollowTest`, with one test added for two survivors.
- Settings: 27 boundary, default, clamp and wiring mutations, each killed in `BatchAndBulkConfigurationTest`. Gating: 9, each killed in `LinksConfigurationTest`. One survivor was unreachable and its condition was removed.

**For 349, changelog.** Added: `dataprism.batch.default-size`, `.ceiling`, `.scope-sizes`, `.max-response-size`, `.deadline`, `dataprism.bulk.max-links`, `.max-exception-links`, `.deadline`, `dataprism.limits.max-records-per-source` and `.max-source-response-size`, with the startup codes `INVALID_BATCH_SETTING` and `INVALID_BULK_SETTING`. Changed: while links are on, a caller without `FOLLOW` gets no per-source cut, only the whole-call limits; `get_entity_contexts` and `follow_bulk` can be listed in `approval-required-tools`.

**For 349, migration.** With links on, listing `get_entity_contexts` needs `follow` listed. Where a role has `FOLLOW_BULK` and `follow` is listed, list `follow_bulk` too, or startup refuses with `FOLLOW_NOT_APPROVAL_GATED`. A role that grants `FOLLOW` must also name the source for its next page to open.
