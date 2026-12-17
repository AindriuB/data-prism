# 275 — Key configured JSON source fields by restricted JSONPath

**Repo:** `.`
**Release:** 0.9.0 (changes the `json-sources:` grammar; must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 273 and 274 have merged
**Depends on:** 274 (the parser, path set and walker), 273 (both edit `freeze/codes.txt` and the contract register), 249 (configured-source descriptions, chainable fields and several files), 251 (link issuance from chainable fields), 290 and 271 (PR #161: the source-model rule and the descriptor map; 249 depends on 271. 290 replaces the retired 270 on 2026-10-27 and depends on 288; configured JSON trees pass through 288's walker unchanged, so this is an ordering edge only)
**Wave:** 16 (0.9 starter onboarding; filed 2026-10-23 from `docs/plan/specs/2026-10-23-starter-onboarding.md`)
**Decisions:** OD-275-1 was decided (a) by the owner, 2026-12-15 (below). The grammar itself, and "JSONPath only, no nested-YAML alternative", are owner decisions already made in the spec, section 2. Two more owner decisions are below: objects inside arrays of arrays (2026-12-16) and the depth limit (2026-12-17).
**Notes:** read `rig note list 275-key-json-fields-by-jsonpath` before starting. n-yet0 corrects the shape criterion below (root-leaf REMOVE exemption). n-n342, n-29zx and n-k2p1 carry 274's walker follow-ups (nested-array rescans, a location string per scalar, keep the default Jackson nesting limit). n-83gw names the two configured keys in the duplicate-path refusal, accepts a null where a path descends, and says to reclassify any 274 enum 275 exposes. 274's `JsonPath.parse(null)` throws (f-z39b): guard a null key before parsing. The current round fixes f-axbz (the depth rule below) and f-tpmj (the deeper-response test, in Acceptance).
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSources.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSource.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonFieldMetadataResolver.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonScrubbingEngine.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonNestedCatalogueSlots.java *(rewritten, renamed or removed as the design needs)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonNestedCatalogueTokens.java *(rewritten, renamed or removed as the design needs)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonNestedLeafShapeGuard.java *(rewritten, renamed or removed as the design needs)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonDataSourceAdapter.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonPayload.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/jsonpath/** *(fixes found while wiring; the Outcome names each)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonPath*.java *(new, if the design needs classes outside `jsonpath`)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonDataSourceAdapterHttpTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonDispositionsTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonNestedCatalogueOrdinalDeterminismTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonNestedCatalogueScrubbingTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonNestedCatalogueTokensTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourceEndToEndTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesLimitsTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesPatternValidatorTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSpecialCategoryTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonUndeclaredKeyRefusalTest.java *(existing; changed only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonDescriptionTest.java *(249's; added cases, and changes only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonChainableTest.java *(249's; added cases, and changes only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonDescribeConformanceTest.java *(249's; added cases, and changes only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourceFilesTest.java *(249's; added cases, and changes only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonPath*Test.java *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/jsonpath/** *(additions)*
- data-prism-connectors-rest/src/test/resources/task20-json-sources*.yaml *(only as OD-275-1 decides)*
- data-prism-connectors-rest/src/test/resources/jsonpath-sources/** *(new fixtures)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/ConfiguredJsonNestedHttpTest.java *(only as OD-275-1 decides)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/ConfiguredSourceCatalogWiringTest.java *(only as OD-275-1 decides)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/ConfiguredSourceDescribeTest.java *(only as OD-275-1 decides)*
- data-prism-server/src/test/resources/configured-json/** *(only as OD-275-1 decides)*
- load-test/src/main/java/io/github/aindriub/dataprism/loadtest/SourceGenerator.java *(the generated `json-sources:` text only, and only as OD-275-1 decides)*
- examples/json-sources/**
- docs/protect-your-own-api.md *(including removing the stale note at :627-630, since `dataprism.identity.resolver` is documented at `docs/configuration.md:281`)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(only the codes and enums this task adds or removes)*
- data-prism-architecture/src/test/resources/freeze/enums.txt *(only the codes and enums this task adds or removes)*
- docs/plan/design/contract-register.md *(the `json-sources:` row at :941 and insertions only: rows for the codes this task adds)*

## Goal
Replace the flat and one-level field names of a `json-sources:` catalogue with restricted JSONPath, so that a developer can describe nested JSON responses in YAML, through objects and arrays, up to 15 steps deep. Use the same syntax for `subject-json-path` and for chainable link fields. Every value in a response stays covered by exactly one path, and anything uncovered is still refused. Turn every refusal this grammar raises into a coded refusal, including the raw `IllegalArgumentException`s in `ConfiguredJsonSources` such as a missing source timeout (`:158`).

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, section 2 (grammar, binding) and section 3 (coded refusals; never echo a secret value).
- 274's `connectors.rest.jsonpath` package: parse, path set, walker. Map each failure reason to a stable refusal code here. A reason enum whose `name()` now leaves the process goes into `freeze/enums.txt`.
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSources.java:40-60 (the `FIELD_NAME` grammar), :110-240 (source and field parsing, every raw `IllegalArgumentException`), :300-380 (nested catalogues).
- `ConfiguredJsonNestedCatalogueTokens` (class Javadoc): core's `FieldMetadataResolver` is keyed on `Class`, so nested catalogues use a bounded pool of named marker classes. Arbitrary-depth paths need either one token per distinct object position in the catalogue, which a pool bounded by the catalogue's declared paths can still serve, or a path-keyed scrub inside `ConfiguredJsonScrubbingEngine`. Take this to `/design` before writing code. Core's `FieldMetadataResolver` SPI must not change. If the design needs a core change, stop and report.
- The marker-token rationale still applies to any new design: no hidden classes, deterministic names across runs, and a fail-closed bound named in the refusal.
- `ConfiguredJsonNestedLeafShapeGuard` and its code (`:30`): the shape refusals that 274's walker now reports. Keep the codes where the meaning is the same.
- 249 (0.8): `description:` blocks, `chainable: true` on fields and `ConfiguredJsonDescribeConformanceTest`. After this task a chainable field is keyed by a path. A chainable path without `[*]` works exactly as a top-level chainable field did. For a path with `[*]`: if 251's link issuance supports a link per array element, it works; otherwise it refuses at startup with a coded refusal (fail closed), and the Outcome says which and names the follow-up.
- `subject-json-path` must name a path with no `[*]`, declared in `fields:` with `identifier: true`. Today it must be a bare name (`:199`).
- docs/configuration.md:723-795 documents today's grammar. 281 rewrites that section from this task's Outcome. Do not edit `docs/configuration.md` here.
- docs/extending.md:46 also states today's grammar. 278 owns that page and corrects the line.
- Repository rule 1: a configured source still reaches the MCP layer only through the privacy engine. Rule 2: an uncovered value, a shape mismatch or an unparseable path refuses; nothing passes through.
- Fixture values are invented. Repository rule 3, and the owner's rule to use invented neutral domains.
- `ConfiguredJsonSourcesAutoConfigurationTest.java`, `ConfiguredJsonSourcesAutoConfiguration.java` and `ConfiguredJsonSourcesInitializer.java` belong to 277, which runs in the same wave. If the grammar change breaks one of them, stop and report it rather than editing it.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

- From 274's review (2026-12-15):
  - 274 renders an undeclared key as `<undeclared>` in every location. Do not add the raw name back to a refusal, log or audit record.
  - `JsonPath.parse(null)` throws a `NullPointerException`. A YAML key written `null` or `~` reaches it, so refuse a null key with a coded refusal before parsing.
  - The result records' `toString()` prints the reason enum's name. Log `message()`, never the record.

## OD-275-1: decided (a) by the owner, 2026-12-15: what happens to existing catalogues
The spec allows either "existing flat catalogues keep working" or "a migration note".
- **(a), decided:**
  - A key that matches today's bare-name grammar (`^[A-Za-z_][A-Za-z0-9_]*$`) is read as `$.<name>`, so every flat catalogue keeps working unchanged. That form cannot be confused with a path, because it has no `$`, `.` or `[`.
  - `nested:` and `nested-catalogues:` are removed. A catalogue that uses them refuses at startup with a new code (proposed: `JSON_SOURCE_NESTED_CATALOGUE_RETIRED`), naming the source and pointing to the migration note. The note shows the same catalogue in path form.
  - Why: the common case needs no migration, and two grammars for nesting would both be frozen at 0.9.
- **(b):** bare names keep working, and nested catalogues also keep working, translated internally to paths. There is no break, but two nesting grammars are frozen.
- **(c):** everything must be rewritten in path form. Bare names refuse with a migration code. This is the cleanest grammar and breaks every existing catalogue.
- The Owns entries marked "only as OD-275-1 decides" cover the existing nested fixtures and tests that (a) or (c) must rewrite.

## Owner decision, 2026-12-16 (rig note n-j70e): objects inside arrays of arrays
In 0.9 a path with `[*]` directly followed by `[*]` and then a key, such as `$.rows[*][*].name`, refuses at startup with its own stable code (`JSON_PATH_OBJECT_IN_NESTED_ARRAY` on the branch). Core gives such an object no type and treats it as unclassified structure. Arrays of arrays of scalars (`$.m[*][*]`) stay supported. Support can be added later; the Outcome lists it as a follow-up.

## Owner decision, 2026-12-17 (findings f-smhd and f-axbz): a path has at most 15 steps
A catalogue path with more than 15 steps after `$` refuses at startup with `JSON_PATH_TOO_DEEP`, naming the source, the configured key and the limit 15. Each name is one step and each `[*]` is one step, wherever it stands. Neither core nor the scanner changes. Why: a developer learns at startup, not from the first refused response, and raising the limit later is not breaking.

Why it changed: the first rule (16 objects below the root) came from core's scrubber alone, so paths it accepted were still refused on every response by the final scan (f-axbz).

Where 15 comes from:
- `SensitiveDataScanner.node` (`data-prism-validation`, `MAX_DEPTH = 16` at :44, check at :125) adds 1 for every key and every array element, and gives up on a non-null node deeper than 16.
- `DefaultContextOrchestrator` (:299-318; `follow` does the same) scans the sources' trees inside one more array. The array is depth 0, a source's root object is depth 1, and a path's leaf is at depth 1 + steps. 1 + steps <= 16 gives 15 steps.
- Past that, the scan reports itself incomplete, and the call fails `VALIDATION_FAILED` with the violation `RESPONSE_TOO_LARGE_TO_SCAN`.

| Shape | Path | Steps | Startup |
|---|---|---|---|
| names only | `$` + 14 x `.a` + `.x` | 15 | loads |
| names only | `$` + 15 x `.a` + `.x` | 16 | refuses |
| arrays of objects | `$` + 7 x `.a[*]` + `.x` | 15 | loads |
| arrays of objects | `$` + 7 x `.a[*]` + `.x[*]` | 16 | refuses |
| trailing arrays | `$.m` + 14 x `[*]` | 15 | loads |
| trailing arrays | `$.m` + 15 x `[*]` | 16 | refuses |
| mix | `$` + 12 x `.a` + `.m[*][*]` | 15 | loads |
| mix | `$` + 13 x `.a` + `.m[*][*]` | 16 | refuses |

- Core's own limit can never bind first on a path that loads. `JsonTreeScrubbingEngine` refuses more than 16 objects below the root, or 2 or more trailing arrays when objects plus arrays pass 16. In a path of 15 steps the two add up to at most 14, because the first name is neither.
- The check reads the path's shape only, never the field's action, which depends on the profile and is not known when the file is parsed. So a too-deep REMOVE path refuses too.
- A response that nests deeper than its declared path is still refused when it arrives. The code depends on where the extra level is: `UNKNOWN_FIELD`, the shape code, `TOO_DEEP` from core, or `VALIDATION_FAILED` from the final scan. This includes a leaf declared at 15 steps that receives a non-empty array of scalars: the shape is accepted, but its elements sit at depth 17.
- `ConfiguredJsonDescribeConformanceTest.describeIsLinearInDepth` describes the deepest path that loads, so it follows the new limit.

## Acceptance
- [ ] Tests are written first and fail on the base commit; the Outcome names them. Accepted exception (owner, 2026-12-17, finding f-1bqh): the path engine (fef3010a) was committed before its tests (d5bc256a). For that part, the run of the finished tests on base 50d4b221, where all 47 that can run there fail, stands in for "written first" (rig note n-p15z).
- [ ] A catalogue keyed by paths scrubs a response with a two-level nested object, an array of objects, an array of arrays and a null, and every value takes the policy of its one covering path. One test per shape, under the bundled `DEFAULT` profile.
- [ ] An uncovered value refuses the source with `UNKNOWN_FIELD`, as today. A declared leaf that receives an object, or an array holding an object at any depth, refuses with the shape code, and so does a declared container that receives a scalar. The one exemption is as today (OD-275-1 (a), `DECISIONS.md:180`, 249): a leaf directly under the root whose policy resolves to REMOVE drops whatever it receives, an object or an array of objects included, and neither the shape mismatch nor the uncovered findings 274 reports below it refuse the source. A leaf below the root has no exemption and refuses with the shape code (correction of 2026-12-16, rig note n-yet0, finding f-wfby). A declared leaf that receives an array of scalars is accepted, and each element takes the leaf's policy, as today (owner, 2026-12-16; 274's amendment 3). A null where a container is declared is accepted, as today. `ConfiguredJsonRootLeafShapeTest` passes unchanged. Neither the message nor the path in either refusal contains a value; a sentinel test shows this.
- [ ] Each refused path form (recursive descent, filter, union, index, slice) and each refused path set (duplicate after normalisation, leaf crossing) refuses at startup with its own stable code. The message names the source and the key, never a configured value other than the key itself. The codes are in the register and `freeze/codes.txt`.
- [ ] A path that describes an object inside an array of arrays refuses at startup with its own stable code, naming the source and the key. `$.m[*][*]` over scalars loads and scrubs.
- [ ] Every "refuses" row of the depth table above refuses at startup with `JSON_PATH_TOO_DEEP`, and the message names the source, the configured key and the limit 15. The code is in the register and `freeze/codes.txt`, and its register row states the new rule.
- [ ] Every "loads" row answers through the whole response path: a `DefaultContextOrchestrator` with the connector's real scrubbing engine and the real `RawValueLeakValidator` and `SensitivePatternValidator`, over a response of exactly that shape with a non-null value at the leaf, and the value is in the answer. A test that stops at the scrubbing engine does not meet this.
- [ ] A drift test fails if the connector's limit and the real end-to-end limit move apart in either direction. For each of the four shapes it takes the connector's own limit, shows that the response path above answers at the limit, and, with the startup check bypassed, shows that one step more is refused `VALIDATION_FAILED` with `RESPONSE_TOO_LARGE_TO_SCAN`. It reads no private constant by reflection and does not repeat 15 or 16. It replaces the tests that compare the limit with core's. The Outcome names it and the result of changing the connector's limit by one each way.
- [ ] f-tpmj: `ConfiguredJsonPathDepthTest.deeperResponseRefusesInCore` sends a body that reaches core's depth guard (a leaf that receives scalars inside more nested arrays than core accepts) and asserts the code `TOO_DEEP`. It fails with core's depth refusal removed.
- [ ] `docs/protect-your-own-api.md` and `examples/json-sources/customer-api-nested.yaml` state the limit as 15 steps after `$`, where each name and each `[*]` is one step. They no longer say "16 objects", "any depth", "as deep as the response does" or "any number of arrays".
- [ ] Every raw `IllegalArgumentException` in `ConfiguredJsonSources`, the missing-timeout one at `:158` included, is now a coded refusal. `git grep -n 'new IllegalArgumentException(' -- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJson*.java` returns only sites whose message starts with a registered code. 279 later changes the exception type and adds the hint; this task fixes the codes.
- [ ] `subject-json-path` accepts a path such as `$.customer.id` and refuses one with `[*]`, one not declared in `fields:` and one not marked `identifier: true`, each with a coded refusal.
- [ ] A chainable field keyed by `$.account.ref` is described with its `keyNamespace` and issues a link exactly as a top-level chainable field does (249's and 251's tests, extended). The `[*]` case behaves as the Context bullet says, and the Outcome says which.
- [ ] OD-275-1 is implemented as decided. Under (a): every existing flat fixture and `examples/json-sources/customer-api.yaml` pass unchanged; each existing nested fixture, rewritten in path form, scrubs every existing test response to byte-identical output (the pseudonyms included), shown by running the old and new fixture against the same inputs; a nested catalogue refuses with the retirement code.
- [ ] `ConfiguredJsonDescribeConformanceTest` (249) passes over the path-keyed fixtures: every path a scrubbed response contains is described with the protection it was scrubbed under.
- [ ] `examples/json-sources/` holds a path-form example with nesting and an array, and the header comments no longer say "no dotted path, no JSONPath". `docs/protect-your-own-api.md` teaches the path form and no longer has the note at :627-630.
- [ ] The Outcome contains, under "For 281", the grammar text for `docs/configuration.md:723-795` (with the depth limit and the arrays-of-arrays limit), the migration-note text and the CHANGELOG entries.
- [ ] Every existing test in `data-prism-connectors-rest`, `data-prism-server` and `data-prism-integration-tests` passes, changed only where OD-275-1 requires and the Outcome lists.
- [ ] `./mvnw -B -pl data-prism-connectors-rest,data-prism-server,data-prism-integration-tests -am verify` passes, then `./mvnw -B verify`.

## Out of scope
- `ConfiguredJsonSourcesAutoConfiguration`, `ConfiguredJsonSourcesInitializer` and embedding in a starter application (277).
- The exception type, the failure analyser and the hints (279).
- `docs/configuration.md`, `docs/extending.md`, `CHANGELOG.md` and the migration page (281 and 278).
- Any change to core's `FieldMetadataResolver`, `JsonTreeScrubbingEngine` (its `MAX_DEPTH` and that constant's visibility included) or `@LlmExposedModel` records, and any change to `SensitiveDataScanner` or `DefaultContextOrchestrator`.
- Support for objects inside arrays of arrays, and raising the depth limit.
- A nested-YAML alternative syntax (rejected by the owner), and public-API catalogues (a future idea, recorded in PLAN.md "Someday").

## Outcome

Landed 2026-12-17 as PR #291 (merge `96ccea4f096bedd1068e1f3968b86879a8925fe1`), verified at `251d54ae841c1095db2bad5bcd9ab38611746526`. rig records at that sha: code-review clean, test pass, acceptance pass, pr-review clean. rig counters: 3 implement starts, 2 rounds. The record of each is in rig notes n-mvnt (main build), n-y7mx (round 1), n-t1c0 and n-vxfh (rounds 3 and 4, the depth limit), n-6m3g, n-p15z and n-szm5.

`json-sources:` fields are now keyed by restricted JSONPath. A bare name still works as `$.<name>`. `nested:` and `nested-catalogues:` are retired and refuse `JSON_SOURCE_NESTED_CATALOGUE_RETIRED`. Paths use `ConfiguredJsonPaths`, a trie of at most 64 object positions, with one marker class token per position allocated in sorted path order. A path covers only the form it declares: `$.a.x` covers an object at `a`, `$.a[*].x` covers objects in an array at `a`, and the undeclared form refuses `NESTED_FIELD_NOT_STRUCTURED`. `subject-json-path` takes the same syntax, without `[*]`. A path has at most 15 steps (each name and each `[*]` is one), and a longer one refuses at startup with `JSON_PATH_TOO_DEEP`. An object inside an array of arrays refuses `JSON_PATH_OBJECT_IN_NESTED_ARRAY` (owner decision, n-j70e); a chainable path with `[*]` refuses `JSON_PATH_CHAINABLE_WILDCARD`. The 274 coverage walk runs before the core engine and stops at the first refusing finding. The nested subject is hoisted to a reserved root key before the scrub and dropped after (n-mvnt, unproven 1: held). The core `ScrubPlanDescriber` could not describe a leaf as both `name` and `name[]` (unproven 2: did not hold), so the per-position flat describer is kept. Old-versus-new output is byte-identical over 16 recorded cases (`golden/legacy-outputs.json`, recorded from base `50d4b221`).

Deviation: the path-engine tests were not all written first. Engine commit `fef3010a` precedes the path tests. The owner accepted this exception on 2026-12-17 (n-szm5; Acceptance 1). Instead, the tests at `251d54ae` were run on a clean copy of base `50d4b221`: 49 run, 49 fail, of which 47 are real failures (n-p15z).

Material for 281 (CHANGELOG and docs): grammar and migration are in n-mvnt, the migration rule for a retired catalogue that may receive either form is in n-y7mx, and the depth text is in n-vxfh (it replaces n-t1c0's). CHANGELOG items: Changed, fields keyed by restricted JSONPath; Removed, `nested` and `nested-catalogues`; Added, `JSON_PATH_TOO_DEEP` and the other new codes listed in `freeze/codes.txt`.

Open follow-ups (rig findings, all on `main` now): f-te85 (wording of two contract-register rows, applied in the record), f-abh4, f-hd80, f-pdsv, f-srmk, f-d5hx, f-2sck. They are listed in `PLAN.md` under "275 and 277 follow-ups".
