# PLAN cut, 2026-12-29 (second: done items and two open follow-up lists)

Moved verbatim from `docs/plan/PLAN.md` when 370 and 371 were recorded. Block 1 is done. Blocks 2 and 3 are still open: they were moved for room, and PLAN.md points here.

## Block 1: done items

- 369 landed 2026-12-29, so 341 is off hold on it (both edit `SourceFanOut.java`).
- 249-4 (Low) is settled in the archived task's Outcome (the orchestrator's commit `e55f9010`); no follow-up.
- f-te85 (P3): the two contract-register rows it named are updated in this record (`NESTED_FIELD_NOT_STRUCTURED` now lists the undeclared form; `JSON_PATH_TOO_MANY_OBJECTS` names the count), so the finding can close.

## Block 2: open

##### 260 and 261 follow-ups (PR #240 and PR #239, 2026-11-10)

Open items from the external reviews, none blocking. The review text is not on GitHub; it comes from the owner's pasted reviews and the task files (`tasks/retired/260-*.md`, `tasks/retired/261-*.md`).

- 213 owns the `FREE_TEXT_RECOGNISED`, `FREE_TEXT_RECOGNISER_FAILED` and `PAUSE_DOCUMENT_*` codes: they are in task 260's `codes.txt` and on no user page until 213 documents the FREE_TEXT actions and the pause document. `NOT_PENDING` is internal (mapped to `APPROVAL_NOT_PENDING`); `INVALID_SOURCE_NAME` is 0.9.
- 306: captured `follow` and `_links` examples need a links-enabled fixture (successor to the 261 deferral). Moved to 0.9.0 (D4, 2026-11-13).
- 240-6: a reverse SPI check would freeze the 11 public types that are not in register 7.1 (for example `Chainable`, `LinkAttemptLimiter`, `ClusterWideLinkAttemptLimiter`). The register section 7.1 must list those types first; the register is outside 260's Owns.
- 240-8 (Low, `codes.txt:157`): wrong surfaces: `INVALID_TOKEN_REQUEST` is the demo issuer, `EXPIRED` never reaches a client, `PAUSE_DOCUMENT_*` are log prefixes, verifier verdicts are marked not-a-code. Fix: relabel each.
- 240-9 (Low, `MapNamesFreezeTest.java:5`): unused imports `IOException` and `Arrays`. Fix: remove them.
- 240-10 (Low, `MapNamesFreezeTest.java:32`): name fields off the suffix convention are skipped silently. Fix: fail on any unclassified static field valued `dataprism.*`.
- 240-11 (Low, `OperatorEndpointsFreezeTest.java:33`): endpoints are scoped by source directory, so an `/operator` mapping elsewhere is not frozen. Fix: scan all modules for paths starting `/operator`.
- 240-12 (Low, `SingleWordCodesFreezeTest.java:42`): the still-exists direction accepts the word anywhere, comments and resources included. Fix: restrict to the operator file set, comments stripped.
- 240-13 (Low, `SpiSignaturesFreezeTest.java:45`): exact package match drops `audit.sink`, `audit.checkpoint` and `audit.format`, contrary to the Javadoc. Fix: add the packages or correct the Javadoc.
- 240-14 (Low, `SpiSignaturesFreezeTest.java:88`): the `URLClassLoader` is parent-first and never closed; without `-am` stale SNAPSHOT jars can pass a change. Fix: child-first loader in try-with-resources, or fix the Javadoc.
- 240-15 (Nit, `EnumVocabularyFreezeTest.java:77`): `enumsInMainClasses` duplicates `MainSources.mainClasses`. Fix: reuse it.
- 240-16 (Nit, `SpiSignaturesFreezeTest.java:144`): only `Retention` and `Target` are pinned; `Inherited`, `Repeatable`, `Documented` changes pass. Fix: record every `java.lang.annotation` meta-annotation.
- 240-17 (Nit, `ToolsListGoldenTest.java:12`): imports out of order. Fix: reorder.
- 240-18 (Nit, `enums.txt:45`): the `TrustedNetwork.Verdict` note names `MemberInterfaceCheck`; the mapping is in `PrivacyCluster:668`. Fix: correct the note.
- 240-19 (Nit, `operator-endpoints.txt:3`): the error controller is frozen as two identical lines, losing the `produces` difference. Fix: include `produces` in the line.
- 240-20 (Low, `CodeSetFreezeTest.java:50`): concatenated codes need an area passed to `usableId` or `ref`; a new concatenation site with another helper yields no codes, silently. Fix: fail when a file has a SUFFIX match and no AREA match.
- 260 round-1 P3: `OperatorEndpointsFreezeTest` keeps only the first path of a multi-path mapping, records a constant path as empty, and can mistake Javadoc text like "class <word>" before a class-level `@RequestMapping` for a method mapping (none occurs today). `CodeSetFreezeTest`'s E2 pattern misses `enum Code implements X {`.
- 260 notes: unused imports in `MapNamesFreezeTest`; `EnumVocabularyFreezeTest` duplicates `MainSources.mainClasses()`. No automated test ties the operator surface in `codes.txt` to what the controllers return (240-3 added the lines by hand).
- 239-8 to 239-20 (Lows, docs, PR #239 round 3): `docs/audit.md:330` `AUDIT_RETENTION_FAILED` is a fallback, a JSON listing failure is `DELETE_FAILED`, and `ANCHOR` means nothing further is deleted (239-8); `docs/configuration.md:1062` alias rule 5 also forbids a source name, adapter class name or base-url host (239-9); `docs/extending.md:256` an `IllegalArgumentException` from `description()` is `INVALID_SOURCE_DESCRIPTION` rule 4 (239-10); `docs/migration-0.8.md:10` the CHANGELOG `[Unreleased]` omits page approval, the audit-sink thread, the trusted-network rule and the paging codes (239-11); `docs/migration-0.8.md:115` and `docs/tools.md:142` say eight status codes, `SourceOutcome.Status` has seven (239-12); `docs/multiple-instances.md:140` `PUBLIC_MEMBER_INTERFACE` fires only for an address beyond the private and trusted ranges (239-14); `docs/operations.md:101` a link key equal to the cluster or name key is refused with `CLUSTER_KEY_SHARED` or `NAME_KEY_SHARED`, not `LINK_KEY_SHARED` (239-15); `docs/operations.md:122` a retired key id reaches the client as `LINK_INVALID`, `LINK_UNKNOWN_KEY` is only the audit reason (239-16); `docs/tools.md:458` the catalog input schemas lack `additionalProperties: false`, so a typo returns everything (239-17); `docs/tools.md:515` expired, filter-mismatch and catalog-change page-link refusals are uncounted (239-18); `docs/tools.md:642` `items` and `itemsTruncated` leave out deadline truncation and that refused items are dropped (239-19); `docs/tools.md:649` `LINK_ATTEMPTS_EXHAUSTED` also fires when the limiter is full, and a locked caller's valid links are refused but not counted (239-20). 239-13 is under "Untasked security follow-ups".
- 239-21 to 239-24 (Nits): the duplicate CHANGELOG line; the incomplete `KeyResolutionException` list in `docs/extending.md:302`; "1.0" where `docs/operations.md:16` should say 0.8; the "two calls" example at `docs/tools.md:523`.
- Not documented because they do not exist in 0.8: the proposed-0.9 codes `BATCH_*`, `BULK_*`, `INVALID_SOURCE_NAME`, `ENTITY_MODEL_NOT_AVAILABLE`. The design documents still reference `SKIPPED_OVER_LIMIT`.
- Items elsewhere in this file that name 261 as owner (for example the 228 "Design-doc facts", the 249 documentation list and the plain-Java `McpSdkLogPin` note) were not itemised in PR #239's Outcome; check them against the pages before relying on them being done.

## Block 3: open

##### 263 Part A follow-ups (PR #243 review, 2026-11-11)

Open Lows and Nits from the owner's review (round 4) and our code reviews; none blocks. Security items are under "Untasked security follow-ups". 243-45 to 243-49, 243-52 and the dirty-flag note were fixed by 307 (landed); the rest are untasked. Paths are under `load-test/` (`soak/` for scripts).

- Scripts (Low): 243-16 `common.sh:44` the health probe read has no timeout, and `wait_joined` calls it (use `read -t 5`); 243-17 `fault-clock-skew.sh:25` leaves the member skewed, and the undo names `dc` (restore after `SKEW_SECONDS`, wait ready); 243-18 `probe-startup-refusals.sh:19` infers a refusal from a log line (also require not ready or not running); 243-35 `capture-member-port.sh:64` hides tcpdump read errors (treat 0 packets with a pcap as not run); 243-36 `fault-network-partition.sh:22` silences a failed reconnect and never checks the address (check `ip`, note a restore failure); 243-37 `soak-three-member.json:10` `subjectPool` is ignored in target mode but recorded (remove or refuse).
- Harness code (Low): 243-22 `TargetTokens.java:52` mint ignores `lifetime` (use `lifetime.toMinutes()`); 243-33 `LoadDriver.java:122` `shutdownNow` does not await the sampler, so final rows can duplicate or arrive out of order (`awaitTermination`); 243-34 `ResultAggregator.java:89` no-mix scenarios get empty hourly rows (record under `entityContext` or skip); 243-38 `pom.xml:37` `spring-boot.version` is copied by hand (pass in or check); also `Scenario.java` target mode still records `sourceLatency`, and the pom's empty `-Ddataprism.version=` passes the enforcer (add `<regex>.+</regex>`).
- Docs and workflow (Low): 243-24 `load-test.yml:18` the three-member choice needs the overlay and the workflow does not say (comment: self-hosted with overlay); 243-25 `soak-0.8.md:73` FAILED causes are per run with no per-member "Resolving class" table (add Hour and a per-member table); the README's manual `docker compose up` bypasses `dc`'s running-image guard (`pull_policy: never` still prevents pulls), and kill, start and restart do not go through `up` (a FINDING only); PR #243's Outcome lacks run durations for kill-restart, kill-owner-and-backup and roll-all (AC19 wording).
- Nits: 243-27 `LoadDriver.java:109` inline fully qualified names (import); 243-41 `pom.xml:35` comment orphan break and long line; 243-42 `fault-full-restart-key-change.sh:24` the guard accepts 32 characters where 64 hex are required (validate before stopping); 243-43 `LoadDriverMixedCallTest.java:26` static mutable `CLOCK` (per test); 243-50 `LoadDriver.java:324` mixed `||` and `&&` without parentheses; 243-51 `ResultWriter.java:33` the five-argument overload is used only by tests (remove).
