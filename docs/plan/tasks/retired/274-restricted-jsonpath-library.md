# 274 — Add a restricted JSONPath parser and coverage checker for configured JSON sources

**Repo:** `.`
**Release:** 0.9.0
**Base branch:** `origin/main` once every 0.8 brief has merged
**Depends on:** 249 (the last 0.8 editor of the configured-JSON grammar; read its final `ConfiguredJsonSources` before designing the API). No 0.9 dependency: this task adds a new package and touches no existing file.
**Wave:** 15 (0.9 starter onboarding; filed 2026-10-23 from `docs/plan/specs/2026-10-23-starter-onboarding.md`)
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/jsonpath/** *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/jsonpath/** *(new)*
- data-prism-architecture/src/test/resources/freeze/enums.txt *(only the lines for the enums this task adds; amendment 2)*

## Goal
Configured JSON sources will key their fields by restricted JSONPath instead of flat or one-level names (275 wires it in). This task builds the part that does not depend on the existing catalogue code: parse a path, check that a set of paths is unambiguous, and walk a JSON tree to say which single path covers each value and which values no path covers. It is a pure library with no Spring and no refusal codes, so it can be built and mutation-tested alongside 273.

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, section 2, "Headline: YAML": the grammar is binding.
  - Allowed: `$`, child steps `.name` and `['odd key']`, and `[*]` at any depth.
  - Refused: recursive descent (`..`), filters, unions, indexes and slices; overlapping or ambiguous paths; a path that crosses a field already classified as a leaf.
  - Every value must be covered by exactly one path; anything uncovered is reported (275 refuses it with `UNKNOWN_FIELD`, as today).
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSources.java:40-60 (`FIELD_NAME` and the strict key grammar it replaces) and :195-235 (how `fields:` and nested catalogues are validated today). Read, do not edit.
- Decided at filing (low stakes), for the API shape 275 needs:
  - `JsonPath.parse(String)` returns a parsed path or a failure carrying a reason from a closed set (one reason per refused construct: recursive descent, filter, union, index, slice, bad quoting, missing `$`, empty step, and so on). It never throws an unchecked exception for user input.
  - `[*]` matches the elements of an array only, never the members of an object. An object's members are reached only by name. With that rule, two paths can match the same value only if they are equal after normalisation, so "ambiguous" and "equal after normalisation" are the same check.
  - A path set refuses two paths that are equal after normalisation (`$.a` and `$['a']`; `$.items[*].id` and `$.items[*]['id']`), and a path that is a strict prefix of another (the "crosses a leaf" rule: `$.a` declared as a leaf with `$.a.b` or `$.a[*]` also declared).
  - The walker takes a Jackson 3 (`tools.jackson`) `JsonNode` and a path set. For each scalar or null value it reports the one covering path, or "uncovered" with its location. A location is a path string built from keys and `[*]` only, never from values. It also reports a shape mismatch: an object where a declared leaf expects a scalar, or a scalar where a declared path needs to descend. 275 decides the policy for each.
  - The reasons are an enum. Its `name()` must not reach a log, response or exception message in this task. 275 maps reasons to refusal codes and owns `freeze/enums.txt` for that.
- Key text: a quoted step may contain any character except an unescaped `'`. Define escaping (`\'` and `\\` only) and test it. Keys are compared exactly (no case folding, no Unicode normalisation), as the current grammar does.
- Follow the package and naming rules `ArchitectureTest` enforces; add a `package-info.java` if sibling packages have one.
- docs/conventions.md "Tests": table-driven tests, no sleeps. This package is in the mutation profile's scope if `connectors.rest` is.
- Fixture values are invented (`example.invalid`, invented names). Repository rule 3.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## Amendment 1 (owner, 2026-12-15): undeclared key names are not reported
Found in review (f-h41z). `docs/architecture.md`, "2026-10-08 — Map keys and dynamic property names are undeclared data", applies here: a key no path declares can be personal data, so it never appears in a report.
- A location names a key only where the walk reached it through a declared step at that position. The first key that is not declared there, and every key below it, is rendered as the segment `<undeclared>`: `$.customer.<undeclared>`, `$.items[*].<undeclared>[*]`. A key declared somewhere else in the set is still undeclared here. Below a container found where a leaf is declared, every key is undeclared.
- `[*]` is rendered as before.
- A declared key whose text is literally `<undeclared>` is rendered quoted (`$['<undeclared>']`), so the two cannot be confused.
- Each uncovered scalar or null is still reported once, so several reports can share one location.
- This replaces "built from keys and `[*]` only" in Context for undeclared keys. Declared keys are unchanged.

## Amendment 2 (owner, 2026-12-15): the enum freeze list, and null where a path descends
Found in the review of PR #286 (286-1, 286-2).
- `EnumVocabularyFreezeTest` refuses any enum in any module's main classes that is not in `freeze/enums.txt`, so this task lists the enums it adds. Each is `internal`, and its `via` says why its constant names do not leave the process. 275 reclassifies any that it starts to expose.
- A null where a declared path needs to descend (an object or an array) is its own shape, separate from a scalar there: `$.address.city` over `{"address":null}` and over `{"address":5}` give different findings. Today a null nested object is accepted and a scalar is refused (`ConfiguredJsonNestedLeafShapeGuard`), and 275 must be able to keep that. The library only reports; 275 decides.

## Amendment 3 (owner, 2026-12-16): a declared leaf still accepts a list of scalars
Found in code review (f-9yz4). Today a flat field accepts `{"tags":["a","b"]}` and refuses `{"tags":[{"a":1}]}` (`ConfiguredJsonRootLeafShapeTest`, `ConfiguredJsonNestedLeafShapeGuard.checkLeaf`). OD-275-1 (a) keeps flat catalogues working unchanged, so the walker must support the same rule.
- A declared leaf covers a scalar, a null, or an array that holds no object at any array depth. Each scalar or null in such an array is reported once as covered by the leaf's path, at its own location: path `$.tags` over `{"tags":["a",["b",null]]}` gives `$.tags[*]` and `$.tags[*][*]` twice. An empty array, or one of empty arrays, reports nothing.
- An array that holds an object at any array depth is one shape mismatch at the leaf's location, and its contents are then reported as uncovered, as for any container at a leaf. The shape's name, text and Javadoc say that the array holds an object.
- The rule is the same for every leaf, one ending in `[*]` included.
- This replaces "an array where a scalar is declared" as a mismatch. An object at a leaf is unchanged.

## Amendment 4 (orchestrator, 2026-12-16): the walker's whole contract
Found in code review (f-0wy5): an undeclared key holding an empty object or array gave no report, so a caller deciding from the reports would accept it. The spec says anything uncovered is refused as today, and today an undeclared key is refused whatever its value is (`JsonTreeScrubbingEngine`, `UNKNOWN_FIELD`). Reports are therefore per scalar, null **or empty container**. This table is complete and replaces "for each scalar or null" in Context; amendments 1 to 3 are restated in it, not changed.

| Node | Position is a declared leaf | Declared path descends from here | Position not declared |
|---|---|---|---|
| scalar | covered | scalar shape mismatch | uncovered |
| null | covered | null shape mismatch | uncovered |
| empty object | object shape mismatch, nothing more | no report | **uncovered, once, at its location** |
| object with members | object shape mismatch, then its members as not declared | members, each at its own position | members as not declared |
| empty array | no report | no report | **uncovered, once, at its location** |
| array holding no object | elements as the same leaf | elements at the `[*]` position | elements as not declared |
| array holding an object | array shape mismatch, then its elements as not declared | elements at the `[*]` position | elements as not declared |

- An element or member with no declared step at its position is not declared. The root of an empty path set is not declared.
- What follows, and is tested as a property: every undeclared key has at least one report at or below it that is not covered, so no response with an undeclared key gives only covered reports.

## Acceptance
- [ ] AC1 Tests are written first. The Outcome names them.
- [ ] AC2 Parser, table-driven: each allowed form parses to the expected steps (`$`, `$.a`, `$['a b']`, `$.a[*].b`, `$[*]`, `$.a[*][*]`, `$['it\'s']`). Each refused form gives its own reason: `$..a`, `$.a[?(@.b)]`, `$['a','b']`, `$.a[0]`, `$.a[0:2]`, `$.a[-1]`, `a.b` (no `$`), `$.`, `$.a.`, `$['a`, `$.a b`, `$.length()`.
- [ ] AC3 Path set: equal-after-normalisation pairs and strict-prefix (leaf crossing) pairs are each refused, naming the two paths. `[*]` applied to an object member is reported as uncovered by the walker, not matched. `$.a.b` with `$.a.c`, and `$.items[*].id` with `$.items[*].name`, are accepted.
- [ ] AC4 Walker: over a fixture tree with nested objects, arrays of objects, arrays of arrays and nulls, every scalar and null is reported exactly once, with its covering path or as uncovered. Shape mismatches are reported, not thrown. A property-based or exhaustive test over generated small trees shows that no value is reported twice or skipped.
- [ ] AC5 No reported location or failure message contains a value or an undeclared key from the tree (amendment 1). A test uses sentinel values and sentinel keys, the keys at the root, below a declared object, inside an array element, below another undeclared key, and below a container found where a leaf is declared. It asserts that none of them appears in any output string, `toString()` of every result included, and that each location has the exact `<undeclared>` form. A key declared elsewhere in the set is hidden where it is not declared.
- [ ] AC6 Mutation: PIT over `connectors.rest.jsonpath` kills every mutant, or the Outcome lists each survivor with the reason it is equivalent.
- [ ] AC7 No file outside `jsonpath/**` changes, except `freeze/enums.txt`, which gains one line per enum this task adds and no other change (amendment 2). `EnumVocabularyFreezeTest` passes. The orchestrator's amendments to the 274 and 275 briefs on this branch are in scope.
- [ ] AC8 `./mvnw -B -pl data-prism-connectors-rest -am verify` passes, then the full `./mvnw -B verify`.
- [ ] AC9 A null where a declared path descends into an object, and one where it descends into an array, are each reported with the null shape, and a scalar in the same places with the scalar shape. The message names the location and the mismatch only (amendment 2).
- [ ] AC10 A leaf over an array of scalars, an array of arrays of scalars and nulls, an empty array, an array holding an object, and an array holding an object two arrays down gives exactly the reports amendment 3 states. The exhaustive small-tree test's oracle follows the same rule.
- [ ] AC11 One test per cell of amendment 4's table. The exhaustive small-tree test generates empty objects and empty arrays at every position, its oracle follows the table, and it asserts the undeclared-key property for every tree and path set.

## Out of scope
- Wiring the library into `ConfiguredJsonSources`, the scrubbing engine, `subject-json-path` or chainable fields, the refusal codes, and the migration of existing catalogues (275).
- Any JSONPath feature beyond the spec's list, including functions, negative indexes and filters.
- A nested-YAML alternative syntax. The owner rejected one.

## Outcome

Landed 2026-12-16 as PR #286 (merge `441a020d`), verified at `3b002c43`. `connectors.rest.jsonpath` now holds a restricted JSONPath parser (`JsonPath`), a path set that refuses equal and leaf-crossing pairs (`JsonPathSet`) and a coverage walker (`JsonPathCoverage`). Nothing calls it yet; 275 wires it in. Four enums are listed as internal in `freeze/enums.txt`.

Tests were written first and seen failing. 46 tests in the package: 6 parser, 4 path set, 36 walker (13 methods and 23 rows of the contract table, plus an exhaustive small-tree test with an independent oracle). PIT over `connectors.rest.jsonpath.*`: 187 mutants, 187 killed. `./mvnw -B -pl data-prism-connectors-rest -am verify` passes. 11 of 11 criteria are met. The last round did not rerun the full `./mvnw -B verify` locally; CI did. The authoritative Outcome is rig note n-aeby.

Amendments made during the task: undeclared keys render as `<undeclared>` (1), the four enums are internal (2), a leaf accepts an array of scalars (3), and the walker's whole contract as a table, empty containers included (4). Open follow-ups are in `PLAN.md` under "274 follow-ups".
