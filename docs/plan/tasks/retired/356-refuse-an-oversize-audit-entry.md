# 356 — Refuse a call whose audit entry is too large, and write a reduced entry instead

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354, 355, 373, 382
**Owns:**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/AuditEntryLimitTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/AuditEntryLimitToolTest.java
- data-prism-architecture/src/test/resources/freeze/codes.txt
- docs/plan/design/contract-register.md

## Goal
355 makes the recorder refuse an entry over its cap. Today that would end the call with a generic error and leave no record of it. Answer such a call with a code and no data, and leave a reduced entry that says what happened.

## Context
Line numbers are at 8427d32d.
- 382 edits `contract-register.md` first.
- docs/plan/specs/2026-12-25-audit-entry-size.md section 3. Decided: OD-AS-1 (a).
- Both paths audit twice, on a denial and on success: `buildContext` at :347 and :376, `follow` at :785 and :805. A failed denial audit becomes `DenialAuditFailedException`, which the tools answer as `AUDIT_UNAVAILABLE`.
- The metrics for withheld sources and released links are counted before the success audit (:367 to :375 and :797 to :804).
- `<source>:<refused>`, `<target>[<i>]:<refused>` and `merged:<refused>` all end in `:<refused>`. `names`, `catalog` and `link` have no colon. Every other key is a field.
- `REFUSED:AUDIT_ENTRY_TOO_LARGE` fits the grammar of `AuditEvent.isValidAction`, so older readers accept it.
- 340 changes the same paths next. 341 writes the events of a batch after its outcomes are final, and needs the same step for each item. Make it one method that takes an entry and says what was recorded.
- A test sets a small cap with the constructor of 355.

## Contract
| Case | Result |
|---|---|
| the call would be allowed, its entry is over the cap | reduced entry with `DENY:AUDIT_ENTRY_TOO_LARGE`; the caller gets that code and the `correlationId`, no data |
| the call is already denied, its entry is over the cap | reduced entry with its own `DENY:<code>`; the caller gets that code |
| the reduced entry cannot be written, or is over the cap too | `AUDIT_UNAVAILABLE` |
| any other failure of an audit write | as today |

The reduced entry has every fixed field, `sourceSystems`, the keys without a colon, every key that ends in `:<refused>`, and `entry` with the value `REFUSED:AUDIT_ENTRY_TOO_LARGE`. It has no field key at all. `merged:<refused>` is not added for this refusal.

## Acceptance
- [ ] AC1 An allowed call over the cap returns no data and writes one entry, the reduced one. The refusal carries the entry's `correlationId`. The audit file verifies, keyed and unkeyed.
- [ ] AC2 The reduced entry holds exactly what the contract names, with a refused source and an answered one in the call.
- [ ] AC3 A denied call over the cap keeps its code and gains only the marker.
- [ ] AC4 `follow` and `compare_entity_sources` behave as `get_entity_context` does, denied and allowed.
- [ ] AC5 A reduced entry that cannot be written answers `AUDIT_UNAVAILABLE`, for an allowed call and for a denied one. A test covers a sink that fails and a cap below the reduced entry.
- [ ] AC6 After a refusal the next call is audited normally.
- [ ] AC7 An approved call refused this way has used its approval. A retry without a new one is refused.
- [ ] AC8 The reads stay charged, as for `RESPONSE_TOO_LARGE`.
- [ ] AC9 `dataprism.audit.entry.too_large` counts once for each reduced entry, and an allowed call refused this way counts one `dataprism.privacy.failclosed`. Withheld sources and released links are counted after the audit write, so this call counts none.
- [ ] AC10 One WARN gives the code, the size, the cap and the `correlationId`. No log line or exception holds a field name, a source name or a value of the entry.
- [ ] AC11 `codes.txt` gains `call AUDIT_ENTRY_TOO_LARGE` only. The register has the code and the disposition key. No existing assertion is edited.
- [ ] AC12 In a scratch copy each mutation fails a named test: the response returned after the reduced entry; some field keys kept; the denied call's code replaced; the metrics counted before the write.
- [ ] AC13 `./mvnw -B verify` passes.

## Checks
- `orchestrator` test — AC1, AC2, AC3, AC4, AC5, AC6, AC8, AC9, AC10
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=AuditEntryLimitTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*AuditEntryLimitTest.xml`
  min-passing: 16  max-skipped: 0
- `tool` test — AC1, AC5, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=AuditEntryLimitToolTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*AuditEntryLimitToolTest.xml`
  min-passing: 4  max-skipped: 0
- `lists` read — AC11, AC12
  how: no existing test class is in the diff; the lists hold only the additions named; the Outcome names the failing test of each mutation.
- `verify` command — AC13
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- An allowed call whose ordinary entry cannot be written answers a generic error today. That is an open owner decision (`docs/plan/PLAN.md`, the 0.7.1 section) and stays.
- Batch items: 341. The key: 357. `docs/tools.md` and the other pages: 359.
- An estimate of the size before the reads.

## Outcome

Landed 2026-12-29, verified at `c55b4b2d`. Three code reviews at high effort and two fix rounds, both for tests with no fault found in the production code, then clean; acceptance is approved. The whole verify ran 7,080 tests with 0 failed and 42 skipped at `c056c939`. After it one test class changed, and the narrow run passed at the head. 337 and 356 were not run together before the merge; CI does that on the record pull request.

A call whose audit entry is over the recorder's cap now returns `AUDIT_ENTRY_TOO_LARGE` and no data, and a denied call keeps its own code. A reduced entry is written in place of the full one. Withheld sources and released links are counted after the success audit write. The task also corrected 339-1, a citation in `contract-register.md` from the outside review of PR 339.

Limits:

- For `follow` the refusal is tested at the orchestrator and not through the tool.
- The cap (4 MiB) cannot be configured until 357.
- No test guards that the reduced entry drops a colon-free key other than `names` (`link`, `catalog`); no real call reaches it. The order of `LINKS_OMITTED` is not asserted, and no criterion names it.

Mutations (AC12 and the review rounds), each in a scratch copy, and the tests each failed:

- The response returned after the reduced entry: eight tests, including `anAllowedCallOverTheCapReturnsNoDataAndTheFileVerifies`.
- Some field keys kept: eleven tests, including `theReducedEntryHoldsTheFixedFieldsSourcesAndOnlyTheWholeCallKeys`.
- The denied call's code replaced: three tests, including `aDeniedCallOverTheCapKeepsItsCodeAndGainsOnlyTheMarker`.
- The metrics counted before the write: `onlyTheReducedEntryIsCountedAndNoLinkOrWithheldSourceIs` and `aFollowKeepsTheKeyOfARefusedItem`. The `LINKS_ISSUED` loop of `follow` moved before the success audit: `aFollowOverTheCapCountsNoLink`.
- A fixed field of the reduced entry emptied or `entityType` replaced: the `theReducedEntryHolds...` test. A WARN without the size, with the cap as the size, or naming the principal: `oneWarningNamesTheSizes...`.

`AuditEntryLimitTest` has 27 tests and `AuditEntryLimitToolTest` 5, none skipped.

Changelog lines for 281: under Added, a call whose audit entry is over the cap answers `AUDIT_ENTRY_TOO_LARGE` with no data and writes a reduced entry (`DENY:AUDIT_ENTRY_TOO_LARGE`, `entry=REFUSED:AUDIT_ENTRY_TOO_LARGE`, no per-field keys). Under Changed, withheld-source and link metrics are counted after the success audit write, so a call whose write fails counts none. No migration line.
