# 340 — Truncate an over-large source with a page link, and let `follow` read the next page

**Repo:** .
**Release:** 0.9.0
**Depends on:** 336, 338, 356, 373, 376
**Owns:**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/OrchestrationOptions.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/LinkBuilder.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/LinkFollower.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/CollectionPages.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/CollectionTruncationTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/ResponseLimitsTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/AuditEntryLimitTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/CollectionPageFollowTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/CollectionPageLeakTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/FollowSizeTest.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/FollowTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/GetEntityContextTool.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ResponseLimitRefusalTest.java

## Goal
Today one source with a long history refuses the whole call. With links on, cut that source after it has been scrubbed and validated, mark the cut, and seal a link that continues it. `follow` accepts that link, reads the source again and returns the next records. A source that cannot be cut is refused alone, and the others still answer.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md sections 3.2 and 4. Decided: OD-B12 (re-read and slice, drift refused, no marker without a `next`), OD-B13, OD-B18 (a per-source refusal replaces the whole-call one; the whole-call cap stays as the backstop).
- `buildContext` (:200), `scrubAndValidate` (:568), `followChecked` (:823), `followFinish` (:998). `issueLinks` reads the raw record, so it must be told which records were kept.
- The raw tree for a fingerprint comes from where `LinkBuilder.collect` takes it: `scrubber.chainableView`, else `SourceTree.of`. A configured JSON source nests its body, so the class path alone reads the wrong tree.
- `LinkFollower.authorise` accepts `DIRECT` and `TRANSLATED` and checks the live target and declaration. A page link gets the same live checks.
- `LinkReason.ORIGIN_DRIFT` exists and nothing uses it.
- From 336: the `max-length` floor stays 616 and the worst-case page link is 768 characters, so a configured `max-length` under 768 omits such a link as `TOO_LONG`.
- `DefaultContextOrchestrator.linkNode` writes `namespace` always, and a page link has none.
- A page link, a real key or a record value never goes into a log, an audit value, a metric or an exception.
- What 338 built (landed 2026-12-26). `SourceTruncation.page(tree, path, offset, pageSize, bounds)` answers `Page(entity, kept, last, cuts)`, `NoSuchArray` or `CannotCut(code)`. `cuts` is in path order and has no `next` yet. Build `PageInfo(path, offset, kept, last)` from the requested path and offset and from `kept` and `last`. The cut whose path is the paged array continues at the requested offset plus its `cut.kept`, and its `omitted` counts only the records after the page. Every other cut is a nested array that continues at offset `cut.kept`, with its path in the source's indexes. An offset at or past the end of the array can answer an empty last page, so the boundary check cannot rely on `page` to refuse it. `ResponseSize.add` is public.
- An array with one null or non-object element is not an array of objects for the cutter, so a source over a cap with such an array is refused (338 f-n3aj).

## OD-340-1 (decided (a), owner, 2026-12-25): the per-source caps while links are off
Links are off by default. The design says that nothing is then cut and that an over-large source is refused, but not which cap decides. With the default of 60 records, a source with 61 to 500 records, which 0.8 returns, would be refused in every default installation.
- **(a), chosen:** while links are off the per-source caps do not apply. A source is refused alone only when it passes the whole-call caps by itself.
- **(b):** the per-source caps always apply. A default installation loses every answer of more than 60 records until links are on or the cap is raised.

The criteria below follow (a).

## Contract
| Case | Result |
|---|---|
| Root read or direct follow, links on, over a per-source cap, every cut array can get a `next` | cut, marked, `ANSWERED` |
| The same, but one `next` cannot be sealed (key or link too long, no scope end), or the cutter says it cannot be cut | the source is `REFUSED` whole; the audit has `<source>:<refused>` = `REFUSED:TOO_MANY_RECORDS` or `REFUSED:RESPONSE_TOO_LARGE` |
| An item of a translated follow over a per-source cap | that item is `REFUSED`. A page link would have to seal a key the resolver returned, which OD-B20 forbids |
| `compare_entity_sources` | unchanged: it returns no entity and carries no links |
| Every source that answered is refused | the call is refused with the first code, as today |
| The response is still over a whole-call cap | `TOO_MANY_RECORDS` or `RESPONSE_TOO_LARGE` for the call, as today |

The boundary fingerprint is over the raw tree cut at the boundary, serialised with sorted keys, counts and length prefixes. For each array on the path, outermost first, it covers every record ahead of the path's index, whole, and then the record at that index without the array through which the path leaves it (removed by its steps, not by its name: it may sit inside plain objects). For the paged array it covers every record ahead of `offset`, whole. The root's own fields and its other arrays are not in it, and at offset 0 of a top-level array there is none, because nothing is ahead of it. One running pass per read, not one pass per link.

## Acceptance
- [ ] AC1 Order: scrub, validate, cut, then links, then the final check over trees, markers and links. A record the validator refuses makes the source `REFUSED` even when it lies past the cut.
- [ ] AC2 Each row of the contract table has a test. In the refused rows the other sources still answer.
- [ ] AC3 `_links` holds links only for kept records, and `field` indexes into the `entity` returned.
- [ ] AC4 Following every `next`, also those of nested arrays, returns every record once, in the source's order. The last page of an array has `last: true` and no marker for its path; it may have markers for arrays nested in its one record. The result is the usual `follow` envelope with one source, whose `entity` holds only the collection under its ancestors.
- [ ] AC5 A page read is one ordinary read: one read charged to the same subject counter as the first read and to the scope total, the whole record scrubbed and validated again, one audit event with `tool` `follow`. A root page link goes through the identity resolver again.
- [ ] AC6 A collection that changed at or ahead of the boundary, or a missing boundary record, is `LINK_INVALID` with `link` = `REFUSED:LINK_ORIGIN_DRIFT`, not counted by the limiter. A change behind the boundary shows up in the later page.
- [ ] AC7 A page link is refused as every invalid link is: in another scope, for another caller, expired, for a target no longer permitted or no longer declaring the namespace, and in `list_sources`. The client text is byte for byte the same each time.
- [ ] AC8 With links off no result has a marker, and a source over the per-source caps answers as in 0.8. One source that alone passes a whole-call cap is refused alone.
- [ ] AC9 No response, log line, audit event, metric or exception of a truncated or paged run holds a raw key, a raw record value or a page token outside its `next` (every logger at TRACE; the test opens the token with the test key and finds the key only there). A failing scan writes what it read to `logs/`.
- [ ] AC10 The descriptions of `get_entity_context` and `follow` tell the agent that `_truncated` means a partial collection and that its `next` goes to `follow`. No schema changes, so the golden file does not.
- [ ] AC11 In a scratch copy each mutation fails a named test: cut before validating; a marker without a `next`; links for omitted records; no drift check; the page read not charged.
- [ ] AC12 `./mvnw -B verify` passes.

## Amendments
- 2026-12-26, owner decision 1a on 338: a page returns a first record that does not fit whole alone, with its nested arrays cut and marked. AC4 follows the nested `next` links too, and `last` is about the paged array only.
- 2026-12-29, orchestrator: `AuditEntryLimitTest` joins `Owns` for the size in its `denyOnSize()` only. The test needs a refusal of the whole call by size. With a cap of 1 byte each source is now refused alone (OD-B18, AC8), so the cap becomes 60: each source passes it alone, and the response does not. No assertion and no criterion changes.
- 2026-12-29, orchestrator, on the first review. (1) f-dk81: the fingerprint of a nested array covers its enclosing records at every offset, not only at 0. Without it a page could show the records of another parent, which AC6 forbids. It adds a refusal: a page of a nested array is also refused when its parent record changed. (2) f-xcxb: a page link in a marker is a sealed link, so `dataprism.links.issued` counts it, as the register says. (3) f-28t4: only an `ANSWERED` page result carries `_page`; the design is corrected, not the code.
- 2026-12-29, orchestrator, on the second review and a design pass (f-4qng): the fingerprint covers everything ahead of the boundary, not the record next to it. AC6 asks that a collection that changed at or ahead of the boundary is refused, and the old Contract line did not do that: a change at record 3 of a page at offset 60 passed, and so did parents without own fields that changed places. It replaces point (1) of the line above and adds refusals only. The cost: a page is also refused when an earlier record, an earlier parent or a sibling array of the parent changed, so a source whose earlier records change all the time may have to be read again from the start. A change behind the boundary or of the root's own fields still passes. What cannot be noticed: two parents that changed places while everything ahead of the boundary is equal.
- AC11 gains the mutations that leave out: an earlier record of the paged array; the records of an outer array ahead of the path's index; the siblings in the enclosing record.

## Checks
- `truncate` test — AC1, AC2, AC3, AC8
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=CollectionTruncationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*CollectionTruncationTest.xml`
  min-passing: 14  max-skipped: 0
- `page` test — AC4, AC5, AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=CollectionPageFollowTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*CollectionPageFollowTest.xml`
  min-passing: 18  max-skipped: 0
- `leak` test — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=CollectionPageLeakTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*CollectionPageLeakTest.xml`
  min-passing: 3  max-skipped: 0
- `text` read — AC10, AC11
  how: the two descriptions say it; `tools-list.json` is not in the diff; the Outcome names the failing test of each mutation.
- `verify` command — AC12
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The two configuration keys (345). Until then the caps are the `RequestLimits` defaults.
- Paging inside an adapter: after 1.0 (OD-B12). Group links: 348.
- Audit-entry size and per-source authorisation by role: both designed separately. This task writes the existing audit format and asks `SourceVisibility`.

## Outcome

Landed 2026-12-29, verified at `57a5c16a` after three fix rounds and a design pass; the fourth review, at high effort, was clean and acceptance approved (12 of 12). The whole verify ran at `cef07dbd`: 7,198 tests, 0 failed, 42 skipped. After it only two test classes changed, and all orchestration tests with their upstream modules passed at the head (orchestration 699, 1 skipped).

**Changelog line** (281 writes `CHANGELOG.md`; 349 documents the behaviour). With links on, a source over a per-source cap is cut, marked `_truncated` with a `next` that `follow` accepts.

**Migration line.** A source over its caps that cannot be cut is refused alone (`REFUSED:TOO_MANY_RECORDS` or `REFUSED:RESPONSE_TOO_LARGE` in the audit) instead of refusing the whole call; this also applies with links off to one source that alone passes a whole-call cap.

**Limit lines** (281 and 349).

- Markers are sized with the 768-character worst-case link.
- `next` links are counted in `LINKS_ISSUED` (`dataprism.links.issued`).
- An array the cutter or the name rule rejects refuses the source with the cutter's code (`RESPONSE_TOO_LARGE`).
- A page is refused (`LINK_ORIGIN_DRIFT`) when anything ahead of its boundary changed, including an earlier record, an earlier parent or a sibling array of a parent, so a source whose earlier records change all the time may have to be read again from the start. A change behind the boundary, or of the root's own fields or other root arrays, still passes.
- Two parents that changed places while everything ahead of the boundary is equal answer with the current records. A test pins this.

**Cost measured** on a 3.0 MB raw tree (80 records of 400 nested records), sealing only, median of 20 runs: 1 link 205 ms, 80 links 230 ms.

**Mutations** (scratch copies, one at a time). Each mutation below failed a named test.

| Group | Examples of failing tests |
|---|---|
| The five of AC11: cut before validating, a marker without a `next`, links for omitted records, no drift check, the page read not charged | `aRecordTheValidatorRefusesPastTheCutRefusesTheSource`, `aKeyTooLongForAPageLinkRefusesTheSourceAlone`, `linksAreIssuedOnlyForKeptRecordsAndIndexIntoTheEntity`, `aChangeAtTheBoundaryIsDrift...`, `aPageReadIsChargedToTheScopeTotal` |
| What the fingerprint covers: earlier records, records of outer arrays, siblings in the enclosing record, nulls, types, field names, key order | `aChangeOfAnEarlierRecordIsDrift`, `aParentInsertedInFrontIsDriftWhereTheParentsHaveNeitherAnOwnPartNorASibling`, `anyOtherValueOrFieldNameAheadOfTheBoundaryIsDrift`, `aRawTreeThatOnlyWritesItsKeysInAnotherOrderIsNotDrift` |
| Caps, refusal codes and unsealable links | `aSizeRefusalAtExactlyTheRecordCap`, `aPageWhoseNextCannotBeSealedIsRefusedWithTheCodeOfItsCap` |
| Live checks of a page link and of the read behind it | `aRootPageLinkForASourceThatNoLongerServesTheEntityTypeIsRefused`, `aPageLinkForATargetNowReachedOnlyThroughAResolverIsRefused` |
| Audit, metrics and the inputs of the final check | `aPageReadAuditsItsDispositions`, `theFinalCheckIsGivenEverythingThatLeaves`, `aRefusedCallCountsNoIssuedLink` |
| Nested arrays, plain objects and aliased source names | `anArrayInsidePlainObjectsIsPagedWithTheLinks`, `pageLinksFollowWhereSourceNamesAreAliased` |

The sweep of the last round ran 163 mutations. These survivors have no test, for these reasons (line numbers in `CollectionPages` at `cef07dbd`):

- `:193`, `:196`, `:206`, `located == null` dropped: the same answer follows, from an empty loop or the catch.
- `:242`, `:250`, `:258`, count, index or offset left out of the hash: the chain of each array already depends on the count.
- Tags, counts and length prefixes (`:306` to `:358`): framing only, and no two trees were found that collide.
- `:372` and `:376`, an empty array or non-object elements: `SourceTruncation.page` answers `NoSuchArray` either way.
- `:408`, a stale step: nothing else can match after it.
- `:427`, one of two array tests dropped: it changes only the tree links are read from, where the raw and scrubbed shapes differ.
- `LinkFollower:192`, the eligibility test dropped: an ineligible target has no entity type or a name too long to seal.

**Left open**, in `PLAN.md`: f-pwkw, f-qqpz and f-zax6 (P3), and f-damw for 345. f-hqzv (old wording in the design) was corrected with this record, as were the `LINK_ORIGIN_DRIFT` row of `docs/audit.md`, `design/sealed-links.md` section 3 and the limit text of `docs/configuration.md`.

