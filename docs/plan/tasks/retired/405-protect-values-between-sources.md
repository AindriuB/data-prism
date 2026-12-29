# 405 — Keep a sensitive value of a configured source out of every other answer

**Repo:** .
**Release:** 0.9.0
**Depends on:** 343, 403
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/ScrubbingEngine.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/EngineReadRecord.java *(new)*
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/SourceValues.java *(one public method, and the class comment)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/SourceRecordProhibitedValuesTest.java *(insertions only)*
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/UnknownRawValuesTest.java *(new)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonScrubbingEngine.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonPayload.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/jsonpath/JsonPathCoverage.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/jsonpath/JsonPathVisitorTest.java *(insertions only)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/CrossSourceRawValueTest.java *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonProhibitedValuesTest.java *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonPathDepthTest.java *(the engine in `refusedByTheScanWithoutTheStartupCheck` only)*
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt
- data-prism-architecture/src/test/resources/freeze/codes.txt
- docs/plan/design/contract-register.md *(one row in 3.1 and one in 7.1, and the existing row of `SOURCE_TREE_TOO_LARGE`)*
- docs/architecture.md *(boundary 2, the sentences on collecting raw values and on a source over the caps, only)*
- docs/tools.md *("A refused source is withheld", and the rows `SOURCE_TREE_TOO_LARGE` and `RAW_VALUES_UNKNOWN`, only)*
- docs/protect-your-own-api.md *(one paragraph after the configured catalogue only)*
- docs/extending.md *(one note on an engine of your own only)*

## Goal
`docs/architecture.md` promises that a sensitive value of one source is shown by no other source of the call, also when the first source is refused (D-070-2). For a configured JSON source it is not kept. Let the engine that knows the catalogue say which raw values are sensitive, use that at every place that collects them, and refuse where nobody can say.

## Context
Find a place by its name. "Run" means a scratch probe, not a test of the build: single call and batch on `main` 8fdc898e and v0.8.0 (batch only on `main`); the rest on `main` 103dd8e4 with 343 (2adcf712) and 403 (947b9de5) applied. "Read" means read only.

**Cause.** The orchestrator collects with `SourceValues.prohibited(record, resolver)`, which reads the record's class. Every configured source has one class, `ConfiguredJsonPayload`, so the set is empty. The engine checks a source's own answer against its own catalogue, and nothing else.

| Sensitive in A, shown by B | Single call | Batch, across items | `follow`, two resolved keys of one target | `follow_bulk` |
|---|---|---|---|---|
| A configured, B configured | shown (run) | shown (run) | shown, in both read orders (run) | both `ANSWERED` (run) |
| A configured, B Java-first | shown (run) | shown (run) | one target, so one kind | |
| A Java-first, B either | refused (run) | refused (run) | refused (run) | `REFUSED` (run) |

**Every place that collects or uses the set** (read, as 343 leaves it)

| Call | Collected in | Used by |
|---|---|---|
| Single call and comparison | `scrubAndValidate`, all sources before the first validation | the check per source; link names (`issueLinks`, `nameIsSafe`); array paths of a page marker (`caps`); the final `requireValid` |
| Batch | `Item.collectRawValues`, all items before one is evaluated; `scrubAndValidate` adds the same again | the item's checks with its own set; `scanBatch` with the union of all items that were read, refused ones too |
| `follow` | `readKeys`: the chained key, the resolver's keys, then `scrubAndValidate` key by key into one set | item i against the records up to i; link names; `followFinish` against all of them |
| Page link | `followPage`: the chained key, if there is one, and the one record | as `follow`. One record, so no other source can leak here; the names in links and markers are checked against its own values for the first time |
| Bulk follow | `readKeys`, a set for each link | `followFinish`. Links share no set (343), and stay so |
| `list_sources`, `describe_source`, `describe_entity_model` | nothing: no record is read | not affected |

So two calls of `SourceValues.prohibited` feed everything. The findings of a comparison hold names and counts and no value, so they need no check.

**Other kinds of model** (read)
- Records, declared HTTP interfaces and models of a descriptor file are read by class: no gap. With `descriptor-file` set, startup already checks that the engine and the orchestrator share the resolver.
- A `JsonTreeScrubbingEngine` of the application with a resolver other than the `FieldMetadataResolver` bean has the same kind of gap: OD-405-5.

**A single call when collecting fails today** (read): the throw is outside the `catch` for the scrub, so the whole call is refused, with the code of a `PrivacyRefusedException` or else `REQUEST_FAILED`. That is the rule of 341 for a batch. It must stay so.

**Prototype of this contract** (run; a scratch copy). All cells of the first table were refused, and the controls still answered. It knew the configured payload by its class name, not by a marker. Not run: a comparison, A and B inside one batch item, a page link, a changed shape, a body over the caps, and the whole `verify`. The tests of core, validation, orchestration, mcp and connectors-rest, and the HTTP, embedded, server and example tests that serve configured sources, passed but for:
- `SpiSignaturesFreezeTest`: expected.
- `ConfiguredJsonPathDepthTest.oneOverIsRefusedByTheScan`: its lambda engine scrubs a configured payload and does not say what is sensitive. Give that engine the method; change no assertion.
- `SourceRecordRefusalTest.aThrowingLeaf`: counts the reads of a record. It failed only because the prototype also overrode the method in `JsonTreeScrubbingEngine`. Do not override it there (OD-405-5).

## Decided by the owner (2026-12-29)
Option (a): a default method on `ScrubbingEngine`, united with the set collected by class wherever one is collected. The configured engine answers with its catalogue's values and every scalar at a position whose shape differs. Rejected: reusing `recordView`, which misses changed shapes (run: `holder: "x"` where `$.holder.alias` is declared is not in the set); documenting only.

## Decided (a) in each case (orchestrator, 2026-12-29; the owner may still change them)
**OD-405-1, an engine that says nothing**, such as an application's own engine that wraps this one and does not pass the method on. The method returns an `Optional`; empty means "I do not say".
- **(a):** a marker interface in `core.spi`, `EngineReadRecord`: "the class of this record does not say which values are sensitive". `ConfiguredJsonPayload` implements it. For such a record an empty answer refuses the whole call with the new code `RAW_VALUES_UNKNOWN`. The first call to a configured source shows it.
- (b): (a), and the constructor refuses when an adapter's `responseType()` has the marker and the engine's class inherits the default method. It is noticed at startup, but it needs reflection, and a wrapper that overrides the method and returns empty still passes.
- (c): no marker; refuse whenever the engine is silent and the resolver does not expose the class. Run: this breaks 22 test classes in orchestration and 8 in mcp, whose records have no annotation, and any embedder who does the same.
- (d): a WARN and a sentence in the docs. It fails open.

**OD-405-2, a value under a key that the catalogue does not declare.**
- **(a):** not held, as an unannotated Java-first field is not. The default profile refuses that source. Limit: another source that declares the same value non-sensitive shows it. A key below a position whose shape changed is held.
- (b): hold it. A new key `"version": 1` at one service would then refuse every other source that shows a 1.

**OD-405-3, a configured response over the caps of the engine** (1,000,000 nodes, 67,108,864 units, 64 levels). The walk stops there, so the set would be incomplete.
- **(a):** refuse the whole call with the engine's code (`SOURCE_TREE_TOO_LARGE` or `TOO_DEEP`). It is the rule of 341, and the work stays bounded. It changes 0.8, where that source alone was refused.
- (b): hold every scalar of the body without a cap, and refuse that source alone. The set then holds every `1` and `true`, so most other sources are refused as well, and its size has no bound.

**OD-405-4, a Java-first record over the caps, or one that throws while it is read.** Its set is incomplete too, and the others answer.
- **(a):** leave it, and say so in `docs/architecture.md`. 0.8 documents it, and OD-288-3 accepted it.
- (b): refuse the whole call there too. It is consistent with OD-405-3, but it reverses both, and needs `SourceRecordWalker` and its tests.

**OD-405-5, a Java-first engine with a resolver of its own.**
- **(a):** leave it, and say in `docs/extending.md` that both must use one resolver.
- (b): override the method in `JsonTreeScrubbingEngine` as well. It closes the case, reads every Java-first record once more, and changes the count in `aThrowingLeaf`.

**OD-405-6, short values** (`1`, `true`, `IE`).
- **(a):** no exception, as for Java-first sources. One can be added after the freeze; a new refusal cannot.
- (b): leave out booleans, or texts under a length. A flag or a one-digit score would then get out.

## Contract
- `ScrubbingEngine.prohibitedValues(String sourceName, Object record)` returns `Optional<Set<String>>`, by default empty. An answer is complete, or the method throws.
- The orchestrator has one private method that collects, and both places call it with the real source name. It returns the union of the set by class and the engine's answer. No other code in that class calls `SourceValues.prohibited`.

| The engine | The record | Result |
|---|---|---|
| gives a set | any | the union |
| says nothing | without the marker | the set by class, as today |
| says nothing | with the marker | whole call refused, `RAW_VALUES_UNKNOWN` at `$` |
| throws, or returns null | any | whole call refused; a batch with every item. In a bulk follow that link is `REFUSED` |

- The configured engine answers from the catalogue that `scrub` uses, the one the payload names, also when the adapter has another name (`ConfiguredJsonLinksTest` has such an adapter). It passes any other record to its delegate. It holds:
  - every value that `SourceValues.prohibited(body, resolver)` finds, in the forms of 403;
  - every scalar that the shape walk reports as a mismatch, or as uncovered and not under an undeclared key. The visitor gets the node for that. The whole body is walked, a root field that the profile removes included;
  - every scalar of the body, if it has no catalogue for the payload's name.
- A null is never held. A refused source, a refused item and a source over its limits keep their values in the set.
- The configured engine's own check stays. Its class comment, which says that it closes this gap, is corrected.
- Nothing that is refused today is let through. No message, path, log line or audit entry holds a value, or names the source a value came from.

## What is newly refused
- B, when it shows a value that A holds as sensitive: two services that classify one value differently; a short value or a boolean; a generalised or synthetic text of B that equals a raw value of A, such as the year 1970; a property name of B that equals one.
- In a comparison B is then left out, so a disagreement between A and B on that field is no longer reported.
- A link whose field name equals a raw value is not issued. A source that would be cut at an array with such a name is refused.
- **What the operator sees:** B is `REFUSED`; the audit has `B:<refused>` = `REFUSED:VALIDATION_FAILED`; `dataprism.privacy.source.withheld` and `dataprism.privacy.validation.failures` rise. A batch item is `REFUSED` with `VALIDATION_FAILED`. Nothing says which field, or which other source.
- **What to do:** ask B alone with `targetSources`. If it answers, the value is another source's: add the others one at a time. Then declare the field alike in both, sensitive in B or non-sensitive with a reason in A.

## Acceptance
Every test that expects a refusal has a control in which A holds another value and B answers. The matrix uses `RawValueLeakValidator` alone, so that no pattern can cause the refusal.
- [ ] AC1 For each pair of A and B (configured or Java-first, four pairs), each value (a text, a key, a number) and each call (single; comparison; batch with A and B in one item; batch with A and B in different items, in both orders), B or its item is `REFUSED` and the value is nowhere in the response. The pairs with a configured A fail on `main`; the others pass there.
- [ ] AC2 A `follow` that resolves two keys on one configured target, where one record shows the other's sensitive value, never returns that value: the item is left out when the holder is read first, the call is refused when it is read second. The bulk follow reports the same statuses. Both orders have a test, and a Java-first target gives the same.
- [ ] AC3 A configured A that is refused keeps its values prohibited, in a single call and in a batch: once refused by the scrub for a changed shape, once by a validator.
- [ ] AC4 The engine's answer has a test for each case of the contract: an object or an array of objects where a scalar is declared, a scalar where an object is declared, an object where only `[*]` is declared and the reverse, an object in an array of arrays, a removed root field that holds an object, a nested subject, no catalogue, an adapter with another name, a null, and an undeclared key at the root and under a changed position. The new public method of `SourceValues` has a test in core.
- [ ] AC5 Each row of the engine table has a test in a single call, a comparison, a batch, a `follow`, a page link and a bulk follow. Nothing of the record is in the response, the message, the audit or the log. In a batch the audit has one denied event for each item and then the envelope.
- [ ] AC6 A configured response over the node cap, and one over the depth, refuses the whole call although another source answered (OD-405-3).
- [ ] AC7 A link of B whose field name equals a sensitive value of a configured A is not issued.
- [ ] AC8 In a scratch copy each mutation fails a named test: collect by class only, in `scrubAndValidate` and in `collectRawValues` one at a time; use the engine's answer instead of the union; pass the alias instead of the real name; collect after the scrub or inside its `catch`; drop the values of a refused source, and of a refused item; the default answers with an empty set; drop the refusal for the marker; the catalogue's values without the changed shapes; hold undeclared keys as well; walk the body without the removed root fields; do not pass a record on to the delegate; ignore the caps.
- [ ] AC9 `spi-signatures.txt` gains exactly the method and the marker type, `codes.txt` exactly `call RAW_VALUES_UNKNOWN`; `enums.txt` and `JsonTreeScrubbingEngineTest` are not in the diff. The register has a row for the code and one for the type.
- [ ] AC10 The four pages of `Owns` say: a value sensitive in one source is refused in every other source of the same call; what the operator sees and does; what an engine of one's own must pass on. They state the limits: the check holds within one call, so B asked alone shows what B declares non-sensitive; undeclared keys; the names of properties; OD-405-4 and OD-405-5.
- [ ] AC11 No existing assertion is changed, and `./mvnw -B verify` passes. A fixture that is newly refused is named in the Outcome with its reason.

## Checks
- `matrix` test — AC1, AC2, AC3, AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=CrossSourceRawValueTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*CrossSourceRawValueTest.xml`
  min-passing: 75  max-skipped: 0
- `engine` test — AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=ConfiguredJsonProhibitedValuesTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*ConfiguredJsonProhibitedValuesTest.xml`
  min-passing: 12  max-skipped: 0
- `unknown` test — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=UnknownRawValuesTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*UnknownRawValuesTest.xml`
  min-passing: 24  max-skipped: 0
- `read` read — AC1, AC8, AC9, AC10
  how: the diff, and the Outcome, which names the tests that fail without the change and the test each mutation failed.
- `verify` command — AC4, AC9, AC11
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- The capped scripts replace the commands. One Maven process at a time; no `mvn install`.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- The order of the keys in a `follow` comes from a keyed fingerprint: use two pairs of keys, and assert the order that was read. `ResolverInvoker` uses the system clock, so a fixed clock must lie in the future, as in `BulkRig`.
- The validators prepare the whole set for each source and each link name, and the set is larger now. Measure one call with 8 configured sources of 5,000 sensitive values and 50 links, before and after, and put both times in the Outcome.

## Out of scope
- `JsonTreeScrubbingEngine`, `SourceRecordWalker` and the validators: no change.
- The names of properties as sensitive values: an open item since 403, for both kinds of source.
- Values between two calls, and between two links of a bulk follow.
- Naming the field or the other source in the audit: it could tell more than the refusal should.
- 281 writes the changelog and the migration page. Put these lines in the Outcome:
  - Changelog, Security: "In 0.8.0, a value that a configured JSON source declares sensitive could be shown by another source of the same call that declares it non-sensitive. It is now refused there, in single, batch and follow calls, as it already was for Java-first sources."
  - Changelog, Changed: "`ScrubbingEngine` gains `prohibitedValues`. An engine of your own that wraps `ConfiguredJsonScrubbingEngine` must pass it on, or calls to configured sources are refused with `RAW_VALUES_UNKNOWN`. A configured response over the size caps now refuses the whole call."
  - Migration: "If a source is `REFUSED` with `VALIDATION_FAILED` after the upgrade, two sources may declare one value differently. Ask it alone with `targetSources`; if it answers, declare the field alike in both. Short values count too: a sensitive `true`, `1` or country code refuses every source of the call that shows the same one."
- **Never beside 345:** it edits `DefaultContextOrchestrator` too. Run one after the other; the second starts from a `main` that has the first. The same holds for 348 and 389, which edit that class, and for 281, 349, 358, 359 and 398, which edit the same pages or the register. 281 must wait for this task.

## Outcome

Landed 2026-12-29, verified at `0b5e3ca0`. The whole verify ran at `ea218875` (7,933 tests, 0 failures, 0 errors, 42 skipped) and was carried over to the head by a narrow run, because only documents and two blank lines changed after it. One fix round, wording only. Two full reviews at high effort found no P1 or P2, and acceptance is approved.

### What was built
- `ScrubbingEngine.prohibitedValues(String, Object)`, default empty; marker `core.spi.EngineReadRecord`, carried by `ConfiguredJsonPayload`.
- `DefaultContextOrchestrator.prohibitedBy` is the only caller of `SourceValues.prohibited` in that class. It unites the set by class with the engine's answer, and refuses with `RAW_VALUES_UNKNOWN` at `$` for a marked record with no answer. Both collection sites call it with the real source name.
- `ConfiguredJsonScrubbingEngine.prohibitedValues`: the engine's caps first (`SourceTree.of`), then the catalogue's values, then every scalar at a mismatch, or uncovered and not under an undeclared key. No catalogue: every scalar. Other records go to the delegate. Class comment corrected.
- `JsonPathCoverage.Visitor`: two overloads that also get the node.
- `SourceValues.addScalars` is now public.

### Invariants
- A set of raw values is complete or the whole call is refused: no partial set is used.
- Values are collected before a record's scrub and outside its `catch`, so a refused source keeps them.
- The walk never stops early, also after an undeclared key.

### Fails without the change
- With only the orchestrator put back to `main`: 52 of 87 tests of `CrossSourceRawValueTest` fail. In the matrix these are exactly the 30 cases with a configured A; the 30 with a Java-first A pass.
- Before the engine method existed: all 17 tests of `ConfiguredJsonProhibitedValuesTest` failed (red run).
- Before the orchestrator change: 40 of the 45 cases then in `UnknownRawValuesTest` failed (38 failures, 2 errors; the errors were a fault in the test's page rig, since fixed).
- The new tests in `SourceRecordProhibitedValuesTest` and `JsonPathVisitorTest` were written together with the signatures and not watched failing on an assertion; the mutations below (`default-*-silent`) cover the visitor.

### Mutations (scratch copy, one at a time, 222 tests each; baseline green)
All AC8 mutations fail a named test, in `CrossSourceRawValueTest`, `ConfiguredJsonProhibitedValuesTest` or `UnknownRawValuesTest`. By group:

| Group | Mutations | Tests failed per mutation |
|---|---|---|
| Collection sites of the orchestrator | class only (both sites), engine's answer instead of the union, alias (both sites), collect after the scrub or inside its `catch` | 2 to 77 |
| Refused sources and items | values dropped for a source refused by the scrub or a validator, or for a refused item | 4 to 5 |
| The engine contract | default answers empty, no refusal for the marker | 9 to 10 |
| The configured engine's answer | no changed shapes, undeclared keys held, removed root fields not walked, no pass to the delegate, caps ignored | 1 to 11 |

"Walk without the removed root fields" can only be seen with a policy that removes a field declared non-sensitive: with the bundled policy a removed leaf is classified or an identifier, so the catalogue already holds it. The test uses such a policy, and the mutation was simulated by dropping that property before the walk.

A sweep over the rest of the change was killed but for one survivor, the walk stopping at the first undeclared key, which `ConfiguredJsonProhibitedValuesTest.undeclaredKeys` now tests. Adding a container at a mismatch is redundant by construction and was not mutated on its own.

### Test counts
- `CrossSourceRawValueTest` 87 (min 75), `ConfiguredJsonProhibitedValuesTest` 17 (min 12), `UnknownRawValuesTest` 45 (min 24). All pass with `check-counts.sh`, 0 skipped.
- core, validation, orchestration, mcp with everything upstream: green.
- connectors-rest, hazelcast (under the name filter), autoconfigure, server, integration tests (surefire, filtered by package): green, except `PiiLogScanTest.theLinkScansRunWithTheDataPrismLoggersAtTrace`, which always fails under a `-Dtest` filter.
- `examples/starter-yaml`: 3 tests green.
- Architecture tests (freeze included): 141 green, run before the last documentation and test commits.

### Timing
One call, 8 configured sources of 5,000 sensitive values each (removed), 50 links, raw-value and pattern validators; median of the last 5 of 9 runs, host load average 25 to 30 on 12 cores, so rough:
- before (`main`): 252 ms
- after: 852 ms (an earlier run of the changed code: 1,153 ms)
The set was empty before and holds 40,000 values now, and it is prepared once for each source and each link name.

### Fixture newly refused
- `ConfiguredJsonPathDepthTest.refusedByTheScanWithoutTheStartupCheck`: its lambda engine scrubs a configured payload and does not say what is sensitive, so it got `RAW_VALUES_UNKNOWN`. It now answers with an empty set. No assertion changed.

### Frozen lists
- `spi-signatures.txt`: the method and the type `core.spi.EngineReadRecord`.
- `codes.txt`: `call RAW_VALUES_UNKNOWN`.

### Limits
- The check holds within one call: a source asked alone shows what it declares non-sensitive; two links of `follow_bulk` share no values.
- A source that did not answer in time adds no values.
- A value under an undeclared key is not held (OD-405-2); neither are the names of properties.
- A Java-first record over the caps, or one that throws while read, adds only what was read (OD-405-4).
- A Java-first engine with its own resolver must share the orchestrator's (OD-405-5).
- A batch collects twice for each record, and each collection of a configured body reads it several times.

### Lines for 281
- Changelog, Security: "In 0.8.0, a value that a configured JSON source declares sensitive could be shown by another source of the same call that declares it non-sensitive. It is now refused there, in single, batch and follow calls, as it already was for Java-first sources."
- Changelog, Changed: "`ScrubbingEngine` gains `prohibitedValues`. An engine of your own that wraps `ConfiguredJsonScrubbingEngine` must pass it on, or calls to configured sources are refused with `RAW_VALUES_UNKNOWN`. A configured response over the size caps now refuses the whole call."
- Migration: "If a source is `REFUSED` with `VALIDATION_FAILED` after the upgrade, two sources may declare one value differently. Ask it alone with `targetSources`; if it answers, declare the field alike in both. Short values count too: a sensitive `true`, `1` or country code refuses every source of the call that shows the same one."

### Not checked by the implementer
- The whole `./mvnw -B verify` (AC11); the tester ran it, see above.
- Failsafe `*IT` tests, the quickstart modules, `load-test`.
- `PiiLogScanTest` without a filter.

### Review round 1 (head `0b5e3ca0`)
- Fixed f-50fz (register row and architecture: a configured response over a cap refuses the whole call), f-n786 (tools.md: cross-item batch case; the item that shows the value is refused, whichever comes first; source.withheld does not rise) and f-bd1b (blank lines).
- 299 tests in the two test classes and the documentation-reading tests: all green (isolated narrow run).
