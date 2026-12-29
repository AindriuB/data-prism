# 383 — Cap the bytes of one source value, not only its nodes

**Repo:** .
**Release:** 0.9.0
**Depends on:** 379
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/SourceRecordWalker.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/SourceTree.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/SourceTreeByteCapTest.java *(new)*
- docs/architecture.md

## Goal
OD-291-2 (b) decided this on 2026-10-27 for 0.8.x and nobody filed it. A source value may have at most 1,000,000 nodes, but one string or byte array counts as one node whatever its size. Count the size too, and refuse that source with the same code. It refuses values that are accepted today, so it belongs before the freeze.

## Context
Line numbers are at 1ca392c2; 379 changes this file first.
- `MAX_NODES` (:88), `count()` (:649) and `capReached()` (:669) are the shape to follow. The strict walk refuses with `SOURCE_TREE_TOO_LARGE`. The lenient walk stops.
- The decision covers `byte[]` and `char[]` leaves, the bytes of a `BinaryNode` and the lengths of strings.
- The read clones a binary array, so the check has to come before the copy.
- `docs/architecture.md:222-236` says that the node cap is not a memory limit. That stays true: walks run side by side, and an adapter has already built its own value.

## OD-383-1 (decided, coordinator, 2026-12-27): the size of the cap
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
The cap is fixed at 67,108,864 units for one source value. A unit is one byte of a binary value or one `char` of text, map keys included. That is 128 times the default whole-call response limit and four times the largest one the load scenarios use, so a value over the cap could not be returned whole under either limit. Two kinds of value are accepted today and refused from now on: one whose large part is redacted or removed, and one under a response limit raised above 64 MB.
- Rejected: a setting. The node cap is not one either.

## Acceptance
- [ ] AC1 A value at the cap is read; one unit more refuses that source with `SOURCE_TREE_TOO_LARGE` at `$`. The other sources of the call still answer.
- [ ] AC2 Each kind of leaf that the decision names counts, and so do map keys. Many small strings count together.
- [ ] AC3 A binary value over the cap is refused before it is copied.
- [ ] AC4 The lenient walk stops at the cap and refuses nothing by itself, as it does for nodes.
- [ ] AC5 The sum cannot overflow.
- [ ] AC6 The refusal text holds no value and no size.
- [ ] AC7 `docs/architecture.md` names both caps and still says that neither is a memory limit.
- [ ] AC8 In a scratch copy each mutation fails a named test: `>=` for `>`; the check after the copy; map keys not counted.
- [ ] AC9 No list under `freeze/` is in the diff, and `./mvnw -B verify` passes.

## Checks
- `cap` test — AC1 to AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core -am test -Dtest=SourceTreeByteCapTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*SourceTreeByteCapTest.xml`
  min-passing: 9  max-skipped: 0
- `read` read — AC7, AC8
  how: the diff and the Outcome.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `dataprism.limits.max-source-response-size` (345), which bounds what is returned and not what is read.
- The changelog line, and the `SOURCE_TREE_TOO_LARGE` row of `docs/tools.md`, which says that the cap counts nodes and not bytes: put both in the Outcome for 281. 382 owns that page in this wave.

## Outcome

Landed 2026-12-29, verified at `323671be`. One fix round, for missing tests and one wrong comment, then a clean review; all reviews ran at high effort and acceptance is approved. The whole verify ran 7,034 tests with 0 failed and 42 skipped at `0906f224`. After it only tests and one comment changed, and the narrow run passed at the head. It was not run together with 380; CI does that on the record pull request.

One source value is capped at 67,108,864 units: one byte of a binary value or one `char` of text, map keys included. Past it the source is refused with `SOURCE_TREE_TOO_LARGE` at `$`. Counted: `String`, `char[]`, `byte[]`, `ByteBuffer`, enum names, other JDK leaves written as text, map keys (a `byte[]` key by its bytes), `StringNode`, `BinaryNode` and `ObjectNode` keys.

Limits:

- Numbers are not counted, so a huge `BigInteger` or `BigDecimal` is one node. Booleans and record component names are not counted either.
- The text of a JDK leaf that is not binary, and of a map key that is not a `byte[]`, is counted after it is made.
- No test sends an oversized value through the orchestrator (AC1, the other sources still answer). The refusal takes the same code and path as the node cap, whose `SourceTreeNodeCapRefusalTest` passes.

Mutations in a scratch copy, and the tests each failed:

- `>=` for `>`: the boundary test for all 12 kinds, `lenientStops` and `lenientCollectionStops`.
- The check after the copy: `refusedBeforeTheCopy`.
- Map keys not counted: the boundary test for `MAP_STRING_KEY`, `MAP_ENUM_KEY`, `MAP_BYTE_ARRAY_KEY` and `OBJECT_NODE_KEY`, `lenientKeepsEarlierEntries` and `refusedBeforeTheCopy`.

Fix round, at the head, `SourceTreeByteCapTest` 19 of 19 green unmutated: removing the lenient-collection size check of a `byte[]` map key failed `refusedBeforeTheCopy`; removing that of a `String` key, an enum or a text leaf each failed `lenientCollectionChecksEachSize`, one failure each. The sum is a `long` checked at every addition, covered by `sumCannotOverflow`. No list under `freeze/` is in the diff.

The `SOURCE_TREE_TOO_LARGE` row of `docs/plan/design/contract-register.md` and the adapter paragraph of `docs/extending.md` were brought up to date in the record commit.

For 281, CHANGELOG: "A source value of more than 67,108,864 bytes of binary and characters of text, map keys included, is now refused with `SOURCE_TREE_TOO_LARGE`, including one whose large part would have been redacted or removed and one under a response limit raised above 64 MB."

For 281, `docs/tools.md` wording for the `SOURCE_TREE_TOO_LARGE` row: "The source value has more than 1,000,000 nodes, or more than 67,108,864 units (bytes of binary values and characters of text, map keys included). That source alone is refused. Neither cap is a memory limit."

Follow-up: f-xf17 (P3), three mutants survive; the code is right.
