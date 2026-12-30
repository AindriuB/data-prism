# History

What was built, newest first. Append-only. Only `scribe` edits this file.

**Read this before redesigning anything.** The `Cost` line on each entry is the
point of the file — it is where the sessions that already tried the obvious
approach tell you what happened.

Do not load this file to find out whether something exists. It grows without
bound. `HISTORY-INDEX.md` carries one row per entry; scan that, then grep this
file for the exact heading it names. Every entry added here gets its index row
in the same commit.

<!--
## YYYY-MM-DD — <what landed>
<Two or three sentences: what it does now that it did not before.>
**Cost:** <what was hard, what was tried and abandoned, what not to retry.>
-->

## 2026-12-30 — 345: the batch, bulk and per-source cap settings can be configured
Brief and Outcome: `docs/plan/tasks/retired/345-bind-batch-bulk-and-source-caps.md`; verified at `27b4973d`. Ten keys under `dataprism.batch`, `dataprism.bulk` and `dataprism.limits` can now be set, and a bad value refuses startup. A caller without `FOLLOW` gets no per-source cut, and `get_entity_contexts` and `follow_bulk` can require approval.
**Cost:** 405 landed after the brief was read, and its `UnknownRawValuesTest` held a caller with no capability, which failed once the cut depended on `FOLLOW`; the file was outside `Owns` and had to be added (OD-345-5). When a change makes behaviour depend on a capability, search every test caller first. Two mutants of the 352-1 count survived until a test for a deadline-cut link was added. The `follow_bulk` approval check reads the `SecurityPolicy` bean only, because `AuthorizationService` shows no policy (f-2j7f).

## 2026-12-30 — 386: tests for the open mutants in the privacy code
Brief and Outcome: `docs/plan/tasks/retired/386-test-surviving-privacy-mutants.md`; verified at `13857f2c`. Eight new test classes cover the open mutants in the scanner, the leak validator, the token source, the source walker and models, the fan-out and `ComparableValues`, with no main source change. Scores went from 85.3% to 91.5% (pseudonymisation), 74.3% to 95.5% (validation), 85.1% to 87.2% (core) and 89.6% to 89.3% (orchestration), and the three untested guards of 378 (f-djdc, f-v5hp) each have a test.
**Cost:** Orchestration's score fell although 14 more mutants are killed: a timeout counts as killed, and how many time out depends on the load of the machine, so compare mutant by mutant and allow for this before 387 sets a threshold. Do not trust an "equivalent" listing made by reading: `SourceModels.walk` 390 and 405 and `Value.toString` were listed and are not equivalent. A mutant in a `ClassValue` can be reported as survived because the tool's JVM keeps the first answer; check it by hand.

## 2026-12-29 — 281: the 0.9 reference pages, migration notes and changelog
Brief and Outcome: `docs/plan/tasks/retired/281-starter-onboarding-reference-docs.md`; verified at `ea875023`. `docs/configuration.md` now says which settings are mandatory and documents the restricted JSONPath grammar, `docs/migration-0.9.md` exists with an example for each breaking change, and `[Unreleased]` covers 273 to 405 as far as they leave a line.
**Cost:** One fix round, eight findings: "mandatory with X" statements that gave a refused start when followed, two wrong path codes, and an upgrade page that told readers to grant the new tools without saying that an approval on the old ones does not cover them. Run each example and each configuration claim; the brief's short forms were wrong in places. Compare every "before" example with the 0.8.0 code: several changes called new or Breaking were already refused by 0.8.0.

## 2026-12-29 — 344: many links can be followed through the `follow_bulk` tool
Brief and Outcome: `docs/plan/tasks/retired/344-follow-bulk-tool.md`; verified at `9add5275`. With links on, a caller with `FOLLOW_BULK` can follow a list of links in one call and gets counts per target and drill-in links, at one permit per link. `ToolAdmission` now refuses a call for two or more permits where an override of the four-argument `admit` would be skipped, which also covers the batch tool of 342.
**Cost:** One fix round. The first rule for that refusal looked only for the four-argument form overridden below the last override of the five-argument one, and let through a five-argument override calling `super` below a short-only parent, and a generated subclass overriding both (f-6ked, f-sydp). Do not reason from the most derived override; check every class between the object and `ToolAdmission`. A new permit-counting form of an overridable method silently skips old subclasses, so check this when adding one.

## 2026-12-29 — 405: a sensitive value of a configured source stays out of every other answer
Brief and Outcome: `docs/plan/tasks/retired/405-protect-values-between-sources.md`; verified at `0b5e3ca0`. A value that a configured JSON source declares sensitive is now refused in every other source of the same call, as it already was for a Java-first source. The engine says which values those are (`ScrubbingEngine.prohibitedValues`), and the call is refused with `RAW_VALUES_UNKNOWN` where nobody can say.
**Cost:** The leak check collected values by the record's class, and every configured source has one class, so the set was empty while `docs/architecture.md` promised otherwise. Test such a promise across both kinds of source. Do not reuse `recordView` for it, which misses changed shapes. A set of raw values must be complete or refuse the whole call, so a configured response over the caps no longer refuses that source alone. Overriding the method in `JsonTreeScrubbingEngine` too reads every Java-first record again (OD-405-5). One call with 8 sources of 5,000 values each went from about 0.25 s to 0.85 s (f-6fsa). One fix round, for wording.

## 2026-12-29 — 343: many links can be followed in one call that returns only how each ended
Brief and Outcome: `docs/plan/tasks/retired/343-run-a-status-only-bulk-follow.md`; verified at `4d16ee28`. `ContextOrchestrator.followBulk` verifies every link, reads each target through the whole privacy pipeline, discards the record and returns counts per target with drill-in links for the exceptions, under the new capability `FOLLOW_BULK`. No tool reaches it until 344.
**Cost:** Two fix rounds. The reads have to be reserved in input order whatever the state of the source, and given back only after the dispatch has ended, or which link gets `SCOPE_READ_BUDGET` depends on timing. `item` must be the position in the items a follow returns, not the position of the key, and a link that a follow refuses whole must have no `item` and count in no `truncatedLinks`. Check every per-item field of the bulk against what a follow of the same link answers.

## 2026-12-29 — 403: a sensitive decimal is refused when it is written another way
Brief and Outcome: `docs/plan/tasks/retired/403-match-decimals-by-value.md`; verified at `f0fe2ae2`. The leak check matches a sensitive decimal by its value in a text, a number or a property name, and a followed number is asked for without an exponent. A whole number beside a sensitive decimal text, and the other limits in the Outcome, are still not matched.
**Cost:** One fix round. The first build wanted digits on both sides of a point, so `.50` and `1200.` got out (f-1by1), and it made the forms of all raw values for every check, which with 200 decimals was slower than before the task. Make the forms only once a decimal is met. The pages first said "every written form", which is wider than the check: a text with a leading zero and a very long whole number are not matched (f-7ne3, f-0nwe). Do not claim that again without the limits.

## 2026-12-29 — 404: a list entry that the binder drops refuses startup
Brief and Outcome: `docs/plan/tasks/retired/404-refuse-dropped-list-entries.md`; verified at `db28c8e1`. A list entry in an environment variable that the binder would not read now refuses startup with `INVALID_CONFIG_SHAPE`, and so does an empty `approval-required-tools` over a tool that a merged property source names, which closes the gap that 381 stated.
**Cost:** One fix round. The brief defined "not read" with three causes and left out a fourth that its own contract table refused: two spellings of one entry with different values, where one of two tools ran without approval. A dropped entry with an unresolvable placeholder also has to refuse with the code, because the first build broke the rule that no message repeats a value there (f-gmdw). A check that predicts the binder should be compared with the real binder on generated environments, as the closing review did; names that the binder never reads still pass (f-kynn, f-7hnk).

## 2026-12-29 — 342: an agent can ask for many entity contexts in one call
Brief and Outcome: `docs/plan/tasks/retired/342-get-entity-contexts-tool.md`; verified at `32e86eb9`. The server serves `get_entity_contexts` under its own capability: a batch takes one permit of the caller's limit per item, and an approval covers exactly the same items and sources in the same order. It cannot be listed in `approval-required-tools` until 345.
**Cost:** No fix round. Having `ToolGate` always call the form of `ToolAdmission.admit` that takes a number of permits, as the brief implied, broke two test classes outside `Owns` that override or mock the four-argument form; the gate calls the longer form only for two or more permits. A subclass that overrides only the short form is therefore not asked for a batch.

## 2026-12-29 — 402: a caller no longer learns a source name from a description or a refusal path
Brief and Outcome: `docs/plan/tasks/retired/402-keep-source-names-from-callers.md`; verified at `f8bb393a`. A real description that names another source now refuses startup, and a refusal path starts at `$` where it started with the name of a configured JSON source or of a model class. The audit entry still names the source.
**Cost:** Two fix rounds. The first build excused another source's name wherever it touched the own name, the adapter class or the host, which let a host tell a caller that a source of the same name exists, and let an accidental partial overlap pass. Excuse only a find that lies whole inside the own name, and do not add the class or host back (OD-402-2). A test that reads the source tree must walk the main sources only, or it can flake.

## 2026-12-29 — 341: a batch of entity contexts runs in the orchestrator
Brief and Outcome: `docs/plan/tasks/retired/341-run-a-batch-of-entity-contexts.md`; verified at `017b8e08`. `ContextOrchestrator.buildContexts` runs a list of items as full single calls under one deadline, one concurrency limit and one response cap, and gives each its own outcome and audit event. No tool reaches it until 342.
**Cost:** Four fix rounds. Validating the assembled body as one tree put the whole batch under one scan's 256 KiB budget, so items that each answered alone refused the call on every retry; the scan now cuts the batch (OD-341-2). A failure to collect one record's raw values cannot be a per-item refusal, because the last check would then not know those values: refuse the call, but only after every read item is evaluated, or its audit event is incomplete. An item already refused keeps its own code in that event. Anything that reuses the batch path must keep these three.

## 2026-12-29 — 381: a setting that is present but empty refuses startup
Brief and Outcome: `docs/plan/tasks/retired/381-refuse-empty-settings.md`; verified at `c169de46`. An empty value for a setting that used to take its default in silence now refuses startup with the code of that key, and so do an empty section that hides a setting and an emptied `approval-required-tools` where a tool is named. No release carries this yet, and one case of the tool list is not noticed until 404.
**Cost:** Four fix rounds. The table was done at once; the sections and the tool list were not, because the check kept answering from a source differently from the binder: `{}` and configtree files, then spellings and indexes within one source, where the empty one hid the named one. Ask the binder one property name at a time, not a source as a whole. Sources that Spring merges under one name still hide the tool (f-chxh), and a check of this kind should be probed against merged files from the start.

## 2026-12-29 — 368: log-leak checks that fail when nothing was captured
Brief and Outcome: `docs/plan/tasks/retired/368-make-the-leak-checks-prove-something.md`; verified at `19de17a9`. Eleven checks that nothing leaked into the log now fail when their capture is empty or too coarse, and the follow, withheld-count and validator tests can fail for the fault they are named after. Only test files changed; the record also corrects the rows for `dataprism.links.max-per-response` and `LINK_WRONG_TOOL`.
**Cost:** No fix round. Several classes under test log nothing, so a control has to be a line that the test logs through the captured logger. The new validator test moved no mutation score (122 of 165 before and after): it kills nothing that no other test kills, so do not judge such a control by the score. Sibling log checks outside the eleven still pass on an empty capture (f-5ew9).

## 2026-12-29 — 340: an over-large source is cut and follow reads the next page
Brief and Outcome: `docs/plan/tasks/retired/340-truncate-and-page-collections.md`; verified at `57a5c16a`. With links on, one source with a long history no longer refuses the whole call: it is cut after scrubbing and validation, marked `_truncated`, and its `next` link reads the following records through `follow`. A source that cannot be cut is refused alone and the others still answer, with links off too.
**Cost:** Three fix rounds and a design pass. A boundary fingerprint of the last kept record, then of that record with its parents, each let a change further ahead pass, so it covers everything ahead of the boundary (OD-340-2); do not narrow it to save refusals. Hashing each node once per read keeps 80 links on a 3 MB tree at 230 ms, and 1,167 ms before the path lookup stopped walking the whole tree per link. The last round was tests only: a sweep of 163 mutations found assertions that the named mutations of AC11 had not asked for.

## 2026-12-29 — 339: describe_entity_model shows which key namespaces join the sources of an entity type
Brief and Outcome: `docs/plan/tasks/retired/339-describe-entity-model-tool.md`; verified at `53031383`. An agent can now ask, for one entity type, which sources serve it, which key namespaces connect them and which value namespaces can be compared, from declarations only and narrowed to the sources it may see. It comes with 0.9.0; its reference section is 349's.
**Cost:** Two fix rounds. The first build could not pass a full verify inside its `Owns`: a new tool touches every exact tool list and the two places that hold the names `approval-required-tools` accepts, so list those in the brief of 342 and 344. Then two tests were missing for the audit and for real names under aliases, and `reachesAs` showed translations that no permitted source could start. The model is refused whole above 262,144 characters; paging was not built.

## 2026-12-29 — 371: shorter auto-configuration and architecture tests
Brief and Outcome: `docs/plan/tasks/retired/371-shorten-autoconfigure-and-rule-tests.md`; verified at `07560362`. The auto-configuration tests no longer wait for a cluster member that is not running, and the architecture tests import the module graph once per JVM instead of once per class, which takes them from 38.8 s to 20.2 s.
**Cost:** No fix round. Times on a loaded shared host vary widely: the auto-configuration classes took 25.6 s in one run and 39.2 s in another, from 44.9 s. `mcpDoesNotReachSources` allows an empty set, so a module that drops out of the import is caught by `ArchitectureCoverageTest` only; do not rely on the rule alone.

## 2026-12-29 — 370: shorter server, embedded and packaged-jar tests
Brief and Outcome: `docs/plan/tasks/retired/370-shorten-server-and-embedded-tests.md`; verified at `b78ad18a`. The embedded and server tests make their certificates once per JVM and the packaged-jar tests start fewer servers, so the four modules run in 4:19 instead of 6:04 (one run each).
**Cost:** One fix round, for one comment line. Other test classes still run keytool themselves. The brief said another test covered the example's JWT decoder after `SecurityConfigTest` was deleted, but that test backs the decoder off, so check such a claim before deleting a test.

## 2026-12-29 — 369: shorter real waits in the core, orchestration and connector tests
Brief and Outcome: `docs/plan/tasks/retired/369-shorten-waits-in-core-and-sources.md`; verified at `9ed23562`. The cancel grace and the listener close waits can be set in tests, with the production values unchanged and pinned, and the classes the task owns take 16.3 s instead of 37 to 42 s.
**Cost:** One fix round, for two tests whose deaf adapter could time out before the call reached it; move a test clock from inside the call instead. Times on a shared host vary with load: of three before and after pairs, one saved 17.1 s only. A test that lost its real-time bound may no longer catch a request that is only late, so check which other test does.

## 2026-12-29 — 367: tests for refused values, the read budget and the audit purge
Brief and Outcome: `docs/plan/tasks/retired/367-test-refused-values-and-audit-purge.md`; verified at `d12243f5`. Tests now fail for the mutants the report found in the values of a refused source, the refund of reads that never started, the purge over unverified lines and the verifier's error exits. No main source file changed.
**Cost:** Two fix rounds, both for tests. The mutant report was not in the repository, so each mutant was made by hand from what the line does. A comparison that assigns the same value on equality cannot be killed, so record it as equivalent and do not write a test for it.

## 2026-12-29 — 356: an audit entry over the cap refuses the call and leaves a reduced entry
Brief and Outcome: `docs/plan/tasks/retired/356-refuse-an-oversize-audit-entry.md`; verified at `c55b4b2d`. A call whose audit entry is over the recorder's cap now returns `AUDIT_ENTRY_TOO_LARGE` and no data (a denied call keeps its code), and a reduced entry with no field key is written in its place. The cap cannot be configured until 357, and no release carries this yet.
**Cost:** Two fix rounds, both for assertions that could not fail: a field compared between two entries was empty on both sides, and a pattern for the size in the WARN also matched the cap. When a test compares two entries, give every field a value.

## 2026-12-29 — 337: the caller rate limit takes several permits in one step
Brief and Outcome: `docs/plan/tasks/retired/337-weighted-caller-rate-charge.md`; verified at `f7277262`. The caller rate limit and `ToolAdmission.admit` take a number of permits, all together or not at all. Nothing asks for more than one until 342 and 344, and no release carries this yet.
**Cost:** No fix round. A new form beside an old one can be bypassed: a `ToolAdmission` subclass that overrides only the old `admit` is not asked for several permits, and a 0.8 cluster member charges one whatever a 0.9 member asks. Check overrides and mixed members when a method gains a parameter.

## 2026-12-29 — 382: compare_entity_sources says how each source answered
Brief and Outcome: `docs/plan/tasks/retired/382-compare-says-which-sources-answered.md`; verified at `e5d71983`. The result of `compare_entity_sources` now has `sources`, the status of every source that was asked, so a timed out or failed source shows beside findings that read `CONSISTENT`. A source that the caller may not see, or that `targetSources` leaves out, is not listed, and no release carries this yet.
**Cost:** One fix round, for a test that made a source slow with a sleep; a latch that is never released does it without a wait. "Read `sources` before you read agreement as complete" covers only the sources that were asked, so do not describe the field as a check of the whole estate.

## 2026-12-29 — 383: one source value has a size cap, not only a node cap
Brief and Outcome: `docs/plan/tasks/retired/383-cap-the-bytes-of-one-source-value.md`; verified at `323671be`. A source value of more than 67,108,864 bytes of binary and characters of text, map keys included, is now refused with `SOURCE_TREE_TOO_LARGE`, including one whose large part would have been redacted. Numbers are not counted, neither cap is a memory limit, and no release carries this yet.
**Cost:** One fix round, for size checks of the lenient walk that no test held and for a wrong comment. A cap checked at several sites needs a test for each site, in the lenient walk as well as the strict one. The row of the contract register and a sentence in `docs/extending.md` were outside Owns; search the pages for a limit before writing the brief that changes it.

## 2026-12-29 — 380: identity shows only the record's own compared values
Brief and Outcome: `docs/plan/tasks/retired/380-show-only-own-values-in-identity.md`; verified at `caf3bb11`. `identity` in `compare_entity_sources` holds only the record's own values that a comparison finding is about, so it no longer shows another person's pseudonym or a flagged instruction. `ContextResponse` now holds its field names per source key, a caller that passes `Map.of()` gets an empty `identity`, and no release carries this yet.
**Cost:** No fix round. The fault came from joining each source's own field names into one list per namespace, which lost which source a name was about, and from `ResponseSize` repeating the lookup by hand. Keep the one method that both call, and do not look a name up across sources or from `finding.field()` again.

## 2026-12-28 — 385: the soak harness measures what the 0.8 run could not
Brief and Outcome: `docs/plan/tasks/retired/385-make-the-soak-harness-measure.md`; verified at `5a1042a4`. A soak result now says whether the read budgets held, which calls were refused and why, what the sources returned and what was in flight at each sample, and a script reads the members' heap. No soak has been run again, and each shipped scenario tests only some of the limits.
**Cost:** Three fix rounds. All three patched estimates of what the server charges for a resolver call; measuring the call in the harness ended it. When a check needs a third patch to an estimate, look for a way to observe the fact.

## 2026-12-28 — 379: JSON numbers are read exactly and compared by the value the source sent
Brief and Outcome: `docs/plan/tasks/retired/379-read-json-numbers-exactly.md`; verified at `5414cc77`. A configured JSON source is read with every number exact, and one plain form per number is what gets compared, tokenised, hashed, matched as an id and charged to the read budget. Some tokens change and some responses are newly refused, and no release carries this yet.
**Cost:** Three fix rounds. Both P1s and the budget gap were one fault: the text of a source number was also a key somewhere else (the prohibited set of a follow, the subject of the read budget), so a change of that text has to be followed to every place that compares or counts by it. Ask for that list in the brief of the next change to how a value is read. On Spring 7.0.x, `configureMessageConverters` on a client with default converters drops them all unless `registerDefaults` is called.

## 2026-12-28 — 384: a second ToolAdmission or OversightPolicy bean refuses startup
Brief and Outcome: `docs/plan/tasks/retired/384-refuse-a-second-oversight-bean.md`; verified at `db7dd59f`. An application bean can no longer replace the checks that apply the pause, the approvals and the rate limit, and every guarded type is now refused in a parent context too. No release carries this yet.
**Cost:** Two fix rounds, for refusals that no test held and for a page that said more was refused than is. A guard that asks one bean factory does not see a parent; check ancestors. Do not try to refuse code that reaches into the bean factory: a resolvable dependency or an instance supplier gets past the check, and both are accepted as operator code. A test that mocks `ToolAdmission` with `@MockitoBean` is now refused.

## 2026-12-28 — 372: MemberCardTest is split and the Hazelcast tests run in two JVMs
Brief and Outcome: `docs/plan/tasks/retired/372-split-the-member-card-tests-and-fork.md`; verified at `63ba5b09`. `MemberCardTest` is now five classes over `MemberFixture`, with the same 99 tests, and the Hazelcast module runs in two JVMs, which took its CI time from 06:02 to 06:46 down to 03:36 to 04:18. Tests and test configuration only.
**Cost:** The first set of five CI runs (run 52201017827, at `74cfb783`) failed on attempt 4; it was reported and not rerun, 400 fixed the cause on `main`, and all five runs started again at the new head (run 52371038805). A change to a test class under split has to be carried into the new files by hand. The script that splits the verify by hand is outside the repository and still needs the new class names.

## 2026-12-28 — 354: a source that no role pattern grants is denied
Brief and Outcome: `docs/plan/tasks/retired/354-enforce-role-sources.md`; verified at `21aa692d`. A caller now uses a source through a tool only if one role it holds grants both, a 0.8 policy taken over unchanged refuses to start, and an approval is bound to the source grant. No release carries this yet.
**Cost:** Two fix rounds. The brief did not see that the grant now decides what an approved call reads, so a review had to find that an approval did not cover it; when a change makes a new value decide what a call reads, add it to `ToolCalls.binding`. The next review found that no test held the sort of the patterns there. The shipped policy grants `"*"`, so container runs cannot show a denial; only the unit and Spring tests do.

## 2026-12-28 — 400: four card-write tests no longer race the wrapper's executor
Brief and Outcome: `docs/plan/tasks/retired/400-fix-the-card-write-test-races.md`; verified at `381a4e8c`. Four tests of `MemberCardTest` and `HazelcastOversightTest`, one of which failed in CI, now wait for or drain the wrapper's executor before they read or change what a late pass could change. Test sources only: the product was not at fault and lost no change.
**Cost:** One fix round. The first fix of the third test drained the executor later, before the write count was read, and still raced: under a 5 ms stall between the due check and `beginWrite` it failed 10 of 10, worse than the old body. Drain right after the hand-run tick that wakes the pass, and force a fix in more than one place before trusting it.

## 2026-12-28 — 401: Spring Boot is 4.1.4
Brief and Outcome: `docs/plan/tasks/retired/401-take-spring-boot-4-1-4.md`; verified at `11ab9006`. `main` builds on Spring Boot 4.1.4, which fixes the critical advisory GHSA-qrf8-rpgm-gx6r that failed the supply-chain run and GHSA-jvvm-h938-83p5, and tests hold that health and actuator paths with a trailing slash need a token. An application on an older Boot BOM must raise it, and no release carries this yet.
**Cost:** One fix round, for a comment that said an override won by standing before the BOM import; an explicit managed entry wins wherever it stands. A Boot patch can overtake our own overrides: Jackson and Tomcat would have been lowered had they stayed, so compare each override with the new BOM at every Boot step. The 4.1.4 consumer pom in `docs/extending.md` was not built.

## 2026-12-28 — 352: the auto-configuration and server tests grant their sources
Brief and Outcome: `docs/plan/tasks/retired/352-grants-in-spring-and-server-tests.md`; verified at `b3931a93`. Every tool role in the tests of the two modules has a source pattern, so 354 can enforce without moving fixtures. Test sources only, and nothing refuses a role without a pattern yet.
**Cost:** No fix round. Two test classes written after the brief fell outside Owns. A scratch copy that refuses in `SecurityPolicy` found one; the other never builds a policy and was found by reading, so that kind of copy does not prove every fixture is ready for 354's validator check. Three tests of `RoleSourcesConfigurationTest` still assert that a role without patterns starts; 354 changes them.

## 2026-12-28 — 353: the example application, starter examples, server image and load test name their role sources
Brief and Outcome: `docs/plan/tasks/retired/353-role-sources-in-examples-and-harness.md`; verified at `c7e0627f`. Every configuration here with a tool role now grants a source: the three starter examples name their one source, and the server image grants `"*"` with a comment that a real deployment names its sources. Nothing refuses a role without a pattern yet; 354 turns that on.
**Cost:** One fix round, for a comment and three indents. The image cannot name its sources, because a full source name that is not registered refuses startup for anyone who mounts other adapters. `compose.soak.yaml` needs no grant of its own, since it overrides `roles` entries only.

## 2026-12-28 — 351: the mcp, orchestration and connector tests carry a source grant
Brief and Outcome: `docs/plan/tasks/retired/351-grants-in-mcp-orchestration-tests.md`; verified at `d59ac171`. The fixtures of the three modules use the constructors with a source grant, so 354 can remove the old ones without touching them. Test sources only, and nothing refuses a role without a pattern yet.
**Cost:** No fix round. The implementer could not edit its scratch copy (the owns guard refuses in a copy with an empty `.git`), so make such a copy without `.git`. Four tests of the old constructors in core and security stay for 354.

## 2026-12-28 — 355: the recorder refuses an audit entry over 4 MB
Brief and Outcome: `docs/plan/tasks/retired/355-cap-the-entry-in-the-recorder.md`; landed as merge `dabc9860`, verified at `5de1fb98`. `AuditRecorder` counts the line before the sink sees it and refuses one over its cap with `AuditEntryTooLargeException`, writing nothing and using no sequence number. Nothing records a smaller entry until 356, the cap is not a setting until 357, and 359 documents it.
**Cost:** No fix round. The check cannot live in a sink, because a sink that throws poisons `SegmentedFileAuditSink` and stops all auditing. `audit` may not use `audit.format`, so `AuditEntrySize` counts the bytes itself and a test compares it with the serialiser; do not replace it with a call to the format.

## 2026-12-26 — 378: nested values, lists and numbers are compared between sources
Brief and Outcome: `docs/plan/tasks/retired/378-compare-nested-and-repeated-values.md`; landed as merge `d2fb3875`, verified at `457367f6`. Sources that disagree on a nested or listed name, or on a number or boolean, now give a finding, and two that share a value while one holds more give `PARTIAL_OVERLAP` where they could give a false `INCONSISTENT`. A value about the id a source was asked for, such as an applicant's name on a loan record, is compared as the record's own too (OD-378-4, verified at `f3450328` on pull request 326).
**Cost:** Four fix rounds. Whose value a field is must be asked of the id the source was asked for, not only of the record's own identifier; an internal review that read the brief as right did not see it, and the outside review did. The first three were mostly on `identity`: it looks a name up at the root, so a field the walk descends into could copy a whole other person's object, and deciding by what one record holds failed because `fieldsFor` is the union over sources. Do not patch that lookup again; 380 does it per source. Comparing `asString` of a number is the wrong rule, and a JSON decimal is already a double before anything sees it (379).

## 2026-12-26 — 364: the Hazelcast tests wait on state, and the port allocator tries 100 times
Brief and Outcome: `docs/plan/tasks/retired/364-fix-the-hazelcast-test-flakes.md`; landed as merge `deae92ad`, verified at `9f04a508`. The named card tests wait for the state they assert, the real-time limits are wide enough that only the guarded fault should reach them, and a port held by another build no longer fails a set-up. Test sources only.
**Cost:** A plain delay did not make the old pruning test fail; only an overlap forced with a hook in main code did, so the cause of its CI failure stays inferred. The lock refusal limits cannot go above 1800 ms, because the default timeout they must catch is 2 s.

## 2026-12-26 — 350: a role's source patterns are read and carried with each call
Brief and Outcome: `docs/plan/tasks/retired/350-carry-a-source-grant-per-call.md`; landed as merge `d8b9e9da`, verified at `1544e345`. `dataprism.security-policy.role-sources` is read, and the grant of the called tool reaches `InvestigationContext.sources`, joined only from the held roles that grant the required capability. No source is denied by it until 354.
**Cost:** The visibility predicate sees only the union of the caller's capabilities, so the grant has to be computed at `authorize` and carried; it cannot be derived later. The old constructors give a grant of nothing and stay until 351 to 353 have moved about 90 fixtures, so 354 must not enforce before then. `SourceGrant` holds its own copy of the source-name grammar because core may not depend on orchestration.

## 2026-12-26 — 336: core can seal and open a collection page link
Brief and Outcome: `docs/plan/tasks/retired/336-collection-page-link-payload.md`; landed as merge `fa34792c`, verified at `1d605d1b`. Core seals and opens relation `0x03`, fingerprints a record under its own label, and can say whether a caller is locked without opening a link. Nothing issues or follows a page link until 340 and 343.
**Cost:** The sealed `subjectId` of a root read is told apart from a chained key by an empty key namespace, which the design did not say and the brief added. The `max-length` floor stays 616 while the worst-case page link is 768, so a configured value in between omits that link as `TOO_LONG`.

## 2026-12-26 — 338: a scrubbed source can be cut and paged at record boundaries
Brief and Outcome: `docs/plan/tasks/retired/338-truncation-and-page-results.md`; landed as merge `0b8db342`, verified at `ac3f3719`. The cutter, the `_truncated` and `_page` result fields, their size and the per-source caps (60 records, 64 KB) exist. Nothing calls them yet, so no response changes until 340.
**Cost:** A page that only took whole records could never pass a first record too big for it, and its marker's `next` would always refuse; such a record now goes alone with its nested arrays cut (owner, 1a). A source whose markers alone do not fit is refused even if some arrays would fit whole; looking ahead for those was rejected (2a). Sizes are summed with saturation, so an unmeasurable value never passes a cap.

## 2026-12-26 — 376: every MCP tool goes through one gate
Brief and Outcome: `docs/plan/tasks/retired/376-one-gate-for-every-mcp-tool.md`; landed as merge `bd5eb1b0`, verified at `7b1c8e4e`. The steps from caller to admission exist once in `ToolGate`, and an architecture rule stops another class in `data-prism-mcp` calling `authorize`, `resolve` or `admit`. No behaviour changes.
**Cost:** The every-tool refusal test was written first and run on the unchanged tools, which is what showed the refactor changed nothing. Differences between the tools that look like mistakes were kept, since an approval covers one binding. Removing only the `allowed()` check fails no test, because `ScopeResolver` refuses a denied decision itself. A runtime exception from `authorize` or `resolve` still leaves no audit event.

## 2026-12-26 — 374: a case id that could let two scopes share a pseudonym is refused
Brief and Outcome: `docs/plan/tasks/retired/374-refuse-the-delimiter-in-a-scope-id.md`; landed as merge `46ed7ca0`, verified at `0a61f23b`. A case id or scope id that contains `|` or a lone surrogate is refused (`INVALID_CASE` for a tool call), so no two accepted scopes can give the same HMAC input. Every release before 0.9 accepts them.
**Cost:** The first build refused only `|`. Review found that a lone surrogate is encoded as `?`, so `case:A` plus one and `case:A?` also collided; check what the encoder does to a string, not only the delimiter. Escaping the HMAC input was rejected because it changes every pseudonym.

## 2026-12-26 — 373: configured JSON sources that disagree now give a finding
Brief and Outcome: `docs/plan/tasks/retired/373-compare-configured-json-sources.md`; landed as merge `708baeb7`, verified at `dea5dd04`. Root fields of configured JSON sources are compared with each other and with Java-first sources, and checked for instruction content; before, a disagreement gave no finding and a mixed pair gave a false `MISSING_IN_SOME_SOURCES`.
**Cost:** Field rules were looked up by the record's class, and every configured source returns the same wrapper class with no classified field, in every release so far. The engine now gives a `RecordView` keyed by the real source name, not the label. A value under a nested path or in an array is still not compared, and neither is a number or a boolean (378). Comparing `asString` of a number was tried and taken out: `BigDecimal` 1200 reads as `1.2E+3`.

## 2026-12-26 — 377: a stopping server container gets 45 seconds
Brief and Outcome: `docs/plan/tasks/retired/377-give-the-container-time-to-stop.md`; landed as merge `1dcfbd8b`, verified at `dd871f44`. The shipped Compose and Kubernetes files give the server 45 seconds to stop, where `docker stop` killed it after 10 and Kubernetes after 30, so a running call and its audit event are no longer cut off within the server's own 30-second wait.
**Cost:** The value depends on `spring.lifecycle.timeout-per-shutdown-phase`: whoever raises `dataprism.limits.request-timeout` past it must raise that timeout and then these two values. The soak and smoke Compose files are unchanged.

## 2026-12-26 — 375: three settings that nothing read now refuse startup
Brief and Outcome: `docs/plan/tasks/retired/375-refuse-settings-nothing-reads.md`; landed as merge `fd8f6f2d`, verified at `fa7efd07`. The identity-cache TTL, the audit credential reference and the metrics registry reference now refuse startup if set. The source credential references still start, and the pages say Data Prism does not read them.
**Cost:** The checks had sat in `protectedDeployment()`, which stdio fixture mode skips, so they had to move out of it. The keys stay bound so the operator gets a coded refusal, not a binding error. An empty TTL still starts, since the binder makes it null before the validator sees it.

## 2026-12-26 — 366: eight Hazelcast spikes run on an upgrade, weekly and at release
Brief and Outcome: `docs/plan/tasks/retired/366-run-hazelcast-spikes-on-upgrade.md`; landed as merge `8ed9b83e`, verified at `6c5f71e8`. A plain `./mvnw verify` now skips eight of the twelve Hazelcast spikes; `upgrade-checks.yml` (weekly, by hand, and on a pull request that changes the root `pom.xml` or itself) and the release build run them. Neither the new workflow nor its weekly load-test build had run on GitHub when this was written.
**Cost:** `Q02` stays in the plain build and asserts the Hazelcast version, so a version bump still fails a pull request and is the reminder to run the rest. A pull request that edits only a spike or `SpikePorts.java` runs none of the eight; pass `-Ddataprism.spikes=true`. `publish-central.yml` builds without the property and skips them.

## 2026-12-26 — 365: the integration tests no longer read the real standard input
Brief and Outcome: `docs/plan/tasks/retired/365-fix-the-integration-test-flakes.md`; landed as merge `feac141d`, verified at `378c4ede`. The two stdio tests no longer leave a thread on the JVM's standard input, which had cost 30 seconds in 47 of 80 sampled green CI jobs. The link log scan uses subject ids that no time can contain, writes a failing log to `logs/`, and CI uploads it (not yet seen working).
**Cost:** The brief's AC4 said `target/`, against `docs/conventions.md`, and CI kept neither folder, so a failure would have lost the captured text again; check that evidence a test saves survives the CI job. A second listener on `::1` is impossible beside Tomcat's wildcard bind, so do not retry that explanation of the 404, which is still open.

## 2026-12-26 — 363: the Hazelcast tests run in under half the time
Brief and Outcome: `docs/plan/tasks/retired/363-remove-waits-from-hazelcast-tests.md`; landed as merge `c9636008`, verified at `2e8868e0`. The module's tests took 9:48 where they took 23:00, with the same 994 tests (measured on a loaded host).
**Cost:** The time was waiting: a first member that lists a peer not yet up waits 1 s, stopping the oldest member first costs about 1 s of mastership claim, and tests waited out 2 s and 5 s production limits. Start the first member alone and stop the newest first. Do not shorten the limit in the held-write tests: it times out the `publishNow` meant to succeed or empties the under-3 s assertion, so start the held write off the test thread. The target of fewer than 10 claim lines needed files outside `Owns`; the owner accepted 18.

## 2026-12-26 — 362: a server with a connected MCP client stops at once
Brief and Outcome: `docs/plan/tasks/retired/362-stop-fast-with-a-connected-client.md`; landed as merge `120e5a02`, verified at `3a06ef8a`. A server with an MCP client connected now stops in 10 to 14 ms instead of 30,053 ms, after letting running calls finish. An application that declares its own `dataPrismMcpServlet` still waits out the phase timeout (f-h7vd), and a call longer than 10 s can still be cut by `docker stop`.
**Cost:** Closing the transport earlier is not enough, because closing a session closes response streams too and would cut calls in flight; count the requests in `HttpInboundGuard` and close when only listening streams are left. Do not count every request that stays open as a call: the first build counted the stream a `HEAD` request opens, and the 30 s wait came back. Only an asynchronous `POST` is a running call. The lifecycle is the servlet registration itself, because a new bean changes the bean inventories.

## 2026-12-26 — 361: end-to-end tests compare the pseudonym across scopes
Brief and Outcome: `docs/plan/tasks/retired/361-prove-scopes-get-own-pseudonyms.md`; landed as merge `d69a5584`, verified at `ce8329e9`. The end-to-end tests now fail when a person gets the same pseudonym in two scopes; before, they could not. The product already behaved correctly.
**Cost:** The old tests compared whole response texts, which differ through scope-local source aliases, so they passed with a generator that ignored the scope. Compare the value the claim is about, and mutate to see the test fail. Offline, a `-pl data-prism-integration-tests -am` run also needs `data-prism-processor` in `-pl`.

## 2026-12-26 — 360: the build fails when anything but the fan-out calls a source
Brief and Outcome: `docs/plan/tasks/retired/360-only-the-fan-out-calls-a-source.md`; landed as merge `7d69922e`, verified at `62f648f2`. A main class in this repository that calls or references `fetch` on a source adapter, other than `SourceFanOut` and `ConfiguredJsonDataSourceAdapter`, now fails the architecture tests; before, only a dependency on an adapter implementation did. It does not cover an adopter's own code.
**Cost:** Each generic adapter has a compiler-written bridge method that calls its own `fetch`, so the rule ignores accesses from bridge methods. Match on "assignable to `DataSourceAdapter`": a rule that matches the interface as owner only misses a call on an implementing class. A rule that matches by name passes when nothing matches, so assert that the method it names exists.

## 2026-12-24 — 280: three runnable starter examples, and the starter brings a metrics registry
Brief and Outcome: `docs/plan/tasks/retired/280-three-runnable-starter-examples.md`; landed as merge `8357210a`, verified at `39e148b5`. A developer can copy one of three small applications under `examples/` (YAML only, a `@DataPrismSource` record, or a `@DataPrismSource` HTTP interface), each built and tested by the normal reactor build and never published. An application that depends only on the starter now starts, because the starter brings a Micrometer registry (OD-280-1).
**Cost:** A starter-only application refused to start with `MISSING_METRICS_SINK`, which no earlier test showed; the examples could not finish until the owner decided where the dependency goes. An environment variable named `LIBRARY_HMAC_KEY` in the example YAML failed `CodeSetFreezeTest`, which read it as an unlisted refusal code; use a name already listed as not-a-code and leave the frozen list alone. The first log check asserted `contains("dataprism.audit")`, which startup prints before any call, so it passed with audit off; assert something only the audit event carries. The starter ships no `HmacKeyReferenceResolver`, so each example declares one.

## 2026-12-24 — 334: a JSON source `path` that is not under `base-url` is refused at startup
Brief and Outcome: `docs/plan/tasks/retired/334-refuse-json-path-outside-base-url.md`; landed as merge `40711ef0`, verified at `e0755ee9`. A JSON source or `RestSource` whose `path` is not a path under `base-url`, or would not carry the subject, is now refused at startup; before, a full URL replaced `base-url` and the subject id went to that host, in plain HTTP too, and some other paths sent the same request for every subject. A source with such a `path` started before this and no longer does.
**Cost:** The rule asks Spring to build the URL instead of reading the text. The brief rejected the record route's text rule (it refuses a query, a fragment and `opts={}`), looking for a host (`//user:x{subject}@` has none), looking for the value in the URL (`?where=` still holds it) and asking on the real `base-url` (one that Spring cannot parse would be blamed on `path`); do not retry them. The first code review found that exempting a same-host URL from the scheme check passed every row, because the only same-host row was also refused by the glued-segment rule. Test the scheme rule under a `base-url` with no path, where no other rule can refuse.

## 2026-12-24 — 335: on Kubernetes members look for each other on the member port
Brief and Outcome: `docs/plan/tasks/retired/335-member-port-in-kubernetes-discovery.md`; landed as merge `3950ad9d`, verified at `3503399b`. In both Kubernetes modes discovery now looks on `dataprism.hazelcast.member.port`, and startup refuses an override that gives it another port; before, pods on a port other than 5701 could each run alone with nothing refusing. All pods must use one member port. It has not been run on a real Kubernetes cluster.
**Cost:** The first build followed a brief that named only the `-D` form of the override, and the first code review found that Hazelcast also reads two environment variables, one of which Kubernetes sets by itself for a Service named `hazelcast-kubernetes`. The owner then chose a refusal over a line in the docs. `HazelcastProperties` never reads the environment and `KubernetesConfig` is package-private, so do not try to ask Hazelcast: the check reads the three forms itself, and each test row runs in a child JVM that also asks Hazelcast. The name in capitals is derived in `src/main`, because `CodeSetFreezeTest` takes the literal for a refusal code.

## 2026-12-23 — 333: the path of `base-url` is sent as it is configured
Brief and Outcome: `docs/plan/tasks/retired/333-send-base-url-path-as-configured.md`; landed as merge `fa813f8c`, verified at `fd3f1ace`. The path of `base-url`, and a `%XX` in the `path` of a record or JSON source, are now sent as written; before, each encoding was encoded again, so a source could get a 404 and report no record, and an interface source with such a `base-url` refused to start. A source that relied on a `%XX` arriving as `%25XX` must now write `%25XX`.
**Cost:** Two fix rounds, both on how `SourceUriFactory.expand` keeps the template's own `%XX` apart from the subject. A mark that starts with a hex digit turned a stray `%` into an encoding, so a typo was sent (f-374x); taking the `%` out before Spring parses made the text before a `:` read as a scheme (f-8sf7). What works: leave each `%XX` in the template, put the mark after it, and put the subject in last. The final review compared about 394,000 random inputs with `main`.

## 2026-12-23 — 331: a source name outside the grammar is refused at startup
Brief and Outcome: `docs/plan/tasks/retired/331-refuse-nonconforming-source-names.md`; landed as merge `db21faf3`, verified at `ea5d6ac8`. A source name outside `[a-z][a-z0-9-]{0,63}` now refuses startup with `INVALID_SOURCE_NAME` on every route, also on a lazy start with the starter, and source labels are capped at 64; before, only `@DataPrismSource` refused it and the other routes logged a count. The gauge `dataprism.catalog.source_names.nonconforming` is removed.
**Cost:** Two fix rounds, both on one test, `firstBadNameInByteOrder`. The rows for "ahead of a duplicate name or a bad description" used a bad name that sorted first, so byte order alone passed them (f-9e4e); renaming it to sort last in those rows then left the other rows unable to tell byte order from a case-insensitive order (f-pw0w). Give each ordering rule a row that fails only when that rule breaks, and after changing a row's data, repeat the mutations of every rule the test holds. A lazy start would have swallowed the refusal, because `dataPrismCatalogSignals` resolved the catalog inside `catch (RuntimeException)`; resolve it outside. Without the starter a lazy start still starts and refuses at first use (f-ty23).

## 2026-12-23 — 332: an anchor on a scalar YAML value is refused at startup
Brief and Outcome: `docs/plan/tasks/retired/332-refuse-scalar-yaml-anchors.md`; landed as merge `39e34fe8`, verified at `19825ca4`. An anchor on a scalar value (`model-version: &a b`) in a file read through `StrictYaml` now refuses startup with `UNSUPPORTED_CONFIG_YAML`, as `docs/configuration.md` already said; before, it was accepted.
**Cost:** Three fix rounds. The brief preferred finding the `&` by the token's text offset, which needed a strict UTF-8 decode to be safe; the decode refused files that load on `main` and lost the line number of a syntax error (f-n21g), so read the anchor from the parser event and do not decode. Do not subclass `YAMLFactory`: it breaks `ArchitectureTest.onlyDesignatedClassesConstructJsonFactories` (f-t8cr), so `StrictYaml` builds its parser itself. Nothing pins that parser's parity with the factory's, so compare `StrictYaml.parser` with `YAMLFactory._createParser` again when the Jackson version changes.

## 2026-12-23 — 279: a refused startup names the setting, an example and the doc row
Brief and Outcome: `docs/plan/tasks/retired/279-startup-refusals-name-the-fix.md`; landed as merges `ca1370e4`, `803a6a24` and `eba90a33`, verified at `cd133f9d`. A startup refusal that the analysers render now prints what to set, an example value and a link to its row in `docs/configuration.md`, never the exception's message; for a `json-sources:` file `Where:` also names the key of a duplicate key, an unknown key, or an alias, anchor or tag, and `dataprism.sources.<name>` with no `base-url` refuses `INVALID_SOURCE_URL` instead of ending in a `NullPointerException`. When the startup check of a declared source refuses, `Where:` also names the part at fault.
**Cost:** The code was the small part; 229 pieces of advice took six reviews, which blocked on 12, 8, 4, 1 and 1 hints before a clean one, and none found a leak. Hints written from the message, or from one of several refusing branches, were wrong: write each from every refusing branch and apply the example to the refused input. Some examples switched off a protection (a whole-list replacement took approval off other tools). Set the rule for what blocks a text review before the first round (D14 came after five). Not printing the message hid the YAML line and the TLS cause, which needed their own route (D9). It also hid the key path of three YAML refusals, which only the external review found (D15), so list what the message carries before hiding it. The guide's code literals blinded `CodeSetFreezeTest` to a removed throw site (D11). The sweep table was a scratch file and is gone. The startup probe's reason was in no line either, which only the second external review found, because D10 had assumed that Spring logs it; so run each refusal and read the whole output before saying that another line carries the reason.

## 2026-12-22 — 330: a declared source that mislabels what it sends refuses at startup
Brief and Outcome: `docs/plan/tasks/retired/330-refuse-mislabelled-declarations.md`; landed as merge `c60b5300`, verified at `2b639248`. A declared form source that would put the subject in the URL, and a record body labelled `US-ASCII` or with `Content-Type` values that disagree on the charset or cannot be read, now refuse startup with `INVALID_DECLARED_SOURCE`. Configured JSON source refusals say which TLS setting failed and why, give the line of a YAML syntax error and hide more spellings of a remote location.
**Cost:** Four review rounds, and the main code did not change after the first fix round (`15cfa716`): each later round found behaviour that no test held, one item at a time. What ended it was breaking every condition the branch added to `src/main`, each alone in a scratch copy; do that in the first round. Two of the sweep's "no input can show this" claims were wrong (f-4avf), so try an input before claiming it. Spring normalises `contentType` but not `headers`, so compare header values trimmed and without case. A `multipart/form-data` source and a second `Content-Type` value were both missed by the first brief.

## 2026-12-22 — 329: every connector startup refusal has a code and a type
Brief and Outcome: `docs/plan/tasks/retired/329-connector-refusals-coded.md`; landed as merge `f13b1168`, verified at `8c0a2601`. A connector refusal at startup is now a `core.refusal.StartupRefusalException` with a code, a `where` naming the source and key, and no cause, and five new `JSON_SOURCE_*` codes cover conditions that had none. It still prints a stack trace until 279 renders it.
**Cost:** The first round left raw refusals in places the brief's table did not list: a source name Spring cannot bind, a port over 65535 (not an `IOException`) and an unparseable media type thrown while the proxy is built, outside the probe's `try`. Probe odd inputs; do not trust a list of throw sites. Cutting `where` to the first 64 characters dropped the file name, so local paths now keep their end, and that in turn can show the end of a remote address taken for a local path (f-6e7a, in 330). `StrictYaml` accepts an anchor on a scalar (f-d2n9, in 332).

## 2026-12-22 — 328: a subject that would reach a source altered is refused before sending
Brief and Outcome: `docs/plan/tasks/retired/328-refuse-altered-subjects.md`; landed as merge `f8590077`, verified at `a79f3fd1`. A call whose subject would arrive as a different one, such as `Lé1` and `Lè1` both arriving as `L?1` in a header over HTTP/1.1, is now refused before sending with `SOURCE_HEADER_NOT_ALLOWED` or `SOURCE_SUBJECT_NOT_ALLOWED`. A `@PathVariable` that never reaches the request, and a `String` body that is not `text/plain`, now refuse startup.
**Cost:** `CharsetEncoder.canEncode` is not enough for a `String` body: Shift_JIS and EUC-JP encode U+00A5 and U+203E to the bytes of `\` and `~`, so the rule is encode-then-decode equality (D10, found by code review, f-r043). Do not replace it with `canEncode` or an allow-list of charsets. The JDK request builder drops outer spaces and tabs from a header itself, so HTTP/2 does not save them. Percent-encoding the header was rejected: it is the silent re-encoding the owner ruled out. Mutations M1 to M3 and M5 to M7 were run before D10 only, apart from the reviewer's rerun of M5.

## 2026-12-21 — 327: a subject a declared source cannot send is refused, not counted as a source failure
Brief and Outcome: `docs/plan/tasks/retired/327-refuse-unsendable-subjects.md`; landed as merge `a9954dc0`, verified at `d4ab6616`. A `@DataPrismSource` HTTP interface now refuses, before anything is sent, a subject that is not a legal header value (`SOURCE_HEADER_NOT_ALLOWED`) or that the application's request record rejects (`SOURCE_SUBJECT_NOT_ALLOWED`, a new `call` code). The source is `REFUSED` and the breaker is not told; before, each such call counted toward the shared breaker, so one caller could open a healthy source's breaker for everyone.
**Cost:** An exception from the application's request class cannot be classified by type, so the connector repeats the startup probe: if it still passes, the subject was rejected; if not, the class is broken for every subject and the failure stays counted. Do not replace this with a rule on exception type. A serializer that calls `reportBadDefinition` for one subject escapes it (f-w9t5). The first evidence note said 18 of 25 rows fail on the base; the true count is 17, because the tab row passes there, and it shows only that the call is sent, since the in-test server reads a header tab as a space.

## 2026-12-21 — 325: a REST source request with a dot segment is refused before sending
Brief and Outcome: `docs/plan/tasks/retired/325-record-route-dot-segment-refusal.md`; landed as merge `4a01ed36`, verified at `721af6da`. `RestDataSourceAdapter` now refuses, before anything is sent, a request whose path has a whole `.` or `..` segment (`%2E` forms included) with `SOURCE_PATH_NOT_ALLOWED`, thrown as `SourceCallRefusedException` so the source is `REFUSED` and the breaker is not told. This closes the gap on the `@DataPrismSource` record route and on configured JSON sources, which both fetch through the adapter; before, subject `..` under `/loans/{subject}/history` reached `/api/history` upstream. No new refusal code was added; `freeze/codes.txt` is unchanged.
**Cost:** Comparing the raw path with `URI.normalize()` was ruled out in the brief, since it leaves a leading `..` in place, and the mutation run confirms the segment predicate is what the tests need (6 of 37 fail under that mutation). The predicate sits in `connectors.rest.SourcePathCheck` and duplicates 278's `declared` guard, because `declared` depends on `connectors.rest` and not the reverse (f-2nny). The first acceptance review failed for lack of AC7 evidence in an Outcome (f-42qb); the owner settled it with no code change and the Outcome was written from the recorded notes. Round 1 split two tests so the check reached its minimum of 37. 0.8 users of configured JSON sources were exposed; the owner declined a 0.8.1, so the fix ships in 0.9.

## 2026-12-19 — 326: a coded pre-send source refusal is a refusal, not a breaker failure
Brief and Outcome: `docs/plan/tasks/retired/326-pre-send-refusal-not-breaker-failure.md`; landed as merge `7688922b`, verified at `84770992`. A source adapter that refuses a call before sending anything, such as the declared guard's `SOURCE_PATH_NOT_ALLOWED` or `SOURCE_HEADER_NOT_ALLOWED`, now throws `SourceCallRefusedException`. The source is `REFUSED` with that code, the audit records `DENY:<code>` when no tree is left, and the circuit breaker is never told. Before, a caller who repeated subject `..` made the fan-out record an upstream `FAILED`, which counts toward the shared breaker.
**Cost:** The refusal could not simply be recorded as `REFUSED`, because `SourceCircuitBreaker.record` resets the streak and closes an open breaker on any status but `FAILED`, `TIMED_OUT` or `CIRCUIT_OPEN`; so a refusal must not reach `record` at all, and a half-open trial must be handed back. A message-prefix test on any `IllegalStateException` was rejected because upstream text can spoof it, so only the exact class counts. Of 21 red-first rows, 3 pass on the base by design (they guard that spoofed and wrapped exceptions stay failures); each fails under its own mutation. Two uncoded pre-send failures (an illegal header value, a request class that rejects the subject) still count toward the breaker and went to 327. Do not retry refunding the read budget: the owner kept it charged so a caller cannot probe for free.

## 2026-12-19 — 323: startup refuses when configured JSON sources are not served
Brief and Outcome: `docs/plan/tasks/retired/323-refuse-unserved-json-sources.md`; landed as merge `95e1d16d`, verified at `d6fa15d5`. With `dataprism.json-sources.config-location` set, startup now refuses `JSON_SOURCES_NOT_SERVED` when the connector is absent, or when the location entered the environment after the connector read it (for example through `@PropertySource`). `ConfiguredJsonSourcesInitializer` publishes the served locations as a `List<String>` bean named `dataPrismConfiguredJsonSourceLocations`, and a new preflight compares it with the property. An unset or blank property, a single value and a list start as before.
**Cost:** The published list had to stay out of autowiring, so it is registered with `setAutowireCandidate(false)`; the first AC6 tests passed with that line deleted (f-tsjh), and the leak test asserted only an empty capture (f-eewh). Both were fixed in one review round. The check reads the `Environment` only, so a `config-location` supplied by a `PropertySourcesPlaceholderConfigurer` bean is not refused: the owner accepted that residual (f-31jr), and the other `Environment`-reading preflights share it. An application bean with the published name can satisfy the check (f-m5fd). One edit outside Owns was accepted: the bean-method count in `AutoConfiguredBeanInventoryTest` went from 86 to 87.

## 2026-12-19 — 278: source adapters generated from @DataPrismSource
Brief and Outcome: `docs/plan/tasks/retired/278-dataprism-source-annotation.md`; landed as merge `d205ed82`, verified at `43225aba`. A Java developer annotates an `@LlmExposedModel` record (GET a path) or a Spring HTTP interface (one `@GetExchange` or `@PostExchange` method) with `@DataPrismSource` and gets a source adapter over `RestClient`, configured from `dataprism.sources.<name>` and bound when the bean is created, so `@PropertySource` values apply. An outbound guard on the final request checks header names against an allowlist, credentials in values, value closure per call and the request URI, and a startup probe refuses a bad declaration before the first request. Four codes are new: `INVALID_DECLARED_SOURCE`, `SOURCE_HEADER_NOT_ALLOWED`, `SOURCE_PATH_NOT_ALLOWED` and `UNSUPPORTED_SOURCE_SETTING`.
**Cost:** Four review rounds and several in-place re-plans at the round cap, each on a hole in header safety. A denylist of credential header names cannot be complete, so names are allowlisted; reading Spring's binding a second time in the registrar drifted from Spring, so the rules moved to one guard on the final header map. A substring check for the subject in other headers refused legitimate subjects such as `1` and `json`; value closure replaced it. Do not retry either. Binding settings when the registrar ran missed `@PropertySource` values, so it moved into the bean supplier. AC5 was amended by the owner's delegation (f-d1wf). The record route has no per-call path check (task 325), and a coded pre-send refusal still trips the breaker (task 326). The full verify once hit a new Surefire fork hang in `data-prism-integration-tests`; the rerun passed.

## 2026-12-18 — 324: integration-test JWKS clients use their own trust store
Brief and Outcome: `docs/plan/tasks/retired/324-mcp-http-e2e-jwks-trust-flake.md`; landed as merge `d03fae4b`, verified at `ba053952`. `McpHttpEndToEndTest` and `PiiLogScanTest` fetch the https JWKS through an `SSLContext` loaded from the test's own PKCS12 trust store, so the test no longer fails with PKIX errors when an earlier test in the JVM has built the default `SSLContext`. No file in the module sets `javax.net.ssl.*` properties.
**Cost:** The `javax.net.ssl.trustStore*` properties are read once, when the default `SSLContext` is first built, so setting them in `@BeforeAll` is order-dependent; do not retry that. Forcing the default context first reproduced 6 of 8 failures. AC3 was amended by the owner because the starter's MCP chain is present by design. The first branch commit subject still says PARTIAL and is stale. The full verify first hit the known `HttpParseErrorLeakTest` flake.

## 2026-12-18 — 276: MCP security chain, caller-context extractor and Micrometer metrics auto-configured
Brief and Outcome: `docs/plan/tasks/retired/276-mcp-security-chain-and-metrics.md`; landed as PR #294 (merge `60ff0fea`), verified at `912ccd90`. A starter application no longer writes its own MCP security chain, `JwtCallerContextExtractor` or `PrivacyMetrics`: the starter supplies a bearer-JWT chain for the exact MCP path (order 10, never backs off), a catch-all chain that backs off to any application chain, the extractor and a Micrometer `PrivacyMetrics`, and `dataprism.metrics.sink` defaults to `micrometer` when Micrometer is present. `MetricsWiring` is its own auto-configuration at `LOWEST_PRECEDENCE`, after Boot's metrics registry configurations and before `DataPrismAutoConfiguration`. Startup refuses `MISSING_MCP_SECURITY` when the MCP chain is absent. Excluding the starter now takes four classes: `DataPrismAutoConfiguration`, `JwtDecoderSupport$Configuration`, `McpSecurityWiring` and `MetricsWiring`.
**Cost:** Six review rounds, three owner-approved runs past the round cap and one design pass. The load order was the hard part: the chain first sorted by name and lost to Boot's own chains, and the exclusion list grew from three classes to four when `MetricsWiring` had to be split out. The decisive defect, f-7krc, came from the external PR review and no internal review caught it: `MetricsWiring` sorted before Boot's metrics registry, so it saw no `MeterRegistry`. The unit tests had passed because they loaded the classes in a hand-made order, so load-order claims need a test that uses Boot's own sorter. The MCP chain matches the decoded servlet path, not the raw request URI, which departs from the server chain on purpose (n-exw1); aligning the server is a follow-up. A real-Tomcat test of `/%6Dcp` was needed to prove it. The brief's three-class exclusion note went stale and 281 would have copied it (f-9mst). `McpHttpEndToEndTest` failed twice in CI with a JWKS PKIX error and passed on rerun; see `known-flakes.md`.

## 2026-12-17 — 277: configured JSON sources in an embedded starter application
Brief and Outcome: `docs/plan/tasks/retired/277-json-sources-in-embedded-starter.md`; landed as PR #292 (merge `33446032`), verified at `064476dd`. `data-prism-spring-boot-starter` now depends on `data-prism-connectors-rest`, so one dependency also serves configured JSON sources; the connector stays inert until `dataprism.json-sources.config-location` is set. The property now binds from `application.yaml`, as one value or a list, and a single value is never split at commas. With it set, Java-first sources keep the application's own `JsonTreeScrubbingEngine` and the audit record keeps the application's own `ParameterFingerprinter`. The published artifact set is unchanged: 45 jars before and after.
**Cost:** Most of the wiring already worked, and the first build proved it: the YAML-only, mixed and inert cases passed over real MCP HTTP before any change. The real defects were found in review, not by that proof: the YAML form refused as an unknown property (Spring's strict check skips system properties, which is why the system-property tests passed), the connector's `RestClient` and string set competed with the application's beans, and the connector rebuilt the engine and the fingerprinter from their parts, so a record the application's engine refused was answered. The first red-on-base count was wrong (13 tests, 8 failing; the correct figure is 15 and 10, n-gar1). Do not treat a passing wiring test as proof that the customised beans survive. One residual remains by decision: `config-location` set with its sources not served does not refuse yet; task 323 closes it before the 0.9.0 freeze. A fork of the integration-tests Surefire run hung once after all tests passed and the rerun passed; see `known-flakes.md`.

## 2026-12-17 — 275: configured JSON source fields keyed by restricted JSONPath
Brief and Outcome: `docs/plan/tasks/retired/275-key-json-fields-by-jsonpath.md`; landed as PR #291 (merge `96ccea4f`), verified at `251d54ae`. A `json-sources:` field key is now a bare name or a restricted JSONPath, at any depth and through arrays, and `subject-json-path` takes the same syntax. `nested` and `nested-catalogues` are retired with `JSON_SOURCE_NESTED_CATALOGUE_RETIRED`. A path covers only the form it declares, has at most 15 steps, and every refusal the grammar raises is coded. Output for 16 recorded old-style cases is byte-identical to base.
**Cost:** The depth limit took two rounds: the first rule (16 objects below the top level, n-t1c0) was wrong because the final scan of the whole response gives up on a shallower tree, and the shapes had to be run through the real orchestrator and validators (n-vxfh) before the limit held at 15 steps. Core could not describe a leaf as both `name` and `name[]`, so the planned reuse of `ScrubPlanDescriber` was dropped and the per-position describer kept. Do not retry a container-metadata fallback: a path that covers only the form it declares is what stopped an undeclared form passing. The path-engine tests were not written first (the engine commit precedes them); the owner accepted the exception and the tests were run on base afterwards, 49 run, 49 fail. Two files that needed a rewrite were missing from Owns and were added after the fact.

## 2026-12-16 — 273: defaulted low-stakes settings, JWT and writer id from Spring
Brief and Outcome: `docs/plan/tasks/retired/273-default-low-stakes-settings.md`; landed as PR #288 (`7ed0984d`), verified at `b1c8dad7`. A starter user no longer sets the privacy profile, the scope lifetime, the identity resolver (while one source is served), the topology or the transport mode, nor the JWT issuer, keys and audiences or the audit writer id: the JWT settings come from Spring's `spring.security.oauth2.resourceserver.jwt.*` keys and the writer id from `spring.application.name`, and one INFO report lists every defaulted or derived value. The `dataprism.security.jwt.*` keys are retired and refuse `JWT_SETTINGS_MOVED`. With two or more sources and no resolver chosen, startup refuses `MISSING_IDENTITY_RESOLVER`; the check is a presence rule, not a guess at which bean injection picks. The starter's auto-configuration now loads last, so an extension's `@ConditionalOnMissingBean` bean wins over a default.
**Cost:** The brief took five amendments and the review round cap was passed three times with the owner's approval: the last wording round, f-8gq9, and f-031p with every listed mutant run. The first guard decided by instance type, then by the resolver injection selects; both failed on a hidden `@Primary` bean, and the rule that held is presence of our default plus any other resolver. Load order was the second surprise: pinning `beforeName` on the main class made extensions lose, so the decoder became its own auto-configuration. Two things would have avoided most rounds: run every mutant a brief lists before the first review, and put open low findings that contradict a criterion into the fix round instead of leaving them. Do not retry deciding by instance type, and do not treat a lazy Object-typed resolver as seen (the guard checks once). CI on PR #288 failed twice on Docker Hub's 429 rate limit and passed on the third run with no code change; that is an infrastructure fault, not a flake.

## 2026-12-16 — 274: the restricted JSONPath library
Brief and Outcome: `docs/plan/tasks/retired/274-restricted-jsonpath-library.md`; landed as PR #286 (`441a020d`), verified at `3b002c43`. `connectors.rest.jsonpath` now parses a restricted JSONPath, refuses a path set that holds equal or leaf-crossing paths, and walks a JSON tree to report each value once as covered, uncovered or a shape mismatch, with no value or undeclared key in any message. Nothing calls it yet; 275 wires it in. 46 tests, 187 of 187 PIT mutants killed.
**Cost:** The walker's contract was not settled by the brief and took four amendments in review: undeclared keys render as `<undeclared>`, a leaf accepts an array of scalars at any depth, and an empty object or array at an undeclared position is reported uncovered. State the whole contract as a table before building the next walker; fixing it case by case needed a new round each time. Two costs are left for 275: the walk builds a location string per scalar and rescans nested arrays under a leaf, so a deep and wide hostile body can use a lot of memory, and `JsonPath.parse(null)` throws. The brief of 275 had one criterion that dropped the root-leaf REMOVE exemption; it is corrected in the record PR.

## 2026-11-16 — 321 and 263: 0.8.0 released
Briefs and Outcomes: `docs/plan/tasks/retired/321-cut-0-8-0.md` and `263-soak-the-0-8-core-including-the-cluster.md`; soak record `docs/plan/perf/soak-0.8.md`. 0.8.0 is tagged (`v0.8.0` at `78f326f1`, the merge of release PR #279; annotated, 2026-11-15) and published to Maven Central (13 modules), the ghcr image (`ghcr.io/aindriub/data-prism-server:0.8.0`) and the MCP registry, with GitHub release v0.8.0 and the advisories GHSA-hcfg-rxg3-mgw6 and GHSA-f94h-6mxv-c957 published on 2026-11-16 (affected `<= 0.7.1`, patched 0.8.0). Runs: `release` 43706284430, `publish-image` 43706284392 and `publish-central` 43706284382 on the tag push; Central dispatch 43708688672; image dispatch 43950825283; MCP registry 43952931750. The soak record (PR #281, `73e4216c`) holds the 8-hour single-node and 4-hour three-member runs on `78f326f1`.
**Cost:** The soak did not pass as written. On the single node the driver keeps source labels and page links across its scope rotation at about 6 h, so 19 `SOURCE_NOT_AVAILABLE` refusals were the harness's doing; the owner amended AC2.5 on 2026-11-15 (D8) rather than fail the run. Five other criteria (single node AC2.4 and AC2.6; three members AC2.1, AC2.3 and AC2.4) could not be verified because the harness and the member image do not record the figures. The fault, key-change, hostile-member, partition, skew, capture and 500-source runs were not made, each needing an input only the owner has, and the raw result JSON was not kept, so the per-operation refusal split is inferred from the code. The owner found no product defect and let the tag proceed; the nine successors in `perf/soak-0.8.md` are still to be filed. Do not cite this soak as evidence for the unverified criteria. The cut's first verify also failed on a false claim that 120 Pillow alerts had auto-closed. The post-publish reruns (clean-checkout `docker compose up`, the quickstart walkthrough capture, the `SMOKE_IMAGES=published` smoke), the `docs/verifying-releases.md` checks and the portal File Count confirmation before dispatch are not recorded.

## 2026-11-13 — 315 to 320: 0.8.0 pre-cut wave 1, the HTTP guard documented and its contract stated, review items closed, Dependabot triaged
Six small tasks cleared the way for the 0.8.0 cut. 315 put the HTTP inbound guard's behaviour change in the CHANGELOG and migration notes. 316 and 317 corrected the claims that 312, 310, 311 and 313 reviews showed the code does not support. 318 stated the `HttpTransport.servlet()` contract and added guard tests for the size cap. 319 made the audit health detail name the date of a size-capped segment. 320 pinned Pillow 13.0.0 in both docs-site manifests (clearing 116 alerts) and proved that none of the 76 resolved runtime coordinates carries an advisory. Dependabot #246 and #148 were closed as superseded; #245, #244, #247 and #229 were deferred to 0.9.
**Cost:** The documentation tasks needed two review rounds each (316) or one (317) because the first wording again said more than the code does: "recorded in the audit trail" for a code the audit never carries, "every ordinary write takes a lock" with one budget write that does not, an allowlist on a type that holds none. Check each new clause against the cited line, not against the page it replaces. 320 failed review once: the Outcome grouped coordinates instead of listing them, and the first count of 66 missed 10 that arrive through the actuator starter; list every coordinate and page the advisory query to the end. 319's first index-edge tests passed against the old pattern; mutate the pattern before trusting a negative test. The owner accepted the by-value reading of 317 AC6 rather than another round. Local `-Dtest=` runs of the integration tests bypass the surefire split (follow-up in `PLAN.md`).

## 2026-11-13 — 303, 305 and 308: three CI flakes closed, one of them a product fix
Briefs and Outcomes: `docs/plan/tasks/retired/303-*.md`, `305-*.md`, `308-*.md`. Landed on `main` as PR #266 (`3492b092`), PR #267 (`6eda6319`) and PR #265 (`bb0cf984`), each verified PASS and APPROVE. Two `MemberCardTest` waits and the `HazelcastOversightTest` grace-clock test now wait for the state they assert on. The MCP HTTP transport now refuses a `tools/call` or `initialize` with non-convertible params through `HttpInboundGuard` (400, -32602) instead of the SDK's 500, and no SDK error body carries a stack trace.
**Cost:** 303 and 308 were test defects found by forcing the interleaving (holding the first card build, holding the wrapper's executor); do not add sleeps or retries to these tests. 305 took three attempts and several owner decisions before it was a product fix: the "no bytes" symptom looked like a test or port problem, and a raw-socket repro showed the SDK 500 with a stack trace and a closed socket. Tomcat closes the connection after any 400, so the refusal sends one `Connection: close`; do not try to keep the socket alive. A direct `transportProvider()` mount bypasses the guard, accepted. The 404 variant at `refused:152` was never explained.

## 2026-11-12 — 314: the 0.8 migration notes and changelog
Brief and Outcome: `docs/plan/tasks/retired/314-write-the-0-8-migration-notes-and-changelog.md`. Landed on `main` as PR #262 (`703528ae`), verified PASS and APPROVE at `70c4ac8e`. `docs/migration-0.8.md` now walks an integrator from 0.7.1 to 0.8 with before and after for each breaking signature, and `CHANGELOG.md` `[Unreleased]` lists the 0.8.0 changes. Wave 14 is complete.
**Cost:** Review round 1 found the removed public constructor `SensitivePatternValidator(SensitiveDataScanner)` missing from both files; 313's handed-over facts list had missed it too, so lists handed between tasks must be checked against the code diff since the last release tag, not copied. The tester's scope check flagged the task file because the orchestrator appended review findings to it; that is review-round scope, not a breach. Five docs follow-ups remain (PLAN.md, "Wave 14b follow-ups").

## 2026-11-12 — 310, 311, 312 and 313: the 0.8 docs for key rotation, the keyed audit chain, the cluster's seals and trust, and case authorisation
Briefs and Outcomes: `docs/plan/tasks/retired/310-*.md` to `313-*.md`. Landed on `main` as PR #260 (`1036a6c0`), PR #259 (`4001d053`), PR #258 (`3a4ea595`) and PR #257 (`52781007`), each verified PASS and APPROVE. Task 213 was split into these four parallel docs tasks with disjoint file sets, plus 314 (migration notes and changelog, next). There is now a key-rotation guide, documentation of the keyed audit chain and the 1.0 decision records, a statement of what the 1.0 cluster seals, verifies and trusts, and documentation of case authorisation, recognisers and FREE_TEXT.
**Cost:** The reviews found overstated protection, not wrong syntax. 312 needed two rounds for seven P2s (deletion still destroys sealed entries, the fence is best effort, a consumed-tombstone map nothing writes to, an environment resolver that exists only in the packaged server); 311 failed its first verify for dating the keyed chain as shipped on one day when three tasks built it over two weeks, and calling unreleased 0.8.0 "since 0.8"; 310 sent a name-key change to cluster steps that destroy the cluster key. Claims were checked against code lines, not against the task briefs, and that is what caught each of these. The Low and Note findings are in PLAN.md under "Wave 14a follow-ups"; do not re-review the pages for them.

## 2026-11-12 — 307: soak provenance records the truth or says unknown and refuses
Brief and Outcome: `docs/plan/tasks/retired/307-soak-provenance-never-a-plausible-false-identity.md`. Landed on `main` as PR #254 (`64af8265`), verified PASS and APPROVE at `d2e7dd91`; owner review round 2 had nothing Medium or above. The soak harness no longer prints a plausible identity it cannot support: failed lookups give `unknown` and refuse, a reused image is relabelled with the snapshot's own commit and dirty flag, stopped members are compared too, the content hash includes file modes, dirty is derived from the snapshot against the pinned HEAD sha, and `memberBuild` is `unrecorded` unless the target is the overlay.
**Cost:** Three review rounds. Round 1 found a race: the commit label was read before the snapshot copy and `dirty` against symbolic `HEAD` after it, so a commit in between gave old SHA with `dirty=no`; pin the full sha once. Round 3 (the owner) found two Mediums: the hash group returned only the mode pipeline's status, so a failing content `shasum` (a dangling symlink) still yielded a 64-character hash, and the throwaway-index `git add` inherited `core.fileMode=false`, staging executables as 644 so a clean tree was always dirty. The agents' throwaway-repo demonstrations were denied by permissions, so the owner ran them. The flake `HttpParseErrorLeakTest` appeared twice in the verify and CI of this PR, with a new 404 variant (known-flakes, task 305). Follow-ups 254-3 to 254-10 are in `PLAN.md`; do not trust a relabel to keep running containers valid (254-3).

## 2026-11-12 — 309-F1: stdio leak tests require end of stream and the child's own exit
Brief and Outcome: `docs/plan/tasks/retired/309-F1-stdio-leak-test-reader-and-exit-checks.md`. Landed on `main` as PR #252 (`4059d4bd`), verified PASS and APPROVE at `88d8295b`; owner review of PRs #251 and #252 had nothing Medium or above. `StdioParseErrorLeakTest` and `StdioSdkLogPinTest` now record end of stream and any `Throwable` a reader ends on, and fail unless both readers reached end of stream. They close stdin and wait up to 10 s for the child to exit on its own with status 0 before any `destroy`, so output written during shutdown is now checked. To make that possible `ExampleApplication` closes the server gracefully and exits 0 on stdin EOF (the MCP stdio shutdown sequence), with no change under `data-prism-mcp/`.
**Cost:** The launcher used to end in `Thread.currentThread().join()`, so a test-only `waitFor` could never succeed; the exit had to be added to the launcher, which also changes the fixture server for agent clients. EOF is detected on raw stdin, before the guard and SDK have drained queued lines, so a piped client's last replies can be dropped (252-1, needs a `data-prism-mcp` hook and its own task); do not treat the launcher exit as a complete drain. If `closeGracefully` throws, `System.exit` is skipped (252-2). The scope check `wc -l | grep -qx 0` fails on macOS because `wc` pads its output; use `grep -c` or `test -z`. Follow-ups 252-1 to 252-5 and 251-1 are in `PLAN.md`.

## 2026-11-11 — 309: stdio leak-test teardown reads child stderr to the end or fails
Brief and Outcome: `docs/plan/tasks/retired/309-stdio-leak-test-teardown-fails-open.md`. Landed on `main` as PR #249 (`8c41a1f1`), verified PASS and APPROVE at `59dca0eb` on the second verify; owner review round 1 had nothing Medium or above. `StdioParseErrorLeakTest` and `StdioSdkLogPinTest` now tear the child down with `toHandle().destroy()`, wait up to 10 s with a `destroyForcibly` fallback, join both reader threads to end of stream (the existing 5000 ms) and fail if a reader ended on an `IOException` or is still alive. A `doesNotContain(SENTINEL)` check can no longer pass on truncated stderr. This fixed the `errorWrongType` flake from PR #243.
**Cost:** The cause was `Process.destroy()` on JDK 25 also closing the parent's stderr stream, so unread output was lost and the drain swallowed `Stream closed`; it reproduced 2 in 200 in a one-CPU Linux container and every time with a 100 ms stderr lag, so do not chase it as a timing flake or add retries. Attempt 1 (`dc86ab24`) joined each reader for 10 s against an AC4 that allows only the 10 s `waitFor` beyond existing timeouts, and its Outcome did not name `errorWrongType` for the base-commit failure or show a mutation failing the two `assertSdkErrorReply` cases; attempt 2 fixed all three. The review left a security gap: "fully read" is inferred from the absence of an `IOException`, and the child is signalled right after stdin closes, so output it would still write is never checked (309-F1, wanted before the cut). AC5's scope check fails as written because the orchestrator's attempt-1 note in the task file (`e55f9010`) is in the PR diff. The `MemberCardTest` later-wrapper flake (task 303) also failed this PR's CI on `build (21)`, its first sighting there.

## 2026-11-11 — 263 Part A: soak scaffolding for the 0.8 core, single node and three-member cluster
Brief and Outcome: PR #243 body (Outcome); the brief's Part A history is kept in `docs/plan/archive/TASK-263-2026-11-11-part-a.md`, and `docs/plan/tasks/263-soak-the-0-8-core-including-the-cluster.md` is now the Part B contract (263 stays open). Landed on `main` as PR #243 (`95cfee34`), verified PASS and APPROVE at `5a21a82e` on the second verify; code review clean at that head; owner review round 4 had nothing Medium or above. `load-test/` can now drive a scenario mix (`entityContext`, targeted calls, `listSources`, `describeSource`, `follow`, `invalidLink`) and a `target` mode against an external endpoint; `load-test/soak/` holds the two soak scenarios, a Compose overlay (three members behind an HAProxy load balancer with session affinity), a snapshot-built image step with content-hash tags and provenance stamps, seven fault scripts, the startup-refusal probe, the member-port capture, the link-timing script and an empty `docs/plan/perf/soak-0.8.md` template. Nothing was soaked: the owner runs the 8 hour and 4 hour soaks, and the faults and captures that need owner inputs, at the 0.8.0 release cut.
**Cost:** Seven owner amendments and six review rounds: the first scaffold grew from a scenario file set into a driver change (mix, target mode, harness server resolver) and a build system. The capture check first grepped a subject-id shape no run ever sent, so it could not fail (243-1); the positive control that plants an id is what makes it a test. Three overlay smokes ran on an image of unknown provenance (a stale local `:0.8.0` tag), so a build-from-checkout overlay, then a snapshot-built image with `pull_policy: never`, a stamp, and identity lines in every summary replaced them; do not smoke against a tag you did not just build. nginx round robin broke MCP sessions (a session lives on one member), so the load balancer is HAProxy with affinity on `Mcp-Session-Id`. The readiness probe defaulted to the authenticated actuator path and always read 401. `load-test/pom.xml` cannot take a sentinel default for the core version (the enforcer resolves dependencies first), so the core dependency is in a profile and `run.sh` passes the version. The first verify failed on AC19 (the Outcome's run record). Two flakes surfaced in CI and are test defects (308, 309; known-flakes). About 45 Lows and Nits from the owner's review and our reviews are open in PLAN.md; 307 groups the provenance ones.

## 2026-11-10 — 260 and 261: freeze tests for the public surface, and the 0.8 agent-led surface, operations guide and shipped codes documented
Briefs and Outcomes: `docs/plan/tasks/retired/260-freeze-tests-for-the-public-surface.md` and `docs/plan/tasks/retired/261-document-agent-led-surface-operations-and-shipped-codes.md`. Landed on `main` as PR #240 (`3bf5405f`, task 260) and PR #239 (`c39ae681`, task 261).
Seven architecture tests and a golden `tools/list` now fail when a code, closed vocabulary, Hazelcast map name, operator endpoint, single-word code, SPI signature or the `follow` length default changes without its checked-in list changing in the same commit (PR #240). The 0.8 tool reference, audit keys, startup refusal index, a draft `docs/operations.md`, the migration notes and the `[Unreleased]` CHANGELOG now exist, and every code in 260's set is on a user page except those 213 owns (PR #239).
**Cost:** 260 took four review rounds and one failed verify. The first operator-endpoint and SPI tests loaded classes from the server module, which `verify` repackages as a Spring Boot jar, so they passed under `-am test` and failed under full `verify`: read source, or load from each module's `target/classes`. The single-word-code check first matched code shapes and missed two the server really uses; scanning every single-word literal against a reviewed exclusion list worked. `toGenericString` prints `sealed` on JDK 25 only, so modifiers are rendered by hand. 261 first derived S3 from the register and a grep, which missed `LEGACY_OVERSIGHT_STATE` and two audit-projection codes; re-deriving from 260's `codes.txt` with `rg -w` found them. `follow` and `_links` examples were not captured because no fixture enables links (task 306). Do not claim a code is documented from a header skim.

## 2026-11-10 — 304: client content kept out of the SDK's inbound parse-error logs, on stdio and HTTP
Brief and Outcome: `docs/plan/tasks/retired/304-no-client-token-in-sdk-stdio-parse-errors.md`. Landed on `main` as PR #237 (af2fb46c), verified PASS and APPROVE at 159ec3fb. A malformed inbound message now puts no client-supplied content in any SDK log line at WARN or above on stdio or streamable HTTP, and no longer ends a stdio session. On stdio a new `StdioInboundGuard` frames lines like the SDK and refuses non-JSON, non-JSON-RPC and wrongly typed messages as `-32700` or `-32600` before the SDK sees them. A new `ContentFreeMcpJsonMapper` decorates the engine's mapper on both transports and the server, so a failed read or conversion throws a fixed message with no cause. HTTP's whole-body ERROR line for valid non-JSON-RPC input is closed too.
**Cost:** The first design had two guard passes; a wrongly typed `method` or `error` passed them, made the SDK's `convertValue` throw and closed the session, so the owner added a third pass. The leak tests first ran with SDK DEBUG suppressed by the WARN pin, so the guard's DEBUG bypass was untested until A to D and F got `io.modelcontextprotocol=debug`; do not run those cases under the pin. Mutation 5 (`wiring.json()` straight to `McpServer.sync(..).jsonMapper`) survives every integration test because the SDK converts inbound messages with the transport's mapper; only the AC5 unit test catches it, by owner decision. Mutation 1 broke `initialize` rather than showing a leak. Logger level OFF and an HTTP servlet filter were rejected. SDK DEBUG output of the raw HTTP body remains a named residual: plain-Java embedders must keep `io.modelcontextprotocol` at WARN, and 261 says so. Eight Lows and Nits are in `PLAN.md` as "304 follow-ups".

## 2026-11-10 — 255: links, follow and key resolvers wired into Spring, with the link surface scanned for leaks
Brief and Outcome: `docs/plan/tasks/retired/255-wire-links-follow-and-key-resolvers.md`. Landed on `main` as PR #236 (4948646e), verified PASS and APPROVE at 6333987f. With `dataprism.links.enabled`, Spring now binds `dataprism.links.*` and `dataprism.key-resolvers.*`, builds the codec, keys, attempt gate and limiter, registers `follow` and page links, collects `KeyResolver` beans and publishes a `linkKeys` health signal. A joining member (`tcp-ip`, `kubernetes`, or an application-supplied `PrivacyCluster`) without a `ClusterWideLinkAttemptLimiter` refuses startup with `MISSING_SHARED_LINK_LIMITER`. `PiiLogScanTest` and `AuditFilePiiScanTest` scan the link surface for tokens and descriptions.
**Cost:** The limiter preflight first called `getBean` to ask `clusterWide()`, which builds the application's limiter before any `BeanPostProcessor` exists (unbound properties, or a Hazelcast member started from unbound settings); the owner chose a marker type judged from bean definitions only, so do not read `clusterWide()` or instantiate in a `BeanFactoryPostProcessor`. Skipping the default limiter by bean name let an application bean take that name; it is skipped by definition origin now. Two link scans set different JVM-wide trust stores and failed with PKIX in one fork, so they have their own surefire fork; `-Dtest` still runs a selected class in both executions and the TRACE pin fails there. The scans first proved themselves non-vacuous by injecting synthetic lines, which the review rejected; a real `LOG.trace` of the link in `DefaultContextOrchestrator` fails the scan only at TRACE, so that fork logs at TRACE. `@Order` on resolvers cannot be observed because `KeyResolvers` sorts by name (owner decision: name order). `/verify` failed attempt 1 only because no Outcome showed the new tests failing on base. The inventory count 69 to 77 was an owner-approved edit outside Owns. Review follow-ups are in `PLAN.md`.

## 2026-11-09 — 253, 286, 301 and 302: the follow tool, cluster security on readiness, links from configured JSON sources, the pinned SDK logger
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. Wave 11 landed on `main` as one PR per task: #224 (301, 2026-11-07), #226 (286, 2026-11-07), #225 (253) and #227 (302, 2026-11-09). 253 adds the `follow` MCP tool, registered only when links are enabled (new `linksEnabled` overloads; Spring wiring stays off until 255), with reserved argument names audited through `FollowRequest.rejectedArguments` and `follow`, `list_sources` and `describe_source` added to `OVERSIGHT_TOOLS`. 286 adds the `clusterSecurity` health contributor to the readiness group (DOWN on an unverified member, a sentinel or key mismatch, a stale pause document or unavailable cards) and fixes the re-identification index feed ignoring `lock-timeout`, the two-rule "is this the starter's cluster" check and a gauge test that could not see a double registration. 301 makes links follow `ScrubbingEngine.chainableView`, so configured JSON sources issue links, and adds `description.namespace-types` in YAML. 302 pins `io.modelcontextprotocol` to WARN on stdio and Spring, so client arguments stay out of DEBUG logs.
**Cost:** Verification differs by task. 253 was verified PASS (full `verify`, 4,920 tests, 0 failures) and APPROVE at 548e756e, the PR head; the owner accepted its edits outside `Owns` as review-round scope (the `FollowRequest` move to `orchestration`, `FollowToolAuditTest`, the `OVERSIGHT_TOOLS` names, `docs/configuration.md`, the 255 note and `4cc04ea0`, a stale import in 301's `ConfiguredJsonLinksTest`). 286, 301 and 302 have no verify verdict from the record session; the owner merged them with CI green, and their outcomes are the PR bodies. The `FollowRequest` move was forced by CI: `KeyResolverArchitectureTest` forbids mcp importing `orchestration.links`, so do not put request types there. 286 shipped with `clusterSecurity` never joining `readiness`, because Boot adds that group in a post-processor at lowest precedence that ran after ours; the fix is `afterName` on Boot's `AvailabilityProbesAutoConfiguration` and a test on the real group, so test the real `HealthEndpointGroups`, not a stub. 301 first returned `core.engine.ChainableView` from `core.spi`, which broke the dependency rule, so both types moved to `core.spi`. 302 measured a leak above its pin, left open: on stdio a malformed line with a bare token can put that token in an ERROR stack trace (Jackson quotes it), and the HTTP transport's line was measured but not driven by a real request; its first stdio test hung because it sent `ping` before `initialize`. This session found that MCP SDK 2.0.1's stdio transport dropped replies under concurrent sends ("Failed to enqueue message"), which failed #225 and #227 on Java 25 and looked like those tasks' own defects; PR #228 (SDK 2.1.0, merged 2026-11-09 as 35e78b2c) fixed it, so if a stdio test loses replies on Java 25, check the SDK version before the test. Two new `MemberCardTest` flakes appeared in PR builds (the pause-digest test at :1830 and the later-wrapper start test at :1767); both are in `known-flakes.md` as `open` and filed as task 303 (PR #230), which stays open. Do not mark them fixed until 303 decides test defect or product defect. Open from this wave: 302's stdio leak needs a coordinator decision, and 213 or 261 should extend the aggregate-health warning at `docs/configuration.md:496` for `clusterSecurity`.

## 2026-11-06 — 252, 254 and 300: following one link, the limits and catalog in Spring, tool input validated in the handlers
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. Wave 10 landed on `main` as one PR per task: #219 (252), #221 (254) and #220 (300). 252 adds `ContextOrchestrator.follow`: one sealed link goes through the same fetch, scrub and validate pipeline as `get_entity_context`, direct or translated through a key resolver, with a deadline, a read budget and a size check on every successful return. A source may declare `SourceDescription.namespaceTypes`; a multi-type source with no mapping is not a link target. 254 binds `dataprism.limits.*`, `dataprism.catalog.*`, `dataprism.paging.*` and the link key in Spring, registers `list_sources` and `describe_source` on HTTP and stdio, builds `CatalogQueries` from the orchestrator (299's obligation is now met in a running deployment) and refuses a raw `FactoryBean` that would replace a guarded bean. 300 turns MCP SDK input validation off on both transports and validates in the handlers, so a schema-invalid call is authenticated, audited once and counted, and answers `TOOL_INPUT_INVALID`. Owner decision: a schema-invalid call always refuses, even with a genuine token.
**Cost:** 252's entity type for the followed read took two rounds. The first reading took the alphabetically first declared type, which shows an arbitrary type on the response envelope for a multi-type source; the answer was a per-namespace mapping, and a source with several types and no mapping is not a link target (this overrode four lines in three design documents). Do not guess the type. Status-only answers (no keys, a failed resolver, a timeout before the first read) first returned without the size check, because `follow` had several successful exits; `followChecked` now returns only a pending value and one finishing step builds every response, guarded by a reflection test. A deadline that holds only around reads missed the budget reservation for translated follows; the recheck after `budget.reserve` is the bound, since the reservation API takes no deadline and its own wait is still unbounded. 254's guard for a raw `FactoryBean` or `@Bean Object` went through three shapes: a one-shot post-processor missed a factory on the first-instantiated configuration class; a per-bean watcher fixed that; a post-singleton check was removed as redundant in round 1 (a mutation showed no test failing) and restored in round 2 for the cases the watcher cannot see. Residuals stay: a post-processor that replaces a guarded bean under its own name, Spring's own type check creating a raw factory half-wired, and lazy singletons never created. `dataprism.limits.max-sources` below 8 now refuses startup unless `unselected-source-limit` is lowered, so the load harness's `ServerProcess` passes a per-run link key and the scenario's `maxSources` (the harness itself was not run). `unselected-source-limit` and the paging lifetime bind as text, because a numeric or `Duration` binding would give Spring's `BindException` instead of a stable code. 300 had to decide what a schema-invalid call carrying a `page` is. Treating a genuine token beside a bad field as valid would let it resume a page; the schema-breaking `page` now goes to the gate as an unreadable token (or `LINK_TOO_LONG` over the length), so each attempt counts once and a genuine token never resumes beside invalid input. Review round 1 also found that the gate does not count an empty token, so `""` is mapped to the unreadable one. The SDK still refuses a malformed envelope and an unknown tool name unaudited; do not try to cover those from a handler. The SDK logs every inbound message at DEBUG, arguments included; that is task 302, not 300. Tests were written first and run red in all three tasks. The load harness, the `*IT` packaged-jar tests and the Hazelcast suites were not run locally in 254.

## 2026-11-06 — 293 and 299: accepting a confirmed crash line for retention, describing a source by name
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. Wave 9 landed on `main` as one PR per task: #217 (293) and #216 (299). 293 adds `AuditChainVerifierCli accept-crash-line`, which records a `CRASH_LINE_ACCEPTED` checkpoint (segment name, byte offset, SHA-256 of the line bytes) after eight checks, with exit code 6 on refusal. Purge then tolerates exactly that line in the rule 4 hashed verification, and in the verification of a partly deleted day, and nowhere else. 299 adds a by-name `describe(sourceName, ...)` to `ScrubbingEngine` and `ContextOrchestrator`, so `describe_source` now describes a configured JSON source through the engine that scrubs it; `CatalogQueries` takes the orchestrator instead of the scrubber and adapter list. The 0.8.0 obligation that `describe_source` must not refuse configured sources is met by code; 254 must still wire the `CatalogQueries` bean from the orchestrator.
**Cost:** 293's brief had a false premise. It said a genuine accepted line would trip rule 6 and so rule 6 must skip it; it never does, because the recorder accepts it as the next record, and the skip only loosened a check (cutting a day's tail after acceptance then purged where rule 6 (a) should refuse). Review round 1 dropped the skip, so acceptance is rule 4 only; do not restore it. The brief's "partly deleted anchored day" scenario cannot occur, since `deleteDay` removes the highest index first. Round 2 found that an accepted fragment left after a failed delete still raised `INTERRUPTED_WRITE_FRAGMENT` and blocked purge for ever; the partial-day check now tolerates an anomaly only on a line matching an accepted one exactly (name, offset, hash). Tests were written first and run red (116 of 116) before the command existed. 299 failed first on the obvious shape: routing by source name before looking at the model type is wrong, because a Java-first model can be named like a configured source, so the engine routes on model type first. `dataPrismScrubber` is the Java-first engine and cannot describe a configured source; describe from the orchestrator bean. `ConfiguredJsonPayload` is package-private, so the integration test reaches the class through the adapter's `responseType()`.

## 2026-11-06 — 249, 250, 251, 272, 287, 291, 296, 297 and 298: configured-source descriptions, the catalog tools, sealed links on results, bounded source-call threads, the trusted-network rule on plain-Java entry points, the node cap, audit-sink writes that survive an interrupt
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. Wave 8 landed on `main` as one PR per task: #203 (296), #204 (291), #206 (272), #207 (249), #208 (251), #209 (250), #210 (287), #213 (298) and #214 (297). 249 gives configured JSON sources a description, chainable fields, a by-name `describe` and a list of config files. 250 adds the paged `list_sources` and `describe_source`. 251 issues sealed `_links` on `ANSWERED` per-source results when link issuing is on. 272 runs source calls on bounded platform threads (128 slots, 32 per source). 287 makes the trusted-network rule fire on any member reachable beyond its host, on the plain-Java entry points as well as Spring. 291 caps one source value at 1,000,000 nodes (`SOURCE_TREE_TOO_LARGE`). 297 moves audit-sink writes onto an internal thread so an interrupt cannot poison a sink. 296 and 298 fix test races. Owner decisions: 272 accepts the plain-socket interrupt residual, so an adapter on a blocking-socket client must set a read timeout (the quickstart does); tool input validation moves into the handlers (task 300) so every attempt is authenticated, audited and counted, chosen over amending the SDK-validation design; 0.7.x gets a security advisory (a draft exists, unpublished) and no 0.7.2, and the work goes on to 0.8.0.
**Cost:** The review of 250 and 251 found two gaps the briefs missed, and they became tasks. The MCP SDK validates tool input before a handler runs, so a schema-invalid call gets no authentication, no audit event and no limiter count; tool tests call handlers directly and so never saw it (task 300, which turns SDK validation off and validates in the handler). Every configured source shares one model class, so `describe_source` refuses all of them (task 299, a 0.8.0 release obligation); do not describe a configured source by class. 287's first shape judged "this member joins others" and let a keyed member bound to 0.0.0.0 with no joiner start undeclared; the rule is reachability beyond the host, and `launch` must judge the addresses the sockets really listen on after start. 250 first passed validators an empty `emitted` set, so a generated alias label with a sensitive shape was refused; only ALIAS labels belong in `emitted`, and a real name with that shape still refuses. 251 first carried a `tokenExpiry` that duplicated the scope expiry (which already includes the token's), and keyed its link dedupe without the target namespace, which dropped the second of two resolvers with different `toNamespace`. 249 split a single `config-location` at commas and let a structure at a root leaf through under `REDACT_AND_WARN`; the guard now refuses it as `NESTED_LEAF_NOT_SCALAR`, not `UNCLASSIFIED_STRUCTURE`. 291's first draft undercounted nulls and over-depth values and recounted a refused position; four mutants still survive (map entries, `map()`, the array-node loop, the object-node path) and are a follow-up. 297 deadlocked when `FileAuditSink.record` stayed `synchronized` around the hand-off; do not re-add it, and the hand-off guard must catch `Error` as well as `RuntimeException`. Its price is that a hung disk holds a request uninterruptibly, accepted as fail closed. 296 could reproduce only one of the listed flakes (`ApprovalIdLockTest`, a 1.5 s real lease on a slow runner); do not add retries or `@Disabled` for the rest, which stay `open` in `known-flakes.md`. 272's `Thread` per call cannot be interrupted out of a plain `java.net.Socket` read, so the interrupt residual is a documented requirement on adapters, not something to fix in the executor. The wave-6 rule that the interrupt flag is not restored "to protect the audit sink" lost its reason when 297 landed; reconsider it (PLAN).

## 2026-11-04 — 211, 228, 247, 256, 292 and 294: keyed audit chain configuration, the sealed leased pause document, labels per scope and targetSources, cross-validator key redaction, retention anchors from hashed records, harness flake fixes
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. Wave 7 landed on `main` as one PR per task: #188 (211), #189 (247), #191 (228), #192 (292), #193 (256) and #196 (294), with #195 (label length) and #186 and #187 (card-write bound and `ApprovalRaceTest` lock wait) alongside. 211 exposes the keyed audit chain, retired audit keys and the segment size cap through `dataprism.audit.*`, and extends the cluster-key shared-key check to the audit keys. 247 makes a source's label one decision per request (scope pattern and `EXPOSE_SOURCE_NAMES`), adds `targetSources` to `get_entity_context` and `compare_entity_sources`, and records the `names` audit key. 228 replaces the pause flags with one sealed, observed-remove pause document with a freshness gate, finishing at contract version 2.45. 256 makes each leak validator redact the keys the other flags. 292 builds retention anchors and deletion boundaries only from records the verifier hashed. 294 fixes the test port picker, the Q01 spike address choice and cluster-test settle waits. The `targetSources` label limit is 128 code points in 0.8 and 64 from 0.9 (OD-200-4).
**Cost:** 228 was the expensive one: more than forty contract revisions to reach 2.45, thirteen external review rounds on PR #197 (findings 197-1 to 197-110), three on PR #199 and a final review on #191, and every round found another way the card-write protocol or the freshness gate could be fooled. Do not retry sequence-based freshness (version 1) or a restriction to one live wrapper per instance: the restriction was chosen, then reversed on 2026-11-03 because many existing tests keep two keyed wrappers live. The last round made the resume and endScope serving check read the instance verdict, so a closed wrapper refuses whatever its siblings say. A cold member can refuse for about one tick interval after a peer's write; warm members stay covered. There is no tombstone GC, so the document grows to 8,176 non-`all` elements, after which non-`all` pauses are refused; `pause all` is accepted up to the 65,536 format bound (295, deferred, must be reissued against F1 to F5). 247's PR said `McpHttpEndToEndTest` "fails by design" until 254; the merged test was instead rewritten to assert aliases, and 254 must restore the real-name assertion. 247 first shipped a 64-unit `targetSources` cap that blocked valid legacy names (fixed in #195). 292's first draft carried a `keptFrom` exception that let an old test keep its expectation; review proved it unsound, it was removed, and `AuditRetentionBreakParityTest` and `AuditRetentionSizeCapTest` changed expectations with the owner's approval. The `ApprovalRaceTest` flake (#187) and the card-write timeout (#186) were the same cause family as the 294 flakes: a write racing a join-time partition migration waits for Hazelcast's own 5 s backup timeout; a retry does not help, only a longer start-up bound does. Review process: the owner set the stopping rule on 2026-11-04 that code stops once a review finds nothing at Medium or above, document and brief Mediums never block a merge or start a round, and Lows and Nits are follow-ups. The 2 s lock wait stays.

## 2026-10-29 — 208, 227, 246, 262, 284, 289 and 290: free-text recognisers, member cards and the sentinel, the per-source fan-out, the quickstart re-identification, trusted-network guardrails, declared-type description, Jackson annotations refused
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. Wave 6 was branched from and merged into `wave/0.8-wave4`, not `main` (OD-W5-1 (a)), as PRs #178, #179, #180, #181, #182, #183 and #184; no task now holds PR #163. 208 adds `FREE_TEXT` and a recogniser hook that can only add refusals. 227 makes each member publish a sealed card, check a sentinel at join and refuse to serve while an unverified member is past its grace; stores reach the cluster through the gated `PrivacyCluster.servingInstance()`. 246 rewrites the fan-out: the per-source timeout runs from the call's own start, an overall `request-timeout` bounds the request, reads are reserved once per callable source, a selection over `max-sources` is refused, and a stuck half-open breaker trial can be handed back. 262 takes the quickstart through re-identification with four-eyes on and an issuer that mints operator tokens. 284 refuses a joining member that is not declared and bound to a trusted network. 289 describes source models by the walker's rules, and 290 refuses Jackson annotations on source models at startup except five deserialisation-only ones.
**Cost:** 246 was the expensive one: an external round of 21 findings and two more rounds found one late-result race after another, and every fix needed a hook to hold the waiter and the call at an exact point. Settle reservations in a `finally`, judge a late result by `finishedAt` rather than when the waiter looked, and decide once whether the adapter is invoked with a per-call gate; each of these was a bug in an earlier shape. The owner's first spec for the busy cap counted every running call, which would have made ordinary concurrent traffic busy; only calls left running after their request returned count (OD-W6-4 (a)). A CI failure was test-only: blocking requests on the common pool starve on a two-core runner (reproduce with `-XX:ActiveProcessorCount=2 -Djdk.virtualThreadScheduler.parallelism=1`); do not run blocking test requests there. 227 took five internal review rounds and an external round. The first design judged the bound interface by the address Hazelcast advertises, which fails open for a real wildcard bind advertising 127.0.0.1; it now reads the open server-socket channels, which depends on Hazelcast 5.7.0 internals. Rewriting `judge` in one round silently dropped the pruning of departed members' state, found only in the next round. Writing the sentinel and card before the second member joins moved partition migration after every join, which broke `ClusterLockTimeoutTest`'s lock-wait measurement in 104 of 104 probes and exposed `PartitionStateVersionMismatchException` being rejected by the serialisation filter on Java 21. Sharing one `MemberCards` between wrappers was considered and rejected for a per-wrapper card over a shared `Declarations` object. 284: the task's environment variable spelling never binds; the right one is `DATAPRISM_HAZELCAST_TRUSTEDNETWORK`. 262: Compose cannot generate secrets, so the keys come from an entrypoint override, and an `investigator`-only token cannot reach `SELF_APPROVAL` (it needs both roles). Its quickstart demo script is already broken on the new stack and is a follow-up. 289 kept OMIT for a declared non-record user type, because the scrub writes it as null or refuses it; the task had said to remove it. Known open from the wave: the multi-member test harness picked ports flakily three times in CI (#169, #171 and #182's Java 21 run) and `Q01InboundAllowlistSpikeTest` is flaky; the owner approved a small task early in wave 7. The owner's round-3 review of PR #172 left three follow-ups for 293's implementation (172-9 to 172-11, in PLAN).

## 2026-10-28 — 207, 210, 225, 271, 285 and 288: size-capped audit segments, explicit security wiring, sealed identity maps, descriptors to the scrubber, unsealed budget reservations, the engine builds the source tree
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. Wave 5 was branched from and merged into `wave/0.8-wave4`, not `main` (OD-W5-1 (a)), as PRs #166 to #171; PR #163 was then held for 289 and 290, which merged in wave 6. 207 caps an audit segment's size with one continuous chain across the indexed segments, and retention can finish a partly deleted day only after its remaining segments verify on their own. 210 replaces the release gate with explicit wiring: three properties and ten refusal codes decide the case authoriser and the client allowlist, and the old `AMBIGUOUS_*` and `NON_SINGLETON_*` codes are gone. 225 stores only dps1 envelopes in the identity cache and the re-identification index. 271 gives the Spring-built scrubber the descriptor map and refuses `MODEL_DESCRIPTOR_RESOLVER_REPLACED` when anything bypasses the one resolver. 285 implements `reserve`, `release` and `scopeReads` on `HazelcastScopeBudget` without sealing. 288 makes the engine build every source tree itself, so a name-swapping `@JsonProperty` or serializer on a source record can no longer put a raw value under another name.
**Cost:** 285's primary path, one entry processor updating the subject counter and the scope total, is impossible because keys are HMAC names with no shared partition key; it took a scope lock, a subject lock and two cap-enforcing processors, then a marker-built total after external review found a stale-snapshot total. Do not retry the single-processor design. 288 followed twelve review rounds on the Jackson-verification design in task 270, which was abandoned for the walker; 11 of 13 repros failed on the base. The brief's "Deleted" and "Depth" lines were wrong (the inspecting reader must keep its guards for `refuseIfReadByGetters`, and each `Optional` unwrap counts a level) and are corrected only in the Outcome. 207's external review found two real P2s that internal review missed: file names formatted with the default locale, and a partial-day finish inferred from unverified sequence numbers. The review also found that retention anchors are built from unhashed lines, a gap since v0.4.0 that 207 did not cause; it became tasks 292 and 293, and the disclosure is a 0.8.0 CHANGELOG entry only (OD-207-4 (c)). 285's residual across scope-id reuse is accepted until stored generations exist (OD-285-1 (a)), and nothing may wire `forget` or `endScope` into production before that. The multi-member test harness picked ports flakily on two runs ("no free loopback ports after 3 attempts"); both passed on rerun and the picker is a PLAN follow-up. Process: the wave-5 record had to merge `origin/main` into the record branch first, because `wave/0.8-wave4` lacked main's later plan PRs, including the files for 271, 285 and 288; a record cut from the wave branch alone would have conflicted on PLAN.md and could not retire those files.

## 2026-10-23 — 203, 206, 223, 241, 248 and 269: case authorisation, keyed audit chain, keyed cluster names, key resolver SPI, field-protection description, settled link limiter
Briefs and Outcomes: `docs/plan/tasks/retired/` for each task. 203 adds the `CaseAuthorizer` SPI and `ClientAllowlist` with the refusal codes `CASE_NOT_AUTHORISED`, `CASE_AUTHORISATION_UNAVAILABLE` and `CLIENT_NOT_ALLOWED`. 206 adds an opt-in HMAC-SHA256 keyed audit chain (`--hmac-key-file`, `--allow-unkeyed-writers`) and retention never deletes a keyed segment without its key. 223 keys every Hazelcast map key and lock name and bounds every write (`git grep '\.lock('` finds nothing in main). 241 adds the KeyResolver SPI, registry, invoker and 14 metrics. 248 adds `ScrubbingEngine.describe` and the field-protection description. 269 settles the link attempt limiter's contract (`LinkAttemptGate`, `AttemptSubject`, a rewritten in-memory limiter).
**Cost:** 203's `SecurityWiring` now takes deployer `CaseAuthorizer` and `ClientAllowlist` beans, falls back with a WARN and refuses a bypass, but 210 is still the gate, so 0.8.0 must not ship without it. 223 changed an owner decision: OD-215-8 now says a keyless solo member draws random cluster and name keys once per `HazelcastInstance` (reused on re-wrap, never shared or persisted), where task 222 had built it with no keys; `PrivacyCluster.close()` now stops only an instance it started. SealedWrites processors are single-key, and the backup must not re-seal (the Computing-backup mutant is the test of that). 248 describes only what the scrubber writes as a plain bean, so recursive paths are omitted, and it found a scrubber-side leak routed to 270 (advisory GHSA-f94h-6mxv-c957, draft). 241 found the `SourceFanOut` starvation (task 272); resolver calls got a bounded daemon pool so a hung resolver cannot take unbounded threads. 269's PIT run left one equivalent survivor (`if (removed[0])` in `appendMarker`), and the Hazelcast exemption from the limiter architecture rule was narrowed to `lockState` and `recordFailure`, never `LinkCodec.open`. 269's first tester run was invalid because the coordinator started it while the implementer was still building, and was repeated.
One external review round on PR #163 added fixes: `LEGACY_OVERSIGHT_STATE` and a shared `deleteAll` deadline (223), deployer-supplied authorizer and allowlist beans in `SecurityWiring` (203), no "needs a keyed MAC" sentence on keyed runs (206), null keys kept as INVALID_OUTPUT (241), and an exact STRICT assertion in 248. Its Lows and Nits are in PLAN.md's wave-4 follow-ups. A second round made `deleteAll` carry on after a refusal and added the bypass refusal; a third made `endScope` sweep every map before throwing, made the bypass guard compare live instances, saturated the resolver wait and added `ValueTokenSource.available()`. Third-round Lows and Nits are in PLAN.md.
A second external review round added more fixes: `CASE_AUTHORIZER_BYPASSED` and `CLIENT_ALLOWLIST_BYPASSED` refusals plus a WARN on the unrestricted fallback (203), a `deleteAll` that continues after a refusal and an oversight-map scan for raw NUL keys (223), and a deadline-bounded wait with count-only `toString` (241). Dropped finding: rollback by id can erase counts, which brief 269 accepts. Fourth and fifth review rounds (2026-10-24) added further fixes: `forgetScope` and `HazelcastScopeBudget.forget` carry on past per-key failures (223), proxy unwrapping in the bypass guard, a `PRIVACY_CRITICAL` guard bean and `UnrestrictedFallbackRemovedTest` (203), a self-calls-only Hazelcast exemption (269) and a per-describe `available()` check (248). A sixth round (2026-10-24, ids 163-1 to 163-19) bounded the cluster lock releases under the deadline and mapped instance-not-active refusals in every sweep, with a `Predicates.like` prefix scan (223), replaced the release gate with `TokenTrustedFallbackRemovedTest` (203), withdrew the Hazelcast self-call exemption for limiters holding a limiter-typed field (269), made `ValueTokenSource.available()` default to false (248), and fixed unkeyed-writer and checkpoint reporting (206). Two follow-ups from it, and 163-15, are in PLAN.md. A seventh round (2026-10-24, ids 163-1 to 163-12) moved the 0.8.0 release gate from a test to a runtime refusal in `SecurityWiring` because the image-publish workflow builds with `-DskipTests` (203), made `forgetScope` rethrow refusals and report unreadable entries (223), detected checkpoint mismatches per key (206), warned once per source class when `available()` throws (248) and removed the Hazelcast self-call exemption entirely (269; 264 must re-introduce a method-level allow-list). A release-profile Javadoc failure (a broken `{@link}` in `LinkAttemptGate`, fixed in 213617ec) was missed by every local verify and caught only by CI, which runs the `-Prelease` Javadoc step. An eighth round (2026-10-26, ids 163-1 to 163-14; 163-6 was already fixed at PLAN.md:156 before the round, per the reviewer's correction) read the release-gate version from a filtered build-time resource and ran the gate for any `ScopeResolver` (203), labelled a checkpoint mismatch only on its reported break (206), threw the mapped refusal on cluster faults in `lockOrSkip`, `leavePending` and `releaseClaim` (223), bounded the deadline-clamp test (241) and made warn-once an `AtomicBoolean` (248). Cost of the eighth round: a build where Maven did not filter the resource refuses without a `CaseAuthorizer` bean. A ninth round (2026-10-26) made a post-commit pending-slot cleanup failure of any kind, including `SplitBrainProtectionException`, never fail a committed decision (223) and made the bypass guard identity-check the deployer's `CaseAuthorizer` and `ClientAllowlist` beans so a resolver or service built with them starts in any version (203). Process: the round-9 security implementer pushed straight to `wave/0.8-wave4`; it was a fast-forward and harmless, but it skipped the combine step. A tenth round made `BypassCheck` check bean cardinality first: more than one `CaseAuthorizer` or `ClientAllowlist` refuses with `AMBIGUOUS_CASE_AUTHORIZER` or `AMBIGUOUS_CLIENT_ALLOWLIST`, and the default factories use `getIfUnique` so the auto-configured path refuses with the same codes rather than Spring's `NoUniqueBeanDefinitionException` (203). An eleventh round (2026-10-26) put `@Lazy(false)` on the `BypassCheck` guard and on the startup-refusal beans (`PropertiesValidation`, `ClusterBackedState`'s gauge, `McpTransportWiring`, `ServerIntegrationsConfiguration`), so `spring.main.lazy-initialization=true` can no longer skip a refusal; a coordinator scope amendment of 2026-10-26 (203). Boot 4.1.1 already exempts `SmartInitializingSingleton` beans, so for `BypassCheck` the annotation is defence in depth. `LazyInitialisationRefusalTest` uses Boot's real `LazyInitializationBeanFactoryPostProcessor`, and each test fails without its annotation. A twelfth round (2026-10-27) made `BypassCheck` judge outcomes: candidates are the autowire and default candidates including ancestors, a single genuine scoped target is accepted, a non-singleton refuses with the new `NON_SINGLETON_CASE_AUTHORIZER` or `NON_SINGLETON_CLIENT_ALLOWLIST`, and every `ScopeResolver` and `AuthorizationService`, ours included, must use the single deployer bean or refuse with `CASE_AUTHORIZER_BYPASSED` or `CLIENT_ALLOWLIST_BYPASSED`; `embeddedVersion` needs exactly one version resource and `unwrap` is gone (203). It also made `HazelcastApprovalStore.forgetOne` release on any `RuntimeException` (223), made `SourceTree.readsAsPlainScalar` an allowlist of Jackson scalar serializers checked by code source, with Owns of 248 extended to `SourceTree.java` (248), gave no key label in `AuditChainVerifier` when `most == 0` (206) and made `KeyResolverArchitectureTest` walk enclosing classes (241). Cost of the twelfth round: the bypass guard is stricter than `getIfUnique` (two candidates refuse even when one is `@Primary`, to be revisited in 210), and a deployer bean that is itself `tokenTrusted()` is accepted until 210 makes the choice explicit. The contract register had no rows for the two `*_BYPASSED` codes since round 2; they were added with the round-12 rows.
Process: `wt-new.sh` cannot base a worktree on a given commit. An implementer ran a machine-wide `pkill`, which killed other agents' builds; briefs now forbid pattern kills. A reviewer ran `mvn install`, which overwrote the local 0.7.0 cache; the owner cleared it and briefs now forbid it.

## 2026-10-22 — 222 and 242: cluster keys configured and required; sealed-link codec and attempt limiter
Briefs and Outcomes: `docs/plan/tasks/retired/222-configure-and-require-cluster-keys.md` and `docs/plan/tasks/retired/242-sealed-link-codec-and-attempt-limiter.md`. Task 222: a cluster key (with optional `next` and `previous`) and a name key are configured by reference under `dataprism.hazelcast.security.*`, and `tcp-ip` and `kubernetes` refuse to start without them (`MISSING_CLUSTER_KEY`, with the unresolved, weak, shared and duplicate-id codes); `member.interface` is required and bounded; `single-node` and a supplied cluster refuse every `security.*` key; `CLUSTER_LEGACY_ENTRIES` is now a gauge; compose and Kubernetes manifests configure both keys by reference. Task 242: `core.link` gains the sealed-link codec (`LinkCodec`, `LinkKeys`, `LinkOpenResult`), an in-memory failed-attempt limiter, and known-answer vectors; `open` refuses expired scopes and tokens, verifies only held key ids and takes the same work on every refusal path.
**Cost:** 222's shared-key check covers only the privacy HMAC key, since no audit key or link key exists on `main` (this exposed the 203 and 206 to 211 planning gap). Validation is split: property-only checks in `DataPrismPropertiesValidator`, key checks in `ClusterKeyResolution`, and `member.interface` checks in a separate `MemberInterfaceCheck` so the validator loads without Hazelcast (do not fold them back). The `next.value` and `previous.value` literals had to be bound just to be refused by name. 242 found and fixed five defects in its own bug hunt (an unauthenticated expiry that threw, a constructor that zeroed the provider's key array, `Instant.plus` overflow, an unlisted key id that could verify, and sealing past scope end); `fingerprint` and `catalogTag` live on `LinkKeys.forScope`, not on `LinkKeys`, because they are per-scope. Both went through two review rounds. `docs-site` check hooks need PyYAML, which `requirements.txt` lacks.

An external review of PR #154 then led to a third round in the same PR (4 Medium, 19 Low and 4 Nit findings, merged as `83842a1e` for 222 and `664dee52` for 242; details in the two Outcomes). Among the changes: a keyless member is always isolated, a keyless `using()` refuses on any multi-member or join-enabled cluster, resolvers' arrays are no longer cleared, `heldKeyIds()` lists only ids that resolve now, the pseudonymisation key is required and compared on every resolution, and a provider outage at open time is the uncounted `KEY_UNAVAILABLE`. A third review round (round 3) added keyless isolation by every listening route, a refusing resolver default and the migration page. Round 4 found only Lows, and `publicAddress`, the MAC purpose labels and the coded link exception were fixed; the owner then set the stopping rule (2026-10-23) that a round with nothing Medium or worse ends the review and the Lows become follow-ups, so the PR merges on that basis (follow-ups in `PLAN.md`).
A second external review round on the same PR (4 Medium, 13 Low and 4 Nit findings) was answered on the two branches. The real gaps were a keyless `PrivacyCluster.using()` reachable over the LAN, now refused unless the listening configuration is loopback-only and watched by an `InitialMembershipListener` (detection only), and the privacy HMAC key not being routed through `resolveProviderReference` like the cluster keys. Three of the Mediums were tests that could not fail (the base64 canonical-encoding test, the refusal-order row, the legacy-entries gauge); each now fails when its mutant is applied. New `OmitReason`s `BINDING_TOO_LONG` and `TARGET_TOO_LONG`, binding bounds, and `INVALID_LINK_LIMIT` for a key id mismatch. The owner decided OD-269 (a, a, a), which creates task 269 (it replaces `attemptCounterKey`; the limiter's counter key, check-then-record and map bound were left unchanged by instruction).
**Cost (round 2):** A real late join cannot be produced in a test, because Hazelcast's joiner-type check turns away any member that is not itself joinerless; the tests announce the join to the wrapper's captured listeners instead. Checking the advertised address was not enough: the reviewer's probe, a real instance with `bind.any` at its default, passed it, so the check reads the socket configuration. Held-id lookups cost a provider fetch per forged token, and the shared-material check covers only the current pseudonymisation key (both recorded for 255).
**Cost (review round):** `container-smoke` failed on the first CI run because the smoke script supplied no cluster keys, now required; fixed in `3528ade2`, with `openssl` now a stated requirement of the script. Process faults to avoid: the coordinator started 242's tester while its implementer was still building in the same worktree, which contaminated one test run, and a debugging agent checked out its own branch in the coordinator's worktree. One agent per worktree, and no checkouts in a worktree another agent uses. Not retried: clearing the resolver's array (a caching resolver loses its live key); only the code's own copy is cleared.

## 2026-10-22 — 266: 0.7.1 released
Brief and Outcome: `docs/plan/tasks/retired/266-cut-0-7-1.md`. 0.7.1 is tagged (`v0.7.1` at `256d5e16` on `release/0.7.1`, release PR #152) and published to Maven Central, the ghcr image and the MCP registry. It carries the 265, 267, 244, 245, 257 and 268 fixes; `forward/0.7.1` forwards the `[0.7.1]` changelog, a faq sentence and the corrected README `requireMavenVersion` citation to `main`. Runs on 2026-10-22: `release.yml` 39745108844, supply-chain 39754209556 (green), `publish-central` 39754799007, `publish-image` 39767360447, `publish-mcp` 39768730292.
**Cost:** `autoPublish=false`, so the owner pressed Publish in the Central Portal after the staged deployment was checked. Central then warned that the organisation hit its monthly File Count limit (grace period to 2026-11-08), which is open in PLAN.md. The release-profile verify and a local Docker build were not run at the cut (auto mode denied the first, no daemon for the second); the tag-push `stage` job and the `publish-image` log covered them. `release/0.7.1` is never merged into `main`; only `forward/0.7.1` is.

## 2026-10-21 — 245 and 268: operator and re-identification denials answer AUDIT_UNAVAILABLE; embedded Tomcat managed at 11.0.27
Brief and Outcome: `docs/plan/tasks/retired/245-operator-denial-audit-and-resume-ordering.md` and `docs/plan/tasks/retired/268-override-tomcat-to-11-0-27.md`. Task 245: a re-identification refusal or operator denial whose DENY audit write fails now answers `AUDIT_UNAVAILABLE` (503 on the operator API) and counts the 244 metric, where before it returned its own code with nothing recorded; a `resume` that fails after its `ALLOW:RESUMED` now leaves a linked `DENY:<code>` under the same correlation id. Task 268: the root pom manages `tomcat-embed-core`, `-el` and `-websocket` at 11.0.27 ahead of the Spring Boot BOM, replacing the 11.0.24 that Boot 4.1.1 manages and that three CRITICAL advisories affect, and `docs/extending.md` tells consumers of the starter to do the same. Both go to 0.7.1 (245: `168ca025`, `f0cfdb10`, `811a73eb`, `5fd20ef7`, `212fceb5`, `c81fa46f`, `846d9b2f`; 268: `b12f0966`, `7175ed4e`).
**Cost:** A `tomcat.version` property alone does nothing, because Boot interpolates it inside the imported BOM; the explicit entries ahead of the import are what work, so do not retry the property. 245 had to change one existing test that pinned the swallowed-audit answer. The first verify of 245 hung at surefire teardown after the tests passed and only a re-run was clean; the cause is not found. Review left four 245 follow-ups open (read endpoints audit `ALLOW` before the read, a pause/resume race, `collect` consuming before it reports `AUDIT_UNAVAILABLE`, the teardown hang). 268's Outcome does not carry the tester's scan and tree output, so 266 re-checks the image and the supply-chain scan itself.

## 2026-10-21 — 265 and 267: type arguments followed only for JDK collections; records inside nested containers refused
Brief and Outcome: `docs/plan/tasks/retired/265-follow-only-collection-type-arguments.md` and `docs/plan/tasks/retired/267-refuse-records-inside-nested-containers.md`. Task 265: a field whose declared type is a user generic (for example `Envelope<Leaf>`) is no longer scrubbed with its type argument's rules; the type argument is followed only for JDK collections, `Optional` and maps, a generic record or parameterized user type is refused at startup as `SOURCE_MODEL_GENERIC`, and a JDK map whose value contains a record as `SOURCE_MODEL_MAP_OF_RECORD`. Task 267: a record inside a collection or array inside another collection or array is refused at startup as `SOURCE_MODEL_NESTED_COLLECTION_OF_RECORD` (and as `UNCLASSIFIED_STRUCTURE` at request time), and a field's own policy is never applied to an inner array whole, so a `@NonSensitive` field no longer releases the records inside nested arrays. Both are fail-open fixes that go to 0.7.1 (core-fix commits `484cf7c7`, `7c23172a`, `d4469c7e`, then `82329385`, `34a6a0e3`, `f2090cae`, `096a823e`; main-only `5445c0b8` and `2d5e5c30` stay on `main`).
**Cost:** The failing-first depth inputs for 267 were off by one and were corrected with the fix in `34a6a0e3`. 265's `ChainableFieldsTest` asserts `INVALID_CHAINABLE_FIELD` rather than the new code because 240's route rule refuses user generics first. Neither validator catches the nested-record leak on its own: `thePatternValidatorCatchesTheEmailButNotTheName` shows the raw-value validator is what closes the gap, so do not rely on the pattern validator alone. Not done and not to retry in a patch: walking `Map<String, Record>` entries, and descending into records inside nested containers, which needs `FieldMetadata` widened (both 0.9); wildcard lower bounds in `recordBeyondFirstArray` fail closed until then.

## 2026-10-21 — 244 and 257: tool denials answer AUDIT_UNAVAILABLE; CI and release supply chain
Brief and Outcome: `docs/plan/tasks/retired/244-tool-denial-audit-unavailable.md` and `docs/plan/tasks/retired/257-ci-and-release-supply-chain.md`. Task 244: a denial whose audit write fails now answers the error result `refused: AUDIT_UNAVAILABLE` on every tool path, counts `dataprism.audit.denial_unavailable` once, and carries no data, sentinel or correlation id. Before, the tools' own denial paths threw `AuditUnavailableException` (an MCP protocol error) and a failed DENY write in the orchestrator escaped as the sink's exception ("the request could not be completed"). An ALLOW whose audit write fails is unchanged and still fails closed. Task 257: every action reference is pinned and checked to resolve, a weekly osv-scanner scan covers the resolved Maven trees, Dependabot covers pip and `load-test`, the release attaches the same SBOM files as the Central bundle, and each per-architecture image digest is signed and attested. Both are cherry-pickable onto `v0.7.0` for 0.7.1 (266).
**Cost:** 244 rewrote six existing tests outside its Owns list because they pinned the abort behaviour it replaces, and kept `AuditUnavailableException` as `@Deprecated(since = "0.7.1", forRemoval = true)` because deleting a public class in a patch release breaks API; history was rewritten so every commit compiles alone. 257's review found eight defects before it merged (attestation-manifest entries breaking the unsigned-digest check, empty SBOMs exiting 128, label-only HIGH advisories passing, `skipNotDeployed` hiding `data-prism-server` from the scan, no guard on Central deploy, and others); unrated advisories fail the scan by coordinator decision. Spring Boot 4.1.1 still manages Jackson 3.1.5, so the 3.1.8 override stays. The real `publish-image`, `attach-sboms`, cosign identity and docker osv-scanner image could not be run before merge; their first run is the 0.7.1 release, and `--sbom=` is the only osv-scanner form tested.

## 2026-10-21 — 259: quiet-host 0.7 baseline and the 0.7.1 plan
Brief and Outcome: `docs/plan/tasks/retired/259-quiet-host-0-7-baseline-rerun.md`.
Task 259 re-ran the four 0.7 load scenarios (8, 32, 100, 300 sources, three runs each) with the `v0.7.0` harness on the owner's laptop, an Apple M1 with 16 GiB, with the owner's approval and other agents stopped. Every result JSON is committed under `load-test/baselines/0.7-quiet/`, and `docs/plan/perf/baseline-0.7-quiet.md` records the machine, loads, medians and ranges; 0.8 compares against it. Medians and throughput agree with the contended baseline within about 3 percent; the 300-source tail is 5 percent lower. The same wave of planning added the 0.7.1 patch: task 265 (the 0.7.0 user-generic element-type fail-open), the 0.7.1 backport notes for 244, 245, 257 and 265, and release brief 266. The owner decided on 2026-10-21 that 0.7.1 ships from `v0.7.0` with those four tasks and that everything else stays 0.8.0; whether to publish a GitHub security advisory for 0.7.0 remains open.
**Cost:** The laptop was never quiet: the desktop alone held the one-minute load at 2 to 4 on 8 cores. The coordinator's rule (repeat a run if the after-load exceeds 4) could not be met by the larger scenarios: all four 300-source runs and two 100-source runs ended above 4 although every before-load was 3.44 or lower, so each was repeated once and then flagged in the file rather than repeated indefinitely. The cause is not established; the run's own load is one candidate. A first pass without gaps between runs gave before and after loads up to 8, so its six runs were discarded and committed under `discarded/`. The 32-source p95 and p99 are higher than in the original baseline (ranges do not overlap) and this is unexplained, so use the new file for those. Do not call this a dedicated host. The review found the first draft's workplace detail and unrecorded discarded runs; both are fixed. 245's edges to 210 and 223 were replaced by narrowed test files so it can be cherry-picked to a branch cut from `v0.7.0`; 248 now depends on 265 and 261 on 266.

## 2026-10-21 — 0.8 wave 2: sealing primitives, hardened cluster configuration, chainable fields
Tasks 220, 221 and 240 landed on `record/0.8-wave2`. Task 220 added the labelled HKDF, the `dps1` AES-GCM `Sealer` with a per-sealer salt and a shared 8-byte counter, `KeyedNames`, `ClusterKeys`, the key check value, the 14 cluster `Metric` constants and two architecture rules. Task 221 hardened both embedded Hazelcast paths (Jet, user code, phone-home, REST and memcache off; a pinned serialization allowlist; Management Center locked to an unroutable `trustedInterfaces`), made `PrivacyCluster.using()` refuse unsafe instances, and added the `.s1` map constants and the `UNSEALED_CLUSTER_STATE` check with a membership watch. Task 240 added `@Chainable`, the descriptor keys `chainable` and `keyNamespace`, and `ChainableFields`, which consumes or refuses every declaration in a model's data graph.
**Cost:** The salt cache originally admitted peer salts before authentication; it now admits a salt only after GCM succeeds, with a separate limiter (default 256 per minute) on derivations for unknown salts, so a forged-salt spray costs availability for new members, not cache growth, and T16's 10,000-salt test was replaced. 221's first allowlist was too narrow: a rejected exception class loses the error reply and the caller hangs until the operation timeout, so the list now includes Hazelcast plumbing and processor exceptions and `FilterRejectionGuard` fails any test that logs a rejection. `using()` is a breaking change, and a join to a cluster of two or more holding a non-fence old entry is refused until 227 adds verified members. 240's `ChainableField` was first in `core.model` and caused a model-to-spi package cycle that the architecture test caught; it lives in `core.engine`. Hazelcast stays at 5.7.0 (no later 5.7.x on Central). The combined build of core, hazelcast and architecture passed after merging, since 220 and 221 both touch the hazelcast module.

## 2026-10-21 — 0.8 wave 1b: cluster design aligned, Hazelcast capability spike
Tasks 218 and 219 landed on `record/0.8-wave1a`. Task 218 brought `cluster-security.md` and the contract register into line with OD-215-1 to OD-215-10 (185 register rows, 266 names), with a set of coordinator decisions and one owner decision: every serving 0.8 member fences 0.7 members by keeping `all` = TRUE in `dataprism.oversight`. Task 219 added a spike test package in `data-prism-hazelcast` whose `package-info.java` answers the capability questions (Q1 to Q13, except Q12) that tasks 221 to 228 depend on; the findings are copied into those briefs as dated Context bullets.
**Cost:** The spike found that a keyless client can freeze or shut down a cluster through Management Center messages, that `network/interfaces` is not an inbound filter, and that `replace(k,old,new)` and `remove(k,v)` wait without bound on a locked key, so 218 now requires a bounded `tryLock` around every compare-and-set. The fence has residuals: it can be deleted by anyone on the network until re-asserted, and `ToolAdmission.none()` embedders are not fenced. Incident: in review round 1 a spike test started a member with phone-home on, so builds of that commit posted Hazelcast's anonymous usage ping to `phonehome.hazelcast.com`; round 2 added a guard on every member-creation path, with a guard test. Q12 was not run because Central has no second 5.7.x patch.

## 2026-10-21 — 0.8 wave 1a: design documents, source catalog, read reservations, soak harness
Four wave-1 tasks landed on `record/0.8-wave1a`. Task 238 corrected the four core design documents (OD-200 renames and caps, shape C closing tables, the `FOLLOW` capability, the relation-byte table, 11 link reasons). Task 239 added the adapter description SPI and an immutable `SourceCatalog` with rules 1 to 6. Task 243 added `reserve`, `release` and `scopeReads` to `ScopeBudget` with fail-closed defaults and a per-scope lock in `InMemoryScopeBudget`. Task 258 gave the load harness three failure scenarios, a closed `FailureCause` set, and a 24 h soak mode with credential rotation and a server watch.
**Cost:** 238 took four review rounds; source-label schemas carry `maxLength` 128 in 0.8 and 64 from 0.9 because the register's OD-200-4 (a) says 64 while real names are not yet in effect. 239's rule 3 is deliberately broad and refuses "e.g." and "i.e."; its first round had no red run, and five tests failed before the round-1 fixes (IP literals, host shapes, NFKC, proxy names). 243 deliberately does not cap `tryRead` by the scope total until 246 moves fan-out to `reserve`; a per-subject lock instead of a per-scope lock was shown to fail `multiSubjectProperty` and `forgetRacingReserve`, and `forgetRacingReserve` still does not prove the dead re-check. 258 found that an empty console pattern produces a Logback error (use `--logging.threshold.console=OFF`) and that SDK 2.0.1 reports no status for 5xx. The follow-ups are in PLAN.md.

## 2026-10-20 — 0.8 planning recorded: 42 briefs and 34 decisions

The 0.8 plan is one graph: 213, sealed-cluster briefs 218 to 231 and 264, and core briefs 238 to 263, in 14 waves with 213 last. The owner decided five questions himself (non-rolling cutover with `UNSEALED_CLUSTER_STATE`; tamper as metric and rate-bounded WARN log with the attestation kept; the shared Hazelcast link limiter as brief 264; the new limit names and defaults; removal of `SKIPPED_OVER_LIMIT`) resolved OD-215-14 through the second, and delegated the other 28 to the recommended options. No decision remains open for 0.8, and the briefs' former **Blocked on** lines became **Decisions** lines.
**Cost:** The core and sealed-cluster plans were written on separate branches and each needed an artefact from the other (OD-08-1 needs 226, OD-08-2 needs a new brief), which is why 264 was added after 218 to 231 had used the id range and why 213 gained a dependency on it. Per-instance limiting on a cluster was considered and excluded outright, since a forger would get the limit once per member; do not reintroduce it as a fallback. If 264 slips to 0.9.0 the agreed fallback refuses links on joining members instead.

## 2026-10-20 — 0.7.0 released
0.7.0 is live: Maven Central (`data-prism-core` 0.7.0 on repo1 at 18:45 UTC, 14 bundles, deployment a2f4d4d1-78f2-42e1-b68f-09a1770bc1ca, attestation of 53 subjects, Rekor logIndex 3341669986), the GitHub Release v0.7.0 with 14 SBOM assets, five multi-arch images on GHCR, and the MCP registry entry. Task 188's five-step verification ran end to end for the first time: cosign v3.1.3 verified 15 of 15 signed objects (the manifest list plus the amd64 and arm64 signed indexes for all five images, identity `publish-image.yml@refs/tags/v0.7.0`) and steps 2 to 5 passed.
**Cost:** The first tag push (PR #138, 7c1058ca) failed `publish-image` at job setup because task 188's workflow used `sigstore/cosign-installer@v4`, which is not a floating tag. Only a real tag push could catch it, which shows why a release was needed to prove the pipeline: 188's checklist had been marked CI-only and unexercised. The cancelled `release` and `publish-central` runs had published nothing. PR #139 (merge 64752993) pinned `@v4.1.2`, and the owner moved the v0.7.0 tag to it with a force-push the agent's permissions blocked, as for 0.2.0 and 0.6.0. Verification also showed that `imagetools create` flattens the signed per-arch indexes, so the per-arch digests visible from the tag carry no signature or attestation; only the manifest list does. `docs/verifying-releases.md` said otherwise and the GPG keyserver command in it returned 404, both corrected afterwards. Do not tell users to verify a per-arch digest found from the tag. Runs: publish-central 39469655665, publish-image 39474897377, publish-mcp 39476042136.

## 2026-10-20 — 236: operator approval view carries status
The operator `ApprovalView` now carries an effective `status` (PENDING, APPROVED, REJECTED, CONSUMED, EXPIRED). A stored PENDING at or past its expiry is shown as EXPIRED, so the retry check documented in `docs/multiple-instances.md` can actually be performed from `GET /operator/approvals`. This is owner decision D-0.7-OPS-1.
**Cost:** Found by a PR #137 review of the retry guidance, which pointed at a field the view did not have. The status is computed at read time and the stored value is not changed, so do not expect EXPIRED to appear in the store or the cluster map. Verified on the merge: 2061 surefire and 17 failsafe tests, 0 failures; release package, load-test verify, strict docs build and the six docs hooks pass. The contract-register `ApprovalRequest.Kind` row now cites OversightOperatorController.java:81 and HazelcastApprovalStore.java:726.

## 2026-10-20 — 235: approval decisions are audit-first
Approval decisions now follow D-0.7-AUD-1, design (a). `ALLOW:APPROVED` is written before the commit, and when the decision does not apply a `DENY` is written and linked to it by correlation id and approval id. The swallowed undo is removed, an unknown outcome is re-read with `find` before auditing, and there are two new metrics and an `ArchitectureTest` rule that enforces the order.
**Cost:** Found while reviewing PR #137's docs. On the old code, an audit outage plus a failed undo let `collect` resolve the identity with no audit record of the approval. The bug hunt was clean, and two guard tests were added for the `applied()` filters and the cluster-refusal link. Three deviations were accepted (the `denialAuditDown` test flag, the `denied`/`refusalOf` split, a second `ReidentificationService` constructor), as was widening the approve row in `docs/multiple-instances.md`. Verified on the merge: 2001 surefire and 17 failsafe tests, 0 failures. Open follow-ups are listed in PLAN.md.

## 2026-10-20 — Cluster-refusal retry guidance corrected
`docs/multiple-instances.md` has a new "What a cluster refusal leaves behind" subsection and per-path retry guidance, and the CHANGELOG, migration page, `tools.md`, `reidentification.md` and the Javadoc of `ClusterLockTimeoutException`, `ClusterOperationRefusedException` and `ClusterLocks` no longer promise that `CLUSTER_LOCK_TIMEOUT` and `CLUSTER_OPERATION_REFUSED` leave "nothing counted or changed". Admission can consume an approval before the read budget lock fails, so the guarantee now covers only the failed step. The contract register no longer lists `findPending` among the lock-taking calls (it takes no lock).
**Cost:** A PR #137 review found the overstatement after our own review passed it; the first fix round still left three P3 overstatements on undo and scope end, fixed in fc47124c. Do not write "nothing changed" for a cluster refusal without saying which step. Open 0.8 follow-ups: `forgetOne` aborting after other maps are deleted, and `resume` auditing `ALLOW:RESUMED` before applying.

## 2026-10-20 — 234: Jackson 3 managed at 3.1.8
The root `pom.xml` now imports `tools.jackson:jackson-bom` 3.1.8 ahead of the Spring Boot BOM, and `load-test/pom.xml` moves from 3.1.4 to 3.1.8, so every `tools.jackson` artifact in the reactor resolves to 3.1.8 and the shipped jars and images no longer carry the Jackson advisories. The CHANGELOG has a Security line.
**Cost:** Dependabot flagged only `load-test` (pinned 3.1.4, not shipped), while the reactor resolved 3.1.5 through the Boot BOM, which Dependabot does not resolve; the shipped jars and images carried 5 advisories (3 high). Triage found one possibly reachable path, GHSA-wv8q-qhhj-9h54, through the MCP SDK's polymorphic types, and only for an authenticated caller. Do not trust the Dependabot list as the runtime picture; read `dependency:tree`. The 36 Pillow alerts (#1 to #36) are stale: Pillow has been 12.3.0 on `main` since 7406b647, in docs asset scripts that are build-only. Verified on the merge: 2030 surefire and 17 failsafe tests, 0 failures; release package, load-test verify and strict docs build pass.

## 2026-10-20 — 0.7 HTTP examples re-captured
The single-source HTTP example blocks in `docs/agents/remote-http.md` and `docs/protect-your-own-api.md` now show output captured from the real Compose stack and the from-source walkthrough, and the "Not re-captured for 0.7" notes are gone. The real `tools/list` returns two tools, so the "exactly one" prose became "exactly two", and real results carry a `result._meta` correlation id.
**Cost:** The page's other fail-closed blocks (`MISSING`, `UNSUPPORTED_IDENTITY_RESOLVER` and others) were still not re-captured. The captured block names `data-prism-connectors-rest-0.6.0.jar` because the version is not yet bumped, so the bump must update it (see the release gate in PLAN.md).

## 2026-10-20 — 0.7 CHANGELOG, migration page and architecture entries (201)
The `[Unreleased]` section of `CHANGELOG.md` now describes all of 0.7 in one place, with 12 Breaking items. `docs/migration-0.7.md` is new and is written by audience (library users, Spring deployers, cluster operators, verifiers and auditors), and `docs/architecture.md` "Decisions worth knowing" carries the 0.7 decisions. The `configuration.md` limits wording, the `faq.md` pattern-scan behaviour and the `mkdocs.yml` nav and `llmstxt` entries were brought into line, and the `maxResponseSize` Javadoc in `LimitsProperties` now matches `RequestLimits`.
**Cost:** Two review rounds. The first found a Breaking change the task had missed (the 0.6 overload `PrivacyCluster.embedded(ClusterMembership, boolean)` now applies the default approval quorum whether or not approvals are in use) and a wrong claim about the scope of startup refusal: an explicit `approval-minimum-members` below 1, `none` or above the counted members, and `INVALID_LOCK_TIMEOUT`, are unconditional, and only 0.6 approval entries are unreadable. Two Owns widenings were approved by the coordinator afterwards (the Javadoc and the two HTTP example pages). The two converted HTTP example blocks were not re-captured because Docker was not running; this is a release-gate item in `PLAN.md`. Task 188's five-step supply-chain verification has never been run, so the CHANGELOG describes the pipeline as built, not as verified.

## 2026-10-20 — Cluster refusals reach callers and the approval sweep interval is bound (233)
`CLUSTER_OPERATION_REFUSED` and `CLUSTER_LOCK_TIMEOUT` now reach callers as their own codes on the admission, read-budget, re-identification and operator paths, instead of `OVERSIGHT_UNAVAILABLE`, `REIDENTIFICATION_UNAVAILABLE` or `SCOPE_READ_BUDGET`. `ClusterOperationRefusedException` moved to `core.refusal`, carries its cause, and the refusal is logged once at WARN with the code and the cause's class name only. The new Spring key `dataprism.hazelcast.approval-sweep-interval` (a `Duration`, default `PT5M`, `PT1S` to `P1D`) replaces the unreleased sweep-seconds property, is validated at startup and is pinned in the frozen property list.
**Cost:** The brief claimed that with the audit sink down a cluster refusal answers `AUDIT_UNAVAILABLE` and called it existing behaviour; it is not, because `ReidentificationService.refuse` and `refuseApproval` and the operator controller's `recordDenial` swallow a failed denial audit. The owner waived the item and logged a 0.8 follow-up to make it consistent across all paths. Inserting one line into `frozen-property-names.txt` shifted every later `FZ:<line>` reference in the register, which had to be bumped by hand. One new test passes on the base (the audit already covered any `PrivacyRefusedException`); the red test for the Hazelcast budget swallowing the exception is the one that matters. Do not look for a zero-hit `sweep-seconds` grep: decision records name the old key.

## 2026-10-20 — Contract register for 0.7 to 0.9 (200)
`docs/plan/design/contract-register.md` now lists every name a caller, an operator or a verifier can see, shipped or proposed: 2 tools and 4 capabilities, 7 per-source status codes, 214 shipped codes, 17 metrics, 93 pinned configuration keys, 30 enums (27 public) and the names in the five design documents' closing tables (251 names, 170 rows). It records 21 collisions, 13 document disagreements, naming rules and their breaches, a freeze checklist for 0.9.0 and 15 owner decisions, all decided on 2026-10-20 (three explicitly by the owner: unknown status is "not answered", `CLUSTER_OPERATION_REFUSED` is visible to callers, the approval sweep interval becomes a Spring `Duration`). It names six successor tasks (S1 to S6) and every extraction command so the lists can be re-run.
**Cost:** The reviewer needed three rounds. A literal-only code extraction (E1) misses codes written only as the start of a message (`SPECIAL_CATEGORY_EXPOSED` and three audit codes), so E1c must be run too, and codes that are enum constants rather than literals (`UNSAFE_HAZELCAST_DISCOVERY`) need E2. Do not rely on `grep` in agent shells for E11: it is ugrep, drops private enums and returns 28 where the answer is 30; use `/usr/bin/grep`. Six enums were left untraced at first; one (`ApprovalRequest.Status`) is now traced as internal, five remain for S4. The register found that `CLUSTER_OPERATION_REFUSED` was unobservable by any caller and that the sweep property sat outside Spring binding and the frozen list, which is why a new 0.7 task precedes 201.

## 2026-10-20 — First load-test baseline for 0.7 (199)
The first recorded load baseline is in `docs/plan/perf/baseline-0.7.md`, with the twelve raw result files in `load-test/baselines/0.7/`, measured at `55837118` on an Apple M1 (8 cores, 16 GiB), JDK 25.0.4, all components on one host over loopback. Medians of three runs at 8, 32, 100 and 300 sources: p50 30, 51, 103 and 190 ms; throughput 127, 77, 38 and 20 calls per second. Every call answered, with no refusals, timeouts or transport failures; one source read in 90,000 at 300 sources was FAILED. Latency fits a concurrency-capped fan-out, which was not profiled. The host was contended, as the document states.
**Cost:** The host was a developer laptop with sibling agents building (load average 5 to 14), so the numbers are the least trustworthy at 300 sources, where the p50 range was 168 to 208 ms. A first pass of the twelve runs was discarded because sibling builds overlapped its end. Failure paths and the structural limits were not exercised, because the workload is all success. The result file records a FAILED read but not its cause. Do not compare 0.8 against these figures without re-measuring on a quiet host first.

## 2026-10-20 — Sensitive-pattern validator wired into every Spring-built orchestrator (209)
`SensitivePatternValidator` is now the unconditional bean `dataPrismSensitivePatternValidator` in `PrivacyEngineWiring`, classified `PRIVACY_CRITICAL` with `COMPETING_BEAN_REFUSAL`. The starter, the packaged server and the configured-JSON-sources orchestrator now run the shape scan; before this, only `RawValueLeakValidator` was registered and the scan ran only in hand-wired assemblies. A response carrying an email-shaped value in a `@NonSensitive` field is now refused with `VALIDATION_FAILED` / `SENSITIVE_PATTERN`. This is a 0.7 correction and it is Breaking for deployers who relied on the gap. Verified: 1942 surefire and 17 failsafe tests.
**Cost:** The defect had stood since the validator was written, because the Javadoc and `docs/faq.md` both claimed the scan always ran. The mutation proof was needed to show the wiring test fails without the bean. The bean inventory guard needed its expected count moved (55 to 56). No opt-out property was added, on purpose. The two tests do not yet assert that `SENSITIVE_PATTERN` is the first violation. Task 201 carries the Breaking line and migration note.

## 2026-10-20 — Approval creation tokens and bounded cleanup in Hazelcast (232)
Every Hazelcast approval now carries a creation token, held in the entry, the ID claim and the pending slot, and every release, undo, withdraw, takeover, sweep, merge and forget compares it before it acts. So a same-scope recreation can no longer have its slot removed by a stale cleanup of the earlier approval. A decision commits atomically with its TTL, and a retried commit is recognised by decide. Every lock-aware call on an approval path is bounded by the lock timeout, and a release that is skipped is counted in `dataprism.approval.release.skipped`. Old-format claims are swept. Owner decision D-0.7-HZ-2: "Fix all, with creation tokens". Verified on `plan/0.7.0` after the merge: 1,939 surefire and 17 failsafe tests in the root reactor and 52 load-test tests, with no failures, errors or skips; the release-profile package build, the load-test `verify` and `mkdocs build --strict` passed.
**Cost:** An external PR review of #134 found two P2s that our six-round 216 review missed: an ABA on same-scope recreation and an unbounded release wait. A whole-component bug hunt then found seven more, including a fail-open audit (`setTtl` after a committed replace) that had been on `main` since before 0.7. The re-review found a retried-commit fail-open. The lesson, confirmed for the second time: after an external review finds what ours missed, hunt the whole component before fixing.

## 2026-10-20 — Atomic approval creation in Hazelcast (216)
Approval creation is reworked so correctness rests on atomic map operations (D-0.7-HZ-1). An ID-claim map holds claims that are valid exactly while the named approval entry exists, with no clock involved, and a stale claim is taken over by compare-and-set. A pending set per requester has owner-tagged slots and later-expiry-wins on merge, and is updated by entry processors. Pending entries carry no TTL, a periodic sweep bounds retention, and every lock is bounded and derived from the configured timeout. A cluster failure during create is refused with the new code `CLUSTER_OPERATION_REFUSED`. This supersedes the retained-lock commits 34adde0b and 08939a79 from ChatGPT.
**Cost:** Six review rounds. Two of them came from the coordinator's own instruction to put TTLs on the pending entries and the claims, which made the cap under-count: Hazelcast 5.7 copies the merging side's TTL on a heal, and comparing clocks across members fails under skew. Lesson: in a fail-closed component, never derive correctness from clocks or TTLs; use existence and atomic map operations. Do not retry TTL-based pending entries or claims.

## 2026-10-19 — PR #132 review fixes
`SensitiveDataScanner`'s key scan now honours the match cap and the character budget. Before, key scanning bypassed `MAX_MATCHES`, so a map with 1,000 sensitive keys gave 1,000 matches. In the load-test harness, `RunCleanup` now closes any resource tracked after cleanup has started, and `LaunchGuard` makes cleanup wait, bounded at 10 seconds, until an in-flight launch has settled. Paced dispatch now stops at the real clock rather than the scheduled time, so an overloaded paced run no longer runs past its duration; calls scheduled but never made are reported as `calls.notDispatched`. A whole-harness bug hunt found ten further P3 defects, all fixed: an early park wakeup dispatching early; timeouts missing from latency (now only timeouts are recorded, from the scheduled time); a silent 600 s clamp (the maximum is now 6 h, and clamped values are counted); no test of the latency origin; the failure log not uploaded by CI; unbounded git output; health accepted from a foreign process on the port; negative scenario values accepted; an unchecked scenario name used as a path; and `CDPATH` in `run.sh`. Verified on the combined branch at `805118de`: 1,876 surefire and failsafe tests in the root reactor and 52 load-test tests, with no failures, errors or skips; the release-profile package build and the load-test `verify` passed.
**Cost:** Both came from review findings on PR #132. Our first review of 196 rated the `RunCleanup.track` race only a suggestion, and it took four review rounds to get a fix the reviewer approved. Our review of 194 missed the cap bypass entirely; the PR review found it. Lesson: when a scan gains a new input (keys as well as values), check that every stopping condition applies to the new path too. PR review found three harness defects our own reviews missed (the cleanup race, the paced-deadline overrun, and the cap bypass in 194's scan), so after the third the response was a full bug hunt over the whole harness rather than a per-finding fix; it found the ten P3s above. Do not fix harness findings one at a time again: after a second review miss, hunt the whole component.

## 2026-10-19 — Key-shape scan in the leak validators (194)
`SensitiveDataScanner` (so `SensitivePatternValidator`) and `RawValueLeakValidator` now scan property names as well as values. A map keyed by an email address or other identifier is refused even under a Java-built `PASS_THROUGH_UNSAFE` profile, and a flagged name, with everything beneath it, is reported under the path segment `<undeclared>`. A key that matches no known identifier shape still passes. Verified at `e8307a0e`: 1,856 surefire and 17 failsafe tests, zero failures, errors or skips, and the release-profile package build passed.
**Cost:** An existing pin, `UndeclaredNameToolResultScanTest.passThroughPinned`, encoded the behaviour the task removes (an email-shaped key reaching the result), so it failed in the first full run; the coordinator widened `Owns` and moved the pin to a non-sensitive key. Not done, and left as a follow-up: each validator should also redact the keys flagged by the other, which `RefusalPaths.redact` covers today. Non-vacuity was shown by restoring `data-prism-validation/src/main` to `f960f2a9` (2 of 2 integration cases failed).


## 2026-10-19 — Load-test harness (196)
`load-test/` sits outside the root reactor and drives a packaged server with a Java client on the MCP Java SDK and HdrHistogram, against synthetic HTTPS sources, a run-time token issuer and `load-test/run.sh`. Scenarios exist for 8, 32, 100 and 300 sources and all four ran to completion; probes with `maxSources: 4` and `maxRecords: 3` tallied `SKIPPED_OVER_LIMIT` and `TOO_MANY_RECORDS` from the live server. It measures nothing yet as a baseline; task 199 does that.
**Cost:** `RestSource` refuses plaintext, so the harness sources share a throwaway per-run certificate. The `perSourceStatus` keys in the results are the server's per-scope aliases, not the generated source names, which task 199 must account for. Open follow-up: `RunCleanup.track` has a race, so a server launched after the shutdown hook has run is never closed; it should close immediately when cleanup has already run.


## 2026-10-19 — Batch, paging and bulk-follow design (198)
`docs/plan/design/batch-and-bulk-follow.md` specifies the paged `list_sources` for 0.8 first, then the 0.9 batch tool `get_entity_contexts`, collection paging, truncation markers with the hard overall cap, and `follow_bulk`, with audit volume for a 5,000-item investigation. It was approved on the third review round. The owner decided OD-B12 in part (truncation off by default while links are off, never without a `next` link; default link `max-length` raised to 1024, replacing task 191's 768), OD-B18 (a per-source `REFUSED:RESPONSE_TOO_LARGE` replaces task 193's whole-call refusal for a source that cannot be truncated) and OD-B24 (b) (a bulk link to a `REFUSED` target is audited `DENY:<code>`), and delegated every other OD to the recommendation.
**Cost:** The first review returned CHANGES: the draft had quiet product decisions in the text (batch envelope accounting, the link limiter, progress when the first item does not fit), which became OD-B18 to OD-B24, and the collection page link was first sized with zero margin against the 768 default, which the 1024 decision resolves. Cross-task points for task 200 are in PLAN.md.


## 2026-10-19 — Response-size Javadoc follow-ups (217)
In `RequestLimits` the record and byte-limit paragraphs now precede the first `@param` instead of rendering under `@param maxSources`. `ResponseSize.tree` and the task 193 Outcome state the "three times the compact UTF-8 size" bound as holding for well-formed text only; a lone surrogate reserves six bytes but encodes to fewer, and the overcount is safe because it can only refuse a body that would fit. Comments and Markdown only.
**Cost:** The branch was cut from the follow-up planning branch, so merging it brought in the planning commits that added task files 216 and 217 and edits to 200, 201 and 215. The `docs/configuration.md` wording of `max-response-size` stays with task 201.


## 2026-10-19 — Record and response-size limits enforced (193)
`dataprism.limits.max-records` and `max-response-size` are now enforced. Exceeding either refuses the whole call with one correlated `DENY:<code>` audit event; equality is allowed. The size is a conservative bound computed in the orchestrator before the audit event, with no mapper, and a comparison request is measured against both the context and the comparison body. It was implemented outside the plan-and-fanout loop and merged as PR #131, reviewed after merge on 2026-10-19; task 217 addressed the review findings.
**Cost:** The first size bound covered only the context body, and a real-tool regression showed a comparison body (with its added `consistent` boolean and `identity` projection) 115 bytes over a 1,763-byte cap, so both bodies are now measured. A surrogate-heavy text may be refused before its exact encoded size reaches the cap. Task 198's OD-B18 will turn the whole-call refusal into a per-source one for a source that cannot be truncated, so do not extend the whole-call refusal for that case.


## 2026-10-19 — Hazelcast commits made on main without a task file
Four commits on `main` were authored by ChatGPT with no task file. `b3ed53df` makes the clustered budget and rate counters atomic with entry processors so they stay correct after a lock lease expires, and `b2db8bc3` makes the quorum test wait for propagation before asserting approval refusals; both were reviewed and approved. `34adde0b` and `08939a79` take retained (infinite-lease) locks around approval creation, which closes real races but contradicts `cluster-security.md` and task 202's "lease derived from the timeout". Under owner decision D-0.7-HZ-1 (2026-10-19) task 216 supersedes them with an atomic approval creation and restores bounded leases.
**Cost:** A fix that closes a race by holding a lock forever trades one failure for another, since a crashed member then holds the lock for ever; do not retry retained locks. Work done without a task file cannot be checked against the design documents until after the fact.


## 2026-10-19 — Review of the reconciliation commit 98fd4248
The reconciliation commit was reviewed after merge. Five faults were corrected on `plan/0.7.0`: task 214 named config names from tasks 209 to 212 where 210, 211 and the 215 successors own them; task 213 had lost "added lines only" for `docs/architecture.md` and the explicit ban on "compliant" and "compliance"; tasks 204, 205 and 212 and the reconciliation note said "Owner decision in this chat" instead of a dated statement; the reconciliation note claimed the commit added both docs entries when it added only the `llmstxt` entry; and PLAN.md and the reconciliation note still described PRs #130 and #131 as open. The owner also confirmed the D-1.0-5 rescheduling and made the legal scope of task 214 jurisdiction-neutral.
**Cost:** Dated statements of what the owner chose belong in the repository; a phrase that refers to a conversation is unreadable to the next session.


## 2026-10-19 — PR 130 planning reconciliation and docs guard repair

Reconciled imported tasks 203–214 with the 0.7–1.0 roadmap on the integration branch. The owner selected the approved sealed-state cluster design; 204/205/212 are explicitly superseded, not implemented, and 215 plans implementation successors. Task 209 becomes the existing Spring pattern-scan wiring correction in 0.7; recognisers move to 208 in 0.8. Other feature changes land before the 0.9 freeze; 214 supplies 0.9 evidence. Fixed remaining 0.7 task bases, 198 catalog paging scope, and the nav/llmstxt mismatch blocking PR docs CI. PR remains draft.

**Validation:** strict MkDocs build and all six docs guard scripts passed locally with `DP_REQUIRE_NO_STUBS=true`; active task ids and dependencies checked for missing ids, cycles and superseded prerequisites. No Java implementation changed or new full-reactor result claimed.

**Cost:** two independently numbered plans described conflicting cluster protections and release timing. Keep superseded briefs as history, require concrete implementation successors before 213 starts, and run the standalone docs guards after MkDocs: build success alone missed the nav mismatch.

## 2026-10-09 — Hazelcast approval compare-and-set, split-brain protection, bounded lock waits (202)

Approval consume, approve and reject are now compare-and-set, and the approval map merges consumed-wins, so a healed split cannot revive a consumed approval. Split-brain protection on the approval map is set by `dataprism.hazelcast.approval-minimum-members`: the `tcp-ip` default is a majority after expanding commas and last-octet ranges, portless entries count at the member port, and hostname members or uncountable forms require an explicit minimum (`MISSING_APPROVAL_QUORUM`, `INVALID_APPROVAL_QUORUM`). All quorum checks apply only when approvals are in use, meaning `approval-required-tools` is non-empty or re-identification is enabled (the coordinator extended the kubernetes rule to re-identification, consistent with D-070-15). Every Hazelcast lock wait is bounded by `dataprism.hazelcast.lock-timeout` (default `PT2S`) and refuses with `CLUSTER_LOCK_TIMEOUT`. Review gate: APPROVE — production code and docs approved on re-review of bef0db4f; final test-only fix applied after (validator-level wildcard tests).

**Cost:** Four review rounds, mostly on counting `tcp-ip` members reliably; the last round's only defect was a test that started a member joining a `10.0.0.*` wildcard, now moved to validator level. A merge policy cannot read sealed payloads, so the consumed-wins rule must move to a tombstone once values are sealed. Left for 0.8: unbounded writes in `HazelcastOversightState`, `CachingSyntheticValueSource`, `ScopeIdentityIndex` and `HazelcastApprovalStore.create`'s `putIfAbsent`; budget and rate maps keep the default merge policy; a crash between `replace` and `setTtl` leaves an entry without expiry until eviction, though the stored `expiresAt` refuses it. Do not go back to lock-then-check for consumption.

## 2026-10-09 — Per-source results with stable status codes (190)

`get_entity_context` now returns `sources.<key>.{status, entity}` and the top-level `entity` is gone (D-070-1 b), so same-named fields from different sources are no longer overwritten in a merge. A source refused in scrub or validation is withheld whole as `REFUSED` while the others are returned; if every answered source is refused the call is refused as before (D-070-2 b). There are seven status codes, and an unknown one means not answered (D-070-3 a). The audit disposition is `REFUSED:<code>` (D-070-13 a), which `AuditEvent` accepts in exactly that suffix shape, and `merged:<refused>` is kept for the final pass. The final pass validates an array of the returned trees with no source names, a Breaking change for custom validators that assume an object root. A new metric `dataprism.privacy.source.withheld` counts withheld sources, and `failclosed` counts refused calls only.

**Cost:** Privacy-boundary review asked for changes twice before approving 171647fe. A withheld source must leave no trace: no tree, no raw record for correlation, no dispositions, no synthetic values in `emitted`; mutation proofs for each are in the task history. 0.7 logs with `REFUSED:<code>` cannot be read by a pre-0.7 verifier, though old logs verify with the new one. The two single-source HTTP examples were converted by hand, not re-captured. Do not restore `merged.setAll` semantics.

## 2026-10-09 — Catalog design: list_sources, describe_source, describe_entity_model (197)

`docs/plan/design/catalog.md` now fixes the contracts for the agent's catalog tools: the adapter description SPI and its YAML equivalent, startup checks on description text with a generated fallback, `list_sources` and `describe_source` schemas and audit records for 0.8, `describe_entity_model` for 0.9, and how `get_entity_context` targets chosen sources. The owner decided OD-C2 explicitly, a reserved audit key `names` of `REAL` or `ALIAS`; the other open decisions OD-C1 to OD-C19 were delegated to the recommendations and are in `PLAN.md`.

**Cost:** Review asked for changes twice. OD-C2 deliberately reopens the OD-13 audit shape for one key, so 0.8 must extend the `AuditEvent` grammar, `docs/audit.md`, the verifier and the closed-grammar test for that key and no other. Listing is allow-all in 0.8 and deny-by-default only from 0.9, which the 0.8 release notes must state. Do not widen the `names` key into a general audit-value exception.

## 2026-10-09 — Mutation testing on the privacy modules (195)

A `mutation` Maven profile runs PIT 1.30.0 over core, pseudonymisation, validation and orchestration, and `mutation.yml` runs it weekly and on manual dispatch, publishing the report as an artifact without ever failing a build. First scores: core 81%, pseudonymisation 86%, validation 68%, orchestration 79%, so the 0.9 gate can set thresholds from a measurement.

**Cost:** One core mutant is timing-sensitive, so core is 81% plus or minus a mutant, and core alone takes about three minutes. These are local numbers, not CI numbers; re-run the workflow after 0.7.0 reaches `main` before pinning anything. A PIT run writes `target/`, so never run it beside another build in the same worktree.

## 2026-10-09 — Sealed-link, key-resolver and cluster-security designs (191, 192)

Three internal design documents under `docs/plan/design/` now fix how sealed links, key resolvers and open-source Hazelcast cluster security will be built in 0.8, each approved by security review. Links carry the real key AEAD-sealed under a short-lived link key in padded buckets, bound to the caller and off by default; clusters seal what they store, refuse isolation-only multi-member setups, and refuse every call when the signed pause document is stale or absent. The owner delegated all open decisions to the recommendations, so the documents record each as "Decided (owner delegated)".

**Cost:** The link design needed four review rounds and the cluster design three, mostly on what the sealing does not cover: the owner accepted residual risks T10 and T17, and the 1.0 cluster claim is deliberately qualified (no protection against deletion, short replay or availability loss; transport protection is the deployer's). Review also confirmed four existing Hazelcast defects, listed in `PLAN.md`, which are fix tasks rather than design work. Do not reopen the choice to put only an opaque handle in the link; (a') was chosen with the key-destruction procedure as its price.

## 2026-10-09 — Supply chain attestations and configurable request limits (188, 189)

Release builds now attach a CycloneDX SBOM to each of the 14 modules deployed to Central and to the GitHub Release, push images with buildx SBOM and provenance, sign every pushed image digest keylessly with cosign, and attest jars, images and release assets; `docs/verifying-releases.md` tells a consumer how to check each. Separately, `dataprism.limits.*` binds all six request limits into one `PRIVACY_CRITICAL` bean used by both orchestrator wiring sites, with `INVALID_REQUEST_LIMITS` on bad values and refusal of an application-supplied `RequestLimits` bean.

**Cost:** None of the signing and attestation steps run outside a real release, so they are unproven until 0.7.0; the five-item checklist is in `PLAN.md`. Task 188 needed two review rounds. For 189, `data-prism-connectors-rest` cannot see the bean without the autoconfigure module; a standalone copy of the defaults was the first answer, and review made it fail closed when any `dataprism.limits.*` key is set with no bean. The hard-coded bean count in `AutoConfiguredBeanInventoryTest` (53 to 55) will conflict with any other task adding a bean. A raw `FactoryBean` with `allowEagerInit=false` still escapes the preflight; it is a follow-up, not fixed.

## 2026-10-09 — Road to 1.0 agreed

The roadmap from 0.7 to 1.0 is now recorded in `docs/plan/roadmap.md`, replacing the draft ideas file, with the owner decisions and design-time code facts in `PLAN.md`. 1.0 is defined as a privacy layer an operations team can run against hundreds of services, where an LLM agent discovers sources, follows sealed one-step links between them and compares per-source results, never seeing a real identifier. The plan is 0.7 (foundations and design), 0.8 (many-source core), 0.9 (release candidate, API freeze at 0.9.0) and 1.0 (stability promise, no new features).

**Cost:** The first draft listed Hazelcast Enterprise as an option for cluster security; the owner ruled it out, so cluster security is designed on open-source Hazelcast only. Sealed links are new cryptography in a privacy path, which is why the roadmap schedules a threat model in 0.7 and an external review in 0.9, with a fallback of chaining only from human-supplied keys. Design-time checks of the code corrected one claim: sources past `maxSources` are already marked `SKIPPED_OVER_LIMIT` per source, so the problem is a partial answer, not an invisible one.

## 2026-10-09 — Maven 3.10 release guards and Central plugin investigation (185, 186)

Task 185 added a "Guard Maven is 3.9.x" step to both jobs of `publish-central.yml`, directly after `actions/setup-java`, which fails unless the first line of `./mvnw -v` matches `Apache Maven 3.9.N`. It also added a Dependabot ignore for `org.apache.maven:apache-maven` >= 3.10. Task 186 (investigation only) found no fixed plugin: `org.sonatype.central` is at 0.11.0 and the `io.github.mavenplugins` fork 1.3.1 has the same bug. The cause is a Maven 3.10.0 change in `LegacyLocalRepositoryManager.overlay`, which now writes `maven-metadata-local.xml`, `_remote.repositories` and `.locks/` instead of `maven-metadata-central-staging.xml`. Upstream: apache/maven #13388 (issue) and #13389 (PR against maven-3.10.x), mavenplugins #78 and #79.

**Cost:** The Dependabot ignore may be only a safeguard, because Dependabot updates the wrapper only when its `maven_wrapper_updater` experiment is on, and that was not verifiable. Do not use `-DskipPublishing=true` to check a bundle: in 0.11.0 it filters out every artifact and builds none. Use `-DcentralBaseUrl=http://127.0.0.1:9`, which needs a `central` server entry, so run it in CI only. There is no public tracker for the Sonatype plugin; an issue text is drafted for the owner in the retired 186 task file. Keep the 3.9.16 pin until a fixed Maven or plugin passes that check.

## 2026-10-09 — 0.6.0 publication complete and repository housekeeping (187)

The re-run of `publish-central` on the pinned wrapper validated on Central with 14 "Pre Bundling - deleted" lines, one per module. The owner published deployment `aca7186a`, and Central was live at about 12:20Z on 2026-10-09. The other channels had completed earlier or followed: the GHCR image at 08:39Z, the MCP registry at 11:55Z, and the GitHub Release published. The after-action report for 0.6.0 was presented to the owner in chat as a private Artifact and is not in the repository. The owner delegated D-184-A, B and C and they were decided: D-184-A (b), a release-path step that fails unless `./mvnw -v` reports 3.9.16 (task 185); D-184-B, a Dependabot ignore for `org.apache.maven:apache-maven` >= 3.10 (task 185); D-184-C, investigate only with no unpinning (task 186). Remote branches `task/55` and `task/67` were deleted and kept locally as tags `archive/task-55` and `archive/task-67`. The owner's main checkout was fast-forwarded to `87a2a720`.

**Cost:** The 36 Dependabot alerts on Pillow are stale: `requirements.txt` pins 12.3.0 and every vulnerable range is `< 12.3.0`. An API dismissal by Claude was refused by the permission classifier, so the owner dismisses them in the GitHub UI; do not retry it through the API. The amd64 Docker smoke is still not run.

## 2026-10-09 — 0.6.0 released after a Central rejection: Maven Wrapper pin and tag move (184)

Central rejected the first 0.6.0 bundle on all 14 modules with "Bundle has content that does NOT have a .pom file". The `ubuntu-24.04` runner image had moved Maven from 3.9.16 to 3.10.0, and under 3.10.0 central-publishing-maven-plugin 0.11.0 skipped its "Pre Bundling - deleted .../maven-metadata-central-staging.xml" step, so the bundle carried the staging metadata. Task 184 (PR #127, merge commit `87a2a720`) added Maven Wrapper 3.3.4 in `only-script` mode, pinned Maven 3.9.16 with `distributionSha256Sum`, and routed every workflow Maven call through `./mvnw`. Decisions D-184-D (leave the `mvn` mentions in docs) and D-184-E (CHANGELOG entry under `[Unreleased]`) took the recommendations in the task file.

**Cost:** D-REL-1 (a): the owner moved the `v0.6.0` tag from `21f3a008` to `87a2a720`. The change is workflow-only and the artifacts are equivalent; the precedent is 0.2.0. The release workflow's 422 on the re-tag was expected, because the GitHub Release already existed; do not treat it as a failure. Pinning works around the Maven 3.10 behaviour and does not fix it, so do not unpin until task 186 shows a staged bundle under 3.10 has no `maven-metadata-central-staging.xml`. The cause was found only by reading the plugin's bundling log lines; a runner image change is invisible in the repository.

## 2026-10-09 — 0.6.0 cut locally on release/0.6.0-cut (183)

Task 183 made `release/0.6.0-cut` the 0.6.0 release candidate on this machine. Every module and parent pom, `server.json` (both version fields), the Dockerfile, the Kubernetes image tag, the `publish-image` dispatch default, the README and docs literals are 0.6.0, and the CHANGELOG `[Unreleased]` section is now `[0.6.0] - 2026-10-09` with only the `releases/tag/v0.6.0` link added. The release-profile build (`mvn -B -Prelease -Dgpg.skip=true clean verify`) passed with surefire 1704 and failsafe 17, no failures or skips, and all jars at 0.6.0. The owner also switched main's required status checks to `ci-gate` alone (strict) on 2026-10-09, completing the task 165 post-merge step. Nothing is pushed, tagged or published; the branch head is e39b4319.

**Cost:** The extension snippet was built against a scratch `file://` deploy before publication (D-183-B a), but that deploy also wrote into the real `~/.m2/repository/io/github/aindriub/`, which the implementer had to clean up by hand; use a repository-local `-DaltDeploymentRepository` and a separate `-Dmaven.repo.local` next time. `server.json` was validated against the 2025-12-11 schema. The date `2026-10-09` is the cut date and may need re-dating at tag time, as 0.5.0 did (D-151-C). Release steps that remain are owner-gated: release PR, tag `v0.6.0`, Central publish, GHCR image, MCP registry, then the AAR.

## 2026-10-09 — 0.6.0 wave 12: deterministic sources order, shared ToolAdmission.none() and interrupted-close drain (179, 182)

Tasks 179 and 182 merged onto `release/0.6.0`. `get_entity_context` now emits `sources` sorted by emitted key (the alias, or the real name when exposed), so the order is stable across JVMs (D-179-1 a). `ToolAdmission.none()` is one shared instance recognised by identity in `ToolOptions`, with no `isNone()`; `.admission(ToolAdmission.none(), null)` is accepted, and real policies and subclasses still need a fingerprinter (D-179-2 b). `AuditEventListeners.close()` on an interrupted thread now drains queued events within the drain timeout, joins the reporter and restores the interrupt in a `finally` (D-180-1 b). Full reactor 1717 tests green at 179.

**Cost:** 182's waits are all elapsed-time bounded and durations saturate (huge to `Long.MAX_VALUE`, negative to 0, drop interval minimum 1 ms); the first version overflowed on a huge `dropLogInterval`, which threw in the constructor after the dispatcher thread had started and leaked it. Do not log on the closing thread (the 178 hung-shutdown bug). `AuditEventListenerTest` was run 10 times at each stage. 179 needed `ToolResultCharacterisationTest` run on 3 JVMs to prove the order stable; goldens stayed byte-identical, so the old normalisation was not needed for ordering. An identity check on a shared `none()` means a subclass or copy is not "none" and must supply a fingerprinter; do not add `isNone()`.

## 2026-10-09 — 0.6.0 wave 12: audit follow-ups and architecture fixture move (180, 181)

Tasks 180 and 181 merged onto `release/0.6.0`. The `AuditSinkSelection` JSON-projection preflight no longer has its unreachable FactoryBean loop (`getBeanNamesForType` already finds typed FactoryBeans; the Spring AOT limitation of `isBuiltInSink` is now in its Javadoc). `AuditEventListeners.close()` on an interrupted thread still writes the final drop line, bounded, and restores the interrupt flag, and the thread-count tests compare thread identities rather than counts. Thirteen architecture fixtures moved as pure renames into `audit/fixture`, `oversight/fixture` and `mapper/fixture`; full reactor 1711 tests, 0 failed.

**Cost:** The interrupted-close fix is partial. `thread.join(drainTimeout)` throws at once on an interrupted thread, so the drain is skipped: queued events are dropped and counted and the reporter thread is not joined (`AuditEventListeners.java` about lines 232-266); left open in PLAN.md. A plain `tryLock()` plus inline `log.warn` would bring back the hung-shutdown bug from 178, so do not log on the closing thread. The doc-count sweep in 181 changed nothing: every counted claim already matched the code. `AuditEventListenerTest` ran 10 times green, plus 5 more after the last test-tightening commit.

## 2026-10-09 — 0.6.0 wave 11: CHANGELOG, migration page and architecture records (162)

Task 162 merged onto `release/0.6.0-spring`. `CHANGELOG.md` `[Unreleased]` carries the Breaking, Added, Changed, Fixed and Build entries, and `docs/migration-0.6.md` lists every moved type (51 rows), removed constructor, refusal code, the YAML 1.2 changes and the logger renames, grouped by audience. `docs/architecture.md` records the new layout, D-0.6-1 to D-0.6-5 and the map-key decision; `docs/conventions.md` and the stale references were corrected. Full reactor 1708 tests, 0 failed.

**Cost:** Seven planning claims were false and the implementer corrected them: string-field refusals apply only in boolean and numeric fields (in string fields the change is silent), the "could not be serialised" message pre-existed, the `extending.md` section moved to about line 426, "34 root types" was core only (git shows 50 renames plus 2 delete/add), `$JsonProjection` was a helper so bean counts went 50 to 53, 160's torn-checkpoint rule is narrow, and there are six YAML readers, not five. Review asked for changes (capitalised booleans, the `TransportProperties.Http` row, the constructor count). `mkdocs` is unavailable locally, so the CI docs-site job is the only check; count rows against `git diff -M`, not against hand-backs.

## 2026-10-09 — 0.6.0 unplanned fix: bounded close() and json-directory Condition (178)

Owner-relayed review findings on PR #124. `AuditEventListeners.close()` now writes its final drop report on a short-lived named daemon thread joined for at most 1 s, so a blocked appender cannot hang shutdown. The projection and its preflight read `dataprism.audit.json-directory` through the Binder-based `AuditSinkSelection.JsonDirectoryConfigured` condition instead of `@ConditionalOnExpression`.

**Cost:** The SpEL string literal made a valid path with an apostrophe prevent startup, a regression introduced by 161. Do not interpolate configured values into expression strings. The new tests (hanging appender; apostrophe, spaces, `#{`, `${`, backslash paths) failed first. Tester PASS 1711/0, 10 repeat runs, inventory on JDK 25.

## 2026-10-09 — 0.6.0 unplanned fix: canonical annotation rendering in the bean inventory (177)

PR #124 CI failed on build (21) and (25) because `AutoConfiguredBeanInventoryTest` compared `Annotation.toString()`, whose attribute order differs between JDK vendors. The test now uses a canonical renderer (attributes sorted by name, deterministic values, recursive) and `bean-methods.txt` was regenerated.

**Cost:** The regeneration was proven a pure format change for all 53 beans. It passes on Oracle JDK 21 and OpenJDK 25 and the mutation proof is retained. Snapshot tests must not depend on unspecified `toString` formats.

## 2026-10-09 — 0.6.0 wave 10: read-only AuditEventListener SPI (163)

Task 163 merged onto `release/0.6.0-spring`. Applications can register `AuditEventListener` beans that receive a read-only `AuditEvent` after the configured audit sink accepted it. A single `AuditEventListeners` dispatcher (bean `dataPrismAuditEventListeners`, `PRIVACY_CRITICAL` / `COMPETING_BEAN_REFUSAL`) delivers on one daemon thread behind a bounded queue (`dataprism.audit.listeners.queue-capacity`, default 1024), so a slow or hung listener cannot delay audit calls. Drops are reported content-free as `AUDIT_LISTENER_DROPPED`, failures as `AUDIT_LISTENER_FAILED` with the exception class name only. There are now 53 `@Bean` methods (the task said 56/57).

**Cost:** Review asked for changes twice. Defects found were a drop log written inside the recorder lock, an interrupt flag left set that killed the dispatcher, a flaky start assumption in a test, drops going unreported while a listener hangs (fixed with a separate reporter thread), the reporter thread not joined, and `close()` able to hang on the report lock. Do not log or block inside the recorder lock; only an O(1) offer belongs there. Open: a theoretical test flake at `AuditEventListenerTest` about line 77, and `close()` on an already-interrupted thread skips the final drop line. Tester PASS at 8c5242b9.

## 2026-10-09 — 0.6.0 wave 9: Spring configuration metadata (164)

Task 164 merged onto `release/0.6.0-spring`. The autoconfigure jar now ships `META-INF/spring-configuration-metadata.json`, describing all 79 `dataprism.*` leaf keys, so IDEs complete and describe them in YAML. The processor runs only through `annotationProcessorPaths` and is in no dependency tree. `ConfigurationMetadataDocumentedTest` checks the metadata and `docs/configuration.md` against each other exactly, in both directions, including typed defaults; 10 known gaps (mainly binder-bound `sources.*`) sit in a self-checking gaps file.

**Cost:** The processor lost the nested types once 158 made them top-level, so 12 `DataPrismProperties` fields needed `@NestedConfigurationProperty`, and multi-name field declarations had to be split one per field (both coordinator-approved; `PropertyNamesFrozenTest` still green). Review found the duplicate-row case undetected, a missing data-stream-type hint and a wrong reason on the `sources.*` gap, all fixed in 16ca2c8f. Do not put the processor on the dependency classpath: D-164-A forbids it, and classpath discovery was rejected. Tester PASS at 383ba6ed (1670 tests, 0 failed).

## 2026-10-09 — 0.6.0 wave 9: JSON audit projection as its own classified bean (161)

Task 161 merged onto `release/0.6.0-spring`. `JsonProjection` is now the `PRIVACY_CRITICAL` / `COMPETING_BEAN_REFUSAL` bean `dataPrismJsonAuditProjection`, and `TeeAuditSink` is `Closeable` (projection then primary, idempotent). Two new startup refusals, `AUDIT_JSON_PROJECTION_WITHOUT_BUILT_IN_SINK` and `AUDIT_JSON_PROJECTION_MISSING`, mean an application `AuditSink` with `sink=hash-chained` and a json-directory no longer starts. There are now 52 `@Bean` methods (the task said 51) and two new `PrivacyExtensionPoints` rows.

**Cost:** Making the projection an `AuditSink` made `AuditRecorder` injection ambiguous, so it is a separate non-sink bean; do not retry that. Review found three defects: the primary `FileChannel` leaked when the projection was refused (the projection is now resolved before the authoritative file is opened, and the primary is closed if tee construction throws), the in-bean sink check missed FactoryBean/lazy sinks, and `COMPETING_BEAN_REFUSAL` was not real with overriding on (hence `AUDIT_JSON_PROJECTION_MISSING`). Follow-ups: the FactoryBean loop in `AuditSinkSelection` is dead code, and `isBuiltInSink` would misfire under Spring AOT (unsupported today). Tester PASS at 044b5d46 (1681 tests, 0 failed).

## 2026-10-08 — 0.6.0 wave 8: DataPrismAutoConfiguration split by concern, JWT into spring.boot.jwt (159)

Task 159 merged onto `release/0.6.0-spring`. `DataPrismAutoConfiguration` keeps its FQCN but is about 45 lines with no beans; it imports 14 package-private configuration classes in the old registration order, one per concern, plus a `JsonProjection` helper. There are 50 `@Bean` methods (the task's 55 counted Javadoc mentions). `JwtDecoderSupport` and `JwtCallerContextExtractor` are in `spring.boot.jwt`, and ArchUnit forbids `validation` and `jwt` depending on each other in either direction.

**Cost:** The risk was `@ConditionalOnMissingBean` order, so `AutoConfiguredBeanInventoryTest` was generated before the move and passes unchanged after it: a static view of method- and class-level conditions and classifications, and runtime views for 8 scenarios. Review found the static view ignored class-level `@Conditional*`; the polish commit added it, proven by mutation. Visible side effects: the logger categories `DataPrismAutoConfiguration$AuditSinkSelection` and `$JsonProjection` became `AuditSinkSelection` and `JsonProjection`, and configuration-class bean names changed (both go in 162's migration page). Stale `DataPrismAutoConfiguration#method` references remain in comments and docs and are assigned to 162. Scope waiver: one comment line in `validation/DataPrismContractValidator.java`. Tester PASS at 4a0764a3 (1669 tests, 0 failed).

## 2026-10-08 — 0.6.0 wave 7: DataPrismProperties split by concern (158)

Task 158 merged onto `release/0.6.0-spring`. `DataPrismProperties` is now a 182-line root plus 12 other top-level `*Properties` classes, one per concern. Validation lives in `spring.boot.validation` (`DataPrismPropertiesValidator`, `DataPrismContractValidator`). `PropertyNamesFrozenTest` freezes 110 `dataprism.*` paths, types and defaults, there are still 103 + 8 refusal codes in the same order and 55 `@Bean` methods, and the FQCN, prefix and imports files are unchanged. ArchUnit now says `validation` must not depend on `spring.boot.jwt` (with `allowEmptyShould` until 159 creates the package) and nothing outside `spring.boot` depends on `validation`.

**Cost:** One deliberate behaviour change: `INVALID_MODEL_DESCRIPTOR_FILE` chains a fresh, value-free cause, but only for coded (`UPPER_SNAKE: `) reader messages, never for uncoded, enum or IO messages. The package move forced visibility widenings (`sameOrInside`, `clusterSettingsSet`, `effectivePattern`, and the contract validator's class, constructor and `validateIntegrations`), and `JwtCallerContextExtractor` and `JwtDecoderSupport` needed type-reference edits (scope waiver). The frozen-names test has known blind spots: constructor binding, unit annotations, and mutable versus immutable collection defaults; none changed, but the test would not notice. Review found a vacuous case-sensitive leak assertion, an unneeded public `usableHeaderName`, unused imports and a stale line reference; the leak test was proven non-vacuous by temporarily chaining every exception (it failed) and reverting.

## 2026-10-08 — 0.6.0 wave 6 addendum: interface and abstract map key types (175)

Task 175 merged onto `release/0.6.0-jackson3`. A record with a `Map<CharSequence|Comparable|Serializable, V>` component now works: a declared interface or abstract key type is deferred to `CheckedKey`'s per-key check at write time, so JDK key classes on the allowlist are written as in Jackson 2 and user classes are refused at any depth. Concrete user key classes are still refused at startup, and `CheckedKey` now forwards `resolve`, `createContextual` and `handledType`.

**Cost:** The key modifier rejected the declared interface before the per-key check, so such records passed startup and failed every request with `SOURCE_MODEL_NOT_A_RECORD`; do not decide on declared key types alone, decide on the runtime key. JDK `StringBuilder` and `CharBuffer` keys are refused where Jackson 2 wrote their text. Open: a component-level `@JsonSerialize(keyUsing=...)` can write a user key by `toString()` as a field name, which is not classified like a value (see PLAN).

## 2026-10-08 — 0.6.0 wave 6 addendum: record properties must match components (174)

Task 174 merged onto `release/0.6.0-jackson3`. Source-model validation now checks structurally that every property the bean serializer emits for a record comes from a real record component field or 0-arg accessor; only real any-getter properties are exempt. It runs at startup and at runtime and refuses with `SOURCE_MODEL_NOT_A_RECORD` (simple class name only). Renames via `@JsonProperty`/`@JsonGetter` (including through interfaces), `@JsonValue`, `@JsonUnwrapped`, `@JsonNaming` and class-level `@JsonSerialize` still work as in Jackson 2.

**Cost:** 173's reflective `getDeclaredMethods()` scan missed annotations on interface default methods, so `@JsonProperty default String getURL()` emitted "getURL" instead of "url" and strict requests failed `UNKNOWN_FIELD`; do not go back to scanning methods, ask the serializer what it emits. Review found two bypasses (any-getter with `enabled=false`; a `@JsonAppend` virtual property named like a component). `@JsonAppend` naming a component is deliberately refused although Jackson 2 printed it. Two test runs (170, 174) were invalidated because fixes were sent to a worktree while a tester was building in it; never do that.

## 2026-10-08 — 0.6.0 wave 6 addendum: SourceTree Jackson 2 parity and record-only source models (173)

Task 173 merged onto `release/0.6.0-jackson3`. `SourceTree` now starts from `configureForJackson2()` with explicit pins, so enums serialise by `name()` (values and keys), `Month` by name, legacy `Date`/`Timestamp`/`sql.Date`/`Calendar` as epoch millis, records by components only, and `@JsonFormat` is honoured. Source models must be records: startup refuses others with `SOURCE_MODEL_NOT_A_RECORD` (`DataPrismContractValidator`, via new `SourceModels`) and `SourceTree` refuses beans at runtime. A Jackson 2 versus Jackson 3 probe over the full matrix leaves only D-173-1 and D-173-2 as differences.

**Cost:** Found by external review: Jackson 3's default `WRITE_ENUMS_USING_TO_STRING` made `SourceTree.of()` emit `toString()`, changing inputs to hashing, tokenisation and synthesis; 167's pin covered only `DataPrismObjectMapper`. The parity check must cover every mapper that serialises, not just the output one. Reproducing Jackson 2 bean introspection on Jackson 3 was open-ended (four CHANGES review rounds, each finding another bean path), so the contract was narrowed to records instead; do not retry bean parity. About 15 test adapters moved from `DataSourceAdapter<String>` to a `TestPayload` record. Known gap: a `Map` with an interface-typed key (`Comparable` and similar) is refused at runtime, not startup.

## 2026-10-08 — 0.6.0 wave 6: Jackson mapper hidden and guarded (168), docs (169), strict YAML readers (170), Javadoc gate (171)

Tasks 168, 169, 170, 171 and 172 merged onto `release/0.6.0-jackson3`. data-prism's mapper is no longer public: `DataPrismObjectMapper` and the two tool constructors lose their mapper, `DataPrismMcpServer.Wiring` shares one mapper with the MCP server and both tools, and four ArchUnit rules (public exposure including `McpJsonMapper`, JSON factory allowlist, Spring-managed classes, obtained mappers such as `JsonMapper.shared()`) enforce it. The five YAML readers and `ConfiguredJsonSources` now refuse, at startup, nine kinds of bad input (`DUPLICATE_CONFIG_KEY`, `UNKNOWN_CONFIG_KEY`, `NON_STRING_CONFIG_SCALAR`, `INVALID_CONFIG_BOOLEAN`, `LEADING_ZERO_CONFIG_NUMBER`, `TRAILING_CONFIG_CONTENT`, `UNSUPPORTED_CONFIG_YAML`, `INVALID_CONFIG_SHAPE`, `NULL_LIKE_CONFIG_SCALAR`) using a hand-written parser, and no longer echo configured URLs or credentials. `build.yml` now builds Javadoc with the release profile on every PR. Tester PASS for 168 (1467) and for 170 on a clean full reactor (1592).

**Cost:** 168's first review found the Spring rule missed unannotated Spring-dependent classes, so it now treats any class depending on `org.springframework..` as managed; ArchUnit still cannot see a class-literal `getBean` in a class with no Spring dependency, which cannot exist by that rule's construction. 170 took three review rounds, mostly about credential echoes in configuration-location messages: do not print a configured URL or path unfiltered; any `@` gives a placeholder, and a token in a host label would still show (documented). An empty `tls:` used to silently disable `requireHttps` and is now refused. 169's first review caught invented "Rejected" alternatives and a rewrite of D-139-A; the decision log is kept verbatim, so its acceptance grep for "is a Jackson module" is knowingly not empty. 171 was unplanned: 157's polish left two `{@link}`s unresolvable, which would have failed the 0.6.0 publish, because `release.yml` runs plain verify and only `publish-central.yml` uses the release profile. Do not rely on the release workflow to catch Javadoc errors. 172 was an integration fix: 170's `StrictYaml` builds a `YAMLFactory`, which 168's factory rule rejected, and neither task saw it alone; four mapper-allowlist entries had also gone stale. Run the full reactor on the merged branch, not only per task.

## 2026-10-08 — 0.6.0 wave 5: reactor ported to Jackson 3 (task 167) and D-167-1 decided

Task 167 merged onto `release/0.6.0-jackson3`. The reactor now uses Jackson 3.1.5 with builder-made private mappers (J3-2), the enforcer bans Jackson 2 except `jackson-annotations` (J3-5, with a ban proof), and `Boot4RegressionGuardsTest` asserts Jackson 3 converters. The ArchUnit mapper rule covers constructor, `builder()`, `build()` and `rebuild()` with four negative fixtures. All 166 JSON goldens are unchanged. Tester PASS on JDK 21 (1455 tests, 0 failed, 0 skipped); first review asked for changes (the `JwtDecoderSupport` catch missed `JacksonException`), fixed with tests, re-review APPROVE. D-167-1 (b): YAML 1.2 is accepted, and task 170 now also refuses non-`true`/`false` booleans, leading-zero numbers and trailing YAML documents.

**Cost:** Jackson 3 changed defaults that had to be pinned back to Jackson 2 behaviour, each with a test: `SORT_PROPERTIES_ALPHABETICALLY` off, `FAIL_ON_EMPTY_BEANS` on, `WRITE_ENUMS_USING_TO_STRING` off and `WRITE_DATES_AS_TIMESTAMPS` off on `DataPrismObjectMapper`; `STRIP_TRAILING_BIGDECIMAL_ZEROES` on in `SourceTree`; `FAIL_ON_TRAILING_TOKENS` and `FAIL_ON_NULL_FOR_PRIMITIVES` off in the YAML readers. Do not rely on Jackson 3 defaults. Jackson 3 exceptions are unchecked, so a `catch (IOException)` no longer sees parser failures, which is what review caught in `JwtDecoderSupport`. Behaviour changes accepted: YAML 1.2 meaning of `yes`/`no`/`on`/`off` and leading-zero numbers; `java.time` and `Optional` serialised natively in `SourceTree` (the engine still classifies or refuses them); the tool failure message is now "the response could not be serialised". Seven test files outside Owns were edited for `asText` to `asString` only (waiver). JDK 25 and container-smoke were not run locally and are covered by CI on the PR. The review also found that the mapper rule does not catch obtained mappers (`JsonMapper.shared()`, Spring's auto-configured bean); that went into 168.

## 2026-10-08 — 0.6.0 wave 4: Jackson 2 characterisation tests (task 166) and task 170 planned

Task 166 merged onto `release/0.6.0-jackson3`. 44 tests in `data-prism-integration-tests` now pin today's Jackson 2 behaviour as golden files or parsed values: the JSON audit projection, checkpoint lines, two tool results and the five YAML readers. Task 167 must keep them green or list each difference for owner acceptance. The run also led to task 170 (D-166-1 a, D-170-1 b, D-170-2 a), so the readers will refuse duplicate keys, unknown keys and unquoted non-string scalars at startup. Tester PASS on JDK 21 (1444 tests, 0 failures; stable over 3 JVMs); reviewer APPROVE.

**Cost:** The tests found silent behaviour nobody had chosen: duplicate keys last-wins in all five readers, unknown keys ignored in four, and YAML 1.1 booleans and octal coerced into String fields such as a key-store path. `get_entity_context`'s `sources` map order varies between JVM runs, so that golden normalises it (follow-up in PLAN.md). The structured-content golden pins the Map conversion, not the SDK wire bytes, so do not read it as a wire-format guarantee. Regenerate goldens with `-Dcharacterisation.record=<dir>` and diff by hand; do not let line-ending conversion touch them (170 adds `.gitattributes`).

## 2026-10-08 — 0.6.0 wave 3: audit package split into format, sink, checkpoint, retention, verify; verifier CLI moved (task 157)

Task 157 merged onto `release/0.6.0-moves`. `audit` keeps 9 contract types in its root and has five subpackages (`format`, `sink`, `checkpoint`, `retention`, `verify`). The verifier CLI is now `audit.verify.AuditChainVerifierCli` with no forwarding class (D-0.6-4), which breaks operators' command lines until 162 documents it. ArchUnit locks the layout: the audit root does not depend on its subpackages, `format`, `sink` and `checkpoint` do not depend on `verify`, `retention` reaches `verify` only through `AuditRetention` to `AuditChainVerifier`, and the audit slices are free of cycles. Tester PASS twice on JDK 21 (full reactor, 1400 tests, 0 failures); reviewer APPROVE.

**Cost:** Six package-private members had to become public because they cross the new boundaries (`FileAuditSink.TORN_TAIL_TERMINATOR`, `terminateTornTail()`, `closeQuietly()`; `SegmentedFileAuditSink.segmentDate()`; `AuditChainVerifier.verifySegments()`; `AuditChainVerifierCli.run()`). `AuditEventHash`, `AuditCheckpoint` and `AuditCheckpointSink` stayed in the root, against the planner's guess, because `AuditRecorder` uses them and the root may not depend on a subpackage. `retention` to `verify` cannot be removed by placement, hence the class-level allow-list. `FileAuditCheckpointSink` could have moved to `audit.sink` to keep the torn-tail helpers package-private; declined, since `terminateTornTail` only appends CRLF and the widening grants no new power. Review polish closed follow-up (as) from 156 by replacing Javadoc-only imports with FQCN links.

## 2026-10-08 — 0.6.0 wave 2: core root package split into spi, model, engine, refusal, limits, metrics (task 156)

Task 156 merged onto `release/0.6.0-moves`. The 34 public types that sat in the `core` root now live in six subpackages with unchanged simple names, as a pure move with no forwarding types (D-0.6-1). ArchUnit locks the layout: the exact `core` package is empty, `core.spi` does not depend on `core.engine`, and the `core.*` slices are free of cycles. The old to new FQCN table is in the last commit body for task 162. The Jackson 3 task files (166 to 169, branch `plan/jackson3`) were merged in the same pass and the 0.6.0 wave table re-sequenced around them. Tester PASS on JDK 21 (full reactor, 1396 tests, 0 failures); reviewer APPROVE.

**Cost:** JDK 25 was not available locally, so only CI covers it. The bytecode-based slices rule cannot see a javadoc-only import, so `RefusalPaths` importing `model.ScrubResult` leaves a source-level `refusal` and `model` cycle (follow-up as). `docs-site/diagrams/README.md` still links the old paths (ar, folded into 162). 156 was already running when the Jackson 3 plan landed, so 166 was re-sequenced to follow the moves instead of preceding them; its tests are written against the post-move names.

## 2026-10-08 — 0.6.0 wave 1: ArchUnit audit/oversight, tool options records, tee/checkpoint hardening, ci-gate

Tasks 154, 155, 160 and 165 merged onto `release/0.6.0-wave1`. `audit` and `oversight` are now under the core outer-layer ArchUnit rule (baseline 0 violations). `ToolOptions` and `SourceFanOutOptions` replace the MCP and orchestration overloads, with admission named explicitly through `.noAdmission()` or `.admission(policy, fingerprinter)`. `TeeAuditSink` poisons on any `Throwable`, the checkpoint writer terminates a torn tail with `\r\n`, and the verifier reports `TORN_CHECKPOINT_LINE`. build.yml has a `ci-gate` summary job and pages.yml's job is `docs-site`. Tester counts were about 1,380 to 1,386 tests per branch with no failures; Dependabot PR #118 (maven-dependency-plugin 3.11.0) was folded into 155.

**Cost:** 154 failed review once: the fixture tests asserted `check()` throws, which also happens when the rule is empty, so they were vacuous; the fix uses `evaluate()`/`hasViolation()` plus a named violation, and removing `audit` from the subjects now fails the test. Do not assert on a thrown exception to prove an ArchUnit rule is non-empty. 160 failed review once for catching `RuntimeException` rather than `Throwable`. The owner chose the narrow torn rule (only `\r`-ended lines and a final unterminated unparseable chunk), which narrows D-0.6-7's "or otherwise unparseable"; other garbage stays exit 1. Residual risk: someone who can write the checkpoint file can label a deletion "not tampering", and a CRLF-converted checkpoint file reports every line torn (exit 4). The owner declined a Jackson databind ban for `audit`. The owner must switch main's required checks to `ci-gate` alone after it first reports on main.

## 2026-10-08 — 0.5.0 released in git: PR #117 merged, v0.5.0 tagged at c850c3e2

PR #117 merged to `main`, the Javadoc fix merged through PR #119, and `v0.5.0` is tagged at c850c3e2. An external review of #117 found two P2 defects, fixed by tasks 152 and 153, and the container-smoke SIGPIPE fix (exit 141 under pipefail) went in on the same PR. Branch protection now requires `build (21)`, `build (25)` and `container-smoke`. Dependabot closed #114, #115 and #116 automatically after the merge, and its docker run proposed no Java 26 tags, which is the proof task 145's ignore rules work. Nothing is published to Central, GHCR or the MCP Registry yet.

**Cost:** v0.5.0 was first tagged at 05bbd00b. `release.yml` created a GitHub Release from it while publish-central's stage failed on a Javadoc error, because `release.yml` runs plain `mvn verify` and never builds Javadoc (follow-up ap). Nothing was published. With the owner's approval the release was deleted, the Javadoc fix (PR #119, 85d7b88f) merged, and the tag moved to c850c3e2. Do not tag before publish-central's stage has passed on the candidate commit. Separately, the branch-protection check named `build` was also produced by `pages.yml`, so after task 144's matrix it silently gated on the docs build; the owner switched the required checks on 2026-10-08 and task 165 fixes it properly (aq).

## 2026-10-08 — External review of PR #117: correlation header stripped unconditionally, torn audit tail terminated on resume

An external review of PR #117 found two P2 defects. Task 152: the outbound interceptor now removes the configured correlation header unconditionally and sets it only from a validated id, so a client default header can no longer leak a stale or unvalidated id. Task 153: a resumed `FileAuditSink` terminates a torn tail with `"\r\n"` and fsyncs (failing closed with AUDIT_SINK_OPEN_FAILED), and the verifier reports any CR-ended line as INTERRUPTED_WRITE_FRAGMENT without parsing it. A legacy fused line stays FIELD_COUNT_MISMATCH and the message names the pre-0.5.0 cause. The container-smoke exit 141 (SIGPIPE under pipefail, fix e23de419) was caught by CI on the same PR.

**Cost:** 152: mutation proof, putting the remove back inside the `if` fails 4 of 5 new tests. 153: the implementer blocked once on Owns, because two existing tests built a fused line by restarting a sink on a torn file and the new writer removes that premise; the Owns amendment let them be re-expressed with the same intent. A CRLF-rewritten file reports exit 4 (5 with `--checkpoints`); this gives an attacker nothing new, since deleting the same lines gives exit 0, and counting heuristics were rejected because they would raise false breaks on a crash loop. The CR-rule mutation is caught by 4 tests, but not at all five tear points (follow-up ak). `FileAuditCheckpointSink` still has the same hazard (am). Do not retry a line-count heuristic for torn tails.

## 2026-10-07 — 0.5.0 cut done locally: version 0.5.0, changelog, cut-time docs fixes

Task 151 bumps every pom, `server.json`, the Dockerfile `ARG VERSION`, the Kubernetes image tag, the publish-image default and the docs version literals from 0.4.1 to 0.5.0. It adds a dated `[0.5.0] - 2026-10-07` CHANGELOG section listing all 18 startup refusal codes, which the reviewer matched to the code. It also fixes the stale `docs/audit.md` record-version text and hashed-field list, `README.md:203`, the `docs/extending.md` snippet and evidence paragraph, and the (ae) line wraps. A non-release `mvn clean verify` ran 1350 tests with 0 failures, errors and skips. On 2026-10-08 the owner ran `check-class-version.sh 65` over the 19 `data-prism-*-0.5.0.jar` files and all passed at major 65. Nothing is pushed, tagged or published.

**Cost:** Review asked for changes once (two audit.md wraps, the CHANGELOG a to f letter rule, exact extending.md wording). The AI tooling's auto-mode safety checks denied the `-Prelease` build, mkdocs and a `bash -c` script locally, so those checks are deferred to `release.yml`, the publish-central stage job and the pages workflow; do not retry them locally (aj). The extension `mvn package` against Central 0.5.0 cannot run until publication (D-151-A fallback). Incident, 2026-10-07: an agent printed the owner's local Maven settings file, which exposed a personal Central publishing token in the session transcript. The owner rotated and revoked it the same evening. GitHub Actions uses a separate token (`data-prism-github-actions`) and was unaffected. Agents are now instructed never to read credential files; run Maven with a scratch settings file and never open `~/.m2`. Cosmetic leftovers are (ai). Merged by hand with `--no-ff` into the session branch (98b42144), not with `wt-merge.sh`, which merges into `main`.

## 2026-10-07 — 0.5.0 wave 6: audit and log-shipping docs, entityType audited only when registered or shaped

Task 116 adds `docs/log-shipping.md` and about 180 lines to `docs/audit.md` covering record version 3, the JSON projection, the strict default id pattern, the per-source `correlation-header` override of the global outbound header, a `field-names` rename example (`transaction_id`), the three refusal codes task 113 added, `AUDIT_PROJECTION_FAILED` poisoning, Python 3.10 and the missing stdio MDC overload. Task 150, on the owner's decision D-150-A, makes the tool DENY paths audit `entityType` verbatim only when it is in the configured `dataprism.audit.entity-types` list; when the list is unset, only when it matches `[A-Z][A-Z0-9_]{0,63}` (with one INFO line at startup); otherwise the sentinel `<unregistered>`. Entries must match `[A-Za-z][A-Za-z0-9_-]{0,63}` or startup refuses with `INVALID_AUDIT_ENTITY_TYPE`. The audit format and record version are unchanged and the `@Bean` count stays at 55. The full reactor was about 1,350 tests with 0 failures, errors and skips, and `mkdocs --strict` is clean. This completes the planned 0.5.0 tasks.

**Cost:** 116 failed review once. The `FIELD_COUNT_MISMATCH` wording was wrong, because a short line that could be a torn write is `INTERRUPTED_WRITE_FRAGMENT` (exit 4), not a break (exit 2); the `TeeAuditSink` poisoning (a failed projection write refuses every call until restart) was undocumented; the Boot ECS rendering of dotted key-value names was asserted but is unverified, so the docs now say to check your logging layer; and the strict pattern, override and `transaction_id` example were missing. 150 failed review once: the stdio overload taking `AuditedEntityTypes` dropped the registry in the `oversight == null` branch, so a stdio server with `[CUSTOMER]` audited `ORDER` verbatim. Attempt 2 threaded it through, added a stdio test and a mutation proof, and the reviewer confirmed every factory now delivers or shapes it; check every overload when adding a constructor parameter. The shape fallback has a documented residual risk: an upper-case token such as `MURPHY` or `ACC123` passes, so docs recommend setting the list. Left for later: the `OperatorAudit`, `OversightOperatorController` and `ReidentificationService` entityType fields (ah); the stale audit.md text, which is a release-cut item; and wording follow-ups (ae) to (ag). The name of the test that failed under the stdio mutation was not recorded (ag). The task files are retired under `docs/plan/tasks/retired/` with their attempt records and decision D-150-A. Merged by hand with `--no-ff` into the session branch, not with `wt-merge.sh`, which merges into `main`.

## 2026-10-07 — 0.5.0 wave 5: correlation examples and MDC logging

Task 115 adds client snippets that send the correlation header (Python with mcp 2.3.0, TypeScript against SDK 1.32.1, curl with the `MCP-Protocol-Version` header) and log-shipping recipes for Filebeat, Elastic Agent and Logstash under `examples/`. Task 148 adds `dataprism.correlation.mdc-key` and a `CorrelationMdc` that puts only the validated id into the SLF4J MDC, opened at the tool handler and inside each `SourceFanOut` task and cleared in `finally`, with the MDC logback examples under `examples/log-shipping/mdc/`. It adds a replaceable `dataPrismCorrelationMdc` bean (REPLACEABLE, Guard.NONE) and the codes `INVALID_CORRELATION_MDC_KEY`, `CORRELATION_MDC_KEY_RESERVED` and `CORRELATION_MDC_KEY_WITHOUT_HEADER`. The full reactor was about 1,290 tests with 0 failures, errors and skips; `mkdocs --strict` is clean, and the examples' XML and YAML parse, py_compile and shellcheck pass.

**Cost:** 115 failed review once: the Logstash `json_lines` codec emitted nothing, untested recipes were unlabelled, and the per-unit-of-work note and the curl protocol-version header were missing. The reviewer also suspected contextvar staleness in the Python hook. Attempt 2 fixed the rest and disproved that with a local proof against mcp 2.3.0; the reviewer confirmed it in the SDK source (`ContextSendStream` copies the context per send, and `post_writer` runs the request in the sender's context), so do not re-raise it. 148 was blocked once because the new `@Bean` needed a `PrivacyExtensionPoints` row outside Owns; Owns was widened by amendment, and the reviewer confirmed REPLACEABLE is safe because `CorrelationMdc` is final with a private constructor and only the validated id reaches it. The 5f5f5df7 commit body calls a positive control "the mutation"; the wording is wrong and the commit was not rewritten (ab). Weak tests remain: `rejectedPutsNothing` asserts on text that can never be present (z) and `concurrentCallsDoNotCross` checks only marker events (aa). There is no stdio MDC overload (ac). Task 139's umbrella file was retired with the owner's approval since 141, 142 and 147 are done, and task 150 (audit only registered entity types) was filed, blocked on D-150-A. Merged by hand with `--no-ff` into the session branch, not with `wt-merge.sh`, which merges into `main`.

## 2026-10-07 — 0.5.0 wave 4: correlation wired into configuration, PII scans extended, platform documented

Task 113 binds inbound correlation headers and the JSON audit projection to configuration: the projection is built inside the existing `dataPrismHashChainedAuditSink` bean, with its close and purge registered through `registerDisposableBean` and a separate 24-hour `.ndjson` purge scheduler. It adds three refusal codes beyond its contract: `INVALID_CORRELATION_FORMAT`, `INVALID_AUDIT_FIELD_PRESET` and `AUDIT_JSON_DIRECTORY_SAME_AS_AUDIT` (also covering a json directory inside or containing `directory`). Task 114 extends the PII scans to the correlation id and the JSON projection, with three mutation proofs in its commit body. Task 147 documents the Spring Boot 4.1, Java 25 images and Java 21+ consumer platform in seven files, and the extending.md snippet resolves Boot 4.1.1, spring-web 7.0.9 and data-prism 0.4.1 from Central. The full reactor was about 1,228 tests after 114 and about 1,258 after 113, all with 0 failures, errors and skips; `mkdocs --strict` exits 0.

**Cost:** The projection lives in an existing bean because a new `@Bean` would need `PrivacyExtensionPoints`, which is outside 113's Owns; the lifecycle ordering was checked and is correct, but follow-up (t) should move it to its own classified bean. The projection's purge failure only logs (s). 113's test uses a stub orchestrator, so the real orchestrator carrying the id onto the ALLOW event is untested end to end (u). 114 left the key-value scan of `PiiLogScanTest` without a recorded mutation, and its log-line parser misparses `\b` markers when slf4j-simple prints pairs before the message, which task 148 must avoid by capturing pairs from a real mapped sink (x, y). The reviewer confirmed no tool argument reaches `externalCorrelationId`, but found the raw `entityType` argument written to audit on tool DENY paths; that predates 0.5.0 and is an owner question in `PLAN.md`. The 147 edits at `extending.md:102` and `:544-546` were in Owns because the task's line numbers predate 108 and 111. Merged by hand with `--no-ff` into the session branch, not with `wt-merge.sh`, which merges into `main`.

## 2026-10-07 — Task 149: test-suite port races removed

Test ports are now claimed through an OS file lock under `java.io.tmpdir/dataprism-test-ports` instead of probing a free port and releasing it, so two JVMs, or two tests in one JVM, no longer pick the same port. The loopback and wildcard probes run one after the other, and a port already claimed by this JVM is re-picked before any channel is opened. Only `src/test` changed. The tester passed the full reactor on macOS at 1223 tests, 0 failures, 0 errors, 0 skipped, and the reviewer approved after re-running its probe program in a Linux container and on macOS.

**Cost:** Attempt 1 (2c0d297f) failed review twice over. It held the loopback and wildcard probes at the same time, which Linux refuses on the second bind, so every claim would have failed on ubuntu CI. A re-pick of a claimed port also closed a second FileChannel, which released this JVM's own POSIX lock. Attempt 2 (dfc9160c) probes sequentially and checks the claimed set first. Proof: attempt 1 ran 5 sequential and 3 concurrent-pair full builds on macOS, all 1223/0/0/0. Attempt 2 ran one Linux container build at 1223/0/0/2 (the 2 skips are `AuditRetentionConfigurationTest` skipping as root, an environment effect), plus one macOS sequential run and one pair, all 1223/0/0/0. Acceptance item 11 is only partly met: the two end-to-end flakes and `ReidentificationConfigurationTest` are "cause unproven; mechanisms reproduced", so they are not fixed and follow-up (f) stays open. The dfc9160c commit body cites stale line numbers; the current `ServerSocket` hits are `FreePorts` 53/56, `ClusterConfigurationTest` 76/79 and `OperatorHarness` 458/463. The commits were not rewritten. The CI Linux run on push is still owed. Follow-ups o to r are in `PLAN.md`. Merged by hand with `--no-ff` into the session branch, not with `wt-merge.sh`.

## 2026-10-07 — Baseline after 0.5.0 wave 3, and the owner's pause
On merged head a2c6bdf7 the full `-Prelease -Dgpg.skip=true clean verify` passes across 20 of 20 modules with about 1,220 tests and no failures, `check-class-version.sh 65` exits 0 over the 19 jars, and actionlint is clean. The owner paused all work after wave 3; wave 4 (113, 114, 147) does not start until told.

**Cost:** The reactor is still at 0.4.1, so the baseline says nothing about the 0.5.0 version bump, which is a release-cut item. No flake recurred on this run, which does not clear follow-up (f). Task worktrees and branches were removed and the owner deleted the leftover build logs under the old `.worktrees/` directories.

## 2026-10-07 — 0.5.0 wave 3, part 2: task 144

CI now builds on a JDK 21 and 25 matrix, and the release and Central publishing workflows build on 25. A new `.github/scripts/check-class-version.sh` gates released jars on class-file major version 65 (Java 21), so consumers on 21 can load them. The tester ran the full `-Prelease` reactor (about 1138 tests) and the gate over 19 jars: 65 passes, 69 fails.

**Cost:** Attempt 1 failed review because the gate failed open on corrupt or truncated jars and on a missing `unzip`. Attempt 2 fails closed on a garbage jar, a truncated jar, a class without CAFEBABE and no `unzip` on PATH (exit 2), and passes a classless architecture jar. The acceptance item that a pushed PR runs green on both matrix legs plus container-smoke is owner-gated on a push and is recorded as a release-cut item, not done. A full-reactor run flaked once on `ReidentificationConfigurationTest.the_service_exists_when_enabled_and_the_tool_list_is_unchanged` and passed on rerun. Residual script defects (m) and the ungated `publish` build (n) are in `PLAN.md`. The tester's first fail-closed command was permission-denied for containing `rm -rf`, so the cases were rerun separately. Merged by hand with `--no-ff` into the session branch, not with `wt-merge.sh`.

## 2026-10-07 — 0.5.0 wave 3, part 1: tasks 110, 111, 112

Task 110 carries the validated external correlation id from the MCP tools through the orchestrator to the audit record and the sources, and a tool configured with an admission now requires a fingerprinter. Task 111 sends the id to configured REST sources as a header through an interceptor, with a per-source header overriding an optional global one, and refuses a blank global header with INVALID_CORRELATION_HEADER. Task 112 adds a structured JSON audit projection with ECS field mapping and routing hints; an externalCorrelationId maps to transaction_id. Each task's tester passed the full reactor (about 1160 to 1180 tests).

**Cost:** 110 and 111 each took two attempts. 110 failed review because the public canonical constructor accepted a null fingerprinter alongside a real admission, which defeats four-eyes approval binding; the constructor is private again and the public overloads use requireNonNull. 111 failed because `extending.md` said a source without a key sends nothing even with a global header, and because a blank global header was silently treated as unset. `mkdocs build --strict` was not run for 111, since mkdocs is not installed in that worktree, so its docs change is unbuilt. The 110 and 111 worktrees were merged by hand with `--no-ff` into the session branch, not with `wt-merge.sh`, which merges into main. A second flake, `ConfiguredJsonReidentificationEndToEndTest` ("Runtime Client failed to initialize"), passed on rerun. Follow-ups g to l are in `PLAN.md`.

## 2026-10-07 — 0.5.0 wave 2: tasks 109, 142, 146

Task 109 writes audit record version 3 with the external correlation id inside the hash, the id itself hashed. The verifier treats a field-count/version mismatch, and any over-count line, as a FIELD_COUNT_MISMATCH break. One `AnomalyType.isBreak()` predicate drives `hasBreak`, `hasStructuralAnomaly` and `AuditRetention.firstBadOffset`, and VERSION_REGRESSION is flagged. Task 142 adds five Spring Boot 4 guards (Jackson 2 converters, actuator JSON, the `spring.web.error.path` error mapping), each shown red by an uncommitted mutation. Task 146 proves the suite on JDK 25 and 21 in Linux containers (1080 tests each) and loads Mockito as a javaagent in data-prism-mcp. The merged head passed `mvn clean verify`, the release profile, `mkdocs build --strict` and `check_site.py`.

**Cost:** 109 took five attempts. The reviewers found, in order: unhashed field injection, where any version parsed 25 fields; a tampered line filed as a benign interrupted write; retention purging past VERSION_REGRESSION, which this task introduced; and over-count v3 lines treated as benign. Fix the classification in one predicate rather than per caller. 142's actuator guard runs on a test-only management port; production stays `access.default: none`, guarded by `ServerStartupTest`. Count correction from 146's tester: the wave-1 figure of "2170 tests" was double-counted (surefire and failsafe summed). The real suite is about 1080-1120 tests (1116 in 109's last reactor run). No "2170" survives in `PLAN.md` or `HISTORY.md` on this branch, so there was nothing to edit. Do not sum per-module lines; record surefire and failsafe separately. On the merged head the first `mvn clean verify` hit one `ConnectException` in `ReidentificationEndToEndTest` and passed on an unchanged rerun.

## 2026-10-07 — 0.5.0 wave 1: tasks 108, 141, 143, 145

Task 108 adds a validated external correlation id (`ExternalCorrelationId`, `CorrelationIdPolicy`, `InboundCorrelation`) and carries it on `DataRequest`. Task 141 moves the reactor to Spring Boot 4.1.1 on a single Jackson 2 classpath (jackson-databind 2.21.5, no tools.jackson, nimbus-jose-jwt 10.10, Hazelcast 5.7.0 in the jar). Task 143 builds and runs every Docker image on Java 25 LTS with a container smoke script in `docker/smoke/`, and task 145 makes Dependabot allow Java 25 images and block 26 and later. The full reactor and the release profile are green on the merged head.

**Cost:** 143 deleted the owner's local `ghcr.io/aindriub/data-prism-quickstart-*:latest` images in attempt 2, because the smoke reused the compose project and image names and teardown used `--rmi local`; attempt 3 uses unique image names and project, and an arm64 smoke passed on Java 25.0.4.1 with a 2-member cluster and 6 Unsafe warnings recorded. Do not tear down smoke runs with `--rmi local` semantics. 108 gained the owner's C4 amendment (the default hex branch needs an a-f letter; digit-only values are refused). 141's static reviewer could not run Maven, so its approval rested on the tester's runs. 145's live Dependabot proof of tag parsing is deferred to the release cut.

## 2026-10-07 — Task 130: clear the dependency backlog

The grouped Dependabot backlog is cleared. Maven moves to nimbus-jose-jwt 10.10, archunit 1.5.1 and maven-source-plugin 3.4.0. The workflows move to checkout v7, setup-java v6, upload-artifact v7, download-artifact v8 and docker/login-action v4. Pillow is 12.3.0, and the images it renders are pixel-identical. Dependabot now ignores Spring Boot majors (split out as task 139) and Java-image majors.

**Cost:** The publish workflows cannot be exercised from a branch, so the action bumps in them are untested until the next release. Steps to watch then: publish-central (checkout, setup-java with GPG, upload-artifact); publish-image (checkout, setup-java, login-action, 5 upload-artifacts, download-artifact v8 with digest checks); publish-mcp (checkout). The Spring Boot 4 bump (#114) was dropped from 130 as a migration, not a version bump, and the Java 21 image pin (D-130-B) was superseded the same day by the Java 25 decision.

## 2026-10-07 — Task 138: join.mode none refuses incoming joins

A `join.mode: none` member now starts standalone with every joiner disabled and runs under the internal cluster name `<cluster-name>-solo-<UUID>`, so it refuses incoming joins from both members and clients. The documentation now says that a plain Hazelcast client configured with the cluster name can read and write maps on a `tcp-ip` or `kubernetes` member, while a `none` member refuses it. Merged `mvn clean verify`, the release-profile build, mkdocs strict, `check_site`, `check_changelog` and `check_snippet_markers` pass.

**Cost:** A P2 review finding on PR #113: on 5.7.0 the old `none` (TCP-IP joiner, empty list, loopback) still accepted a second member with the same cluster name, and the red test reproduced it. Disabling outgoing discovery is not enough; the refusal comes from the unmatchable name. Probing 5.7.0 directly showed a client using the configured name is refused by a `none` member but accepted by a plain `tcp-ip` member, which then let it write to the oversight map, so the cluster name is a label and not a barrier. The tester ran the red test failing before the fix and 5 of 5 stable runs. A follow-up commit restored exact cluster-name assertions that the first fix had loosened.

## 2026-10-07 — Task 136: cut 0.4.1

The tree is at 0.4.1 with a CHANGELOG that lists the breaking `embedded` refusal, the Hazelcast 5.7.0 pin, publication targets and known limitations. The live Compose run formed a 2-member cluster, and the isolation claim was weakened to match what it showed. Merged `mvn clean verify` and `mvn -Prelease -Dgpg.skip=true clean verify` pass, `data-prism-server-0.4.1.jar` holds only `hazelcast-5.7.0.jar`, and mkdocs strict, `check_site`, `check_changelog`, `check_snippet_markers` and `docker compose config -q` pass.

**Cost:** Three attempts. Attempt 1 ran the live Compose stack on OrbStack: the cluster formed (`Members {size:2`), but a container on the default network only reached `172.28.57.11:5701` and `.12:5701` by routing across bridges, so 133's "cannot reach it" was false (D-0.4.1-E). Compose networks are not a security boundary; do not claim isolation from them. The claim now names only what was observed, since Docker Desktop and Linux Docker were not tested. Attempt 2 failed on two CHANGELOG wording defects and one flake: `OperatorSurfaceTest` asserted `doesNotContain("777")` on JSON that also holds a random approval UUID. Attempt 3 fixed the assertion (20 of 20 stable), added the read and write known limitations, and passed the reviewer on its third round. The lychee link check was not run locally.

## 2026-10-06 — Tasks 134, 135 and 137: multi-member test, multiple-instances docs, Hazelcast 5.7.0 pin

The server and starter now ship Hazelcast 5.7.0: the root pom pins it ahead of the Spring Boot BOM import, and `ServerPackagingIT` asserts the packaged jar holds only `hazelcast-5.7.0.jar`. `MultiMemberOperatorTest` runs real server members in one JVM and shows pause, approvals, shared read budget, rate limit and re-identification shared across them, refusals surviving the ungraceful loss of the member that owns the pause key, and `ClusterConfigurationRefusalIT` pins the startup refusals. `docs/multiple-instances.md` is new, and the configuration, eu-ai-act, architecture and reidentification docs now say what clustering does and does not share.

**Cost:** 137 was needed because 0.4.0 shipped 5.5.0 through Spring Boot's dependency management, so 134's tests first ran on 5.5.0 and the merged build was their first run on 5.7.0 (6 tests, 20 s, green; `mvn clean verify` and the release profile both pass). 134 took three attempts. Graceful `close()` migrates partitions, so the first member-loss test passed even with backup-count 0; it now finds the owner of the pause key, re-checks it just before `terminate()`, waits for `isClusterSafe()` on every member, and uses 180 s client timeouts because CI runners have 2 to 4 vCPUs. Do not stop members gracefully to test loss. 135 failed once on inaccurate refusal wording: a supplied `Config` has auto-detection and multicast forced off, and only `using(instance)` refuses them, leaving the running instance alive. RBAC is described in prose because `kubernetes.yaml` has no snippet markers yet.

## 2026-10-06 — Task 133: multi-instance Compose and Kubernetes examples

`docker/multi-instance/` now holds a two-member Compose example (`compose.yaml`, `compose.build.yaml`) and a Kubernetes manifest (DNS mode first, API mode commented with its own ServiceAccount and Role). The image exposes 5701, and `server.json` lists the cluster and operator variables. The Compose cluster network has a fixed subnet and `DATAPRISM_HAZELCAST_MEMBER_INTERFACE` pins Hazelcast to it, so the SECURITY comment's isolation claim holds.

**Cost:** Three attempts, all on the isolation claim. The first said the cluster network was isolated while both servers also sat on the `default` network and Hazelcast listened on every interface; the fix needed `member.interface` from 132 and `bind.any=false` from 131, so 133's claim is only true with both merged. `!override` needs Compose 2.24.4 or later (not 2.24.0), the subnet `172.28.57.0/24` can collide with a Docker or VPN network and every place it appears is listed, and a Linux host can usually route to container addresses even on internal networks. The Kubernetes NetworkPolicy also closes 8080 once it selects the pods, so the manifest says the deployer must add an ingress rule. The live Compose 2-member run was never done; it is an acceptance item of 136. Verified only by `compose config`, a YAML parse, `json.tool`, snippet markers and mkdocs.

## 2026-10-06 — Task 132: cluster properties and startup refusals

`dataprism.hazelcast.cluster-name`, `join.*` and `member.*` bind through `ClusterMembership`. An embedded topology with no cluster name or join mode refuses startup (D-0.4.1-B, a Breaking changelog entry; `join.mode: none` is the explicit single member). The `tls-*-reference` properties refuse with `HAZELCAST_TLS_UNSUPPORTED`, and application `PrivacyCluster` beans are validated, with settings beside one refused as `CLUSTER_SETTINGS_IGNORED`. Two cross-mode refusals exist: `members` with a non-tcp-ip mode, and `kubernetes.*` with a non-kubernetes mode. `ClusterScopeBudgetConfiguration` is deleted.

**Cost:** Attempt 1 decided "the framework's own cluster bean" by the bean name `dataPrismPrivacyCluster`, so an application bean under that name was wrongly refused or had its settings ignored; ownership now comes from the bean definition's factory origin (`ClusterBackedState`). Do not key on bean names. `join()` once fell back to `None` on an unrecognised mode, which is fail-open and now throws. The example-environment test passed even before the binding existed, so it now asserts the built `Config`. The cluster name is passed stripped, the same value that was validated. The full reactor was red between 131 and 132 by design, so the two merge together.

## 2026-10-06 — Task 131: explicit PrivacyCluster membership

`PrivacyCluster` takes an explicit, validated `ClusterMembership` (none, tcp-ip, kubernetes) and builds the Hazelcast `Config` from it. Auto-detection, multicast and phone-home are always off. It refuses the `dev` cluster name, TLS configuration, an enabled advanced network config, and an unsafe `using()` instance, before any member starts, with `PrivacyClusterRefusal`.

**Cost:** Attempt 1 hardened only `getNetworkConfig().getJoin()`; an enabled advanced network config keeps its own auto-detecting join and skips the TLS check, so `embedded(Config)` and `using()` now refuse it. With an interface given, `toConfig()` sets `hazelcast.socket.bind.any=false`; without one Hazelcast binds every interface, which 135 must document. `withInterface` on `None` refuses rather than being ignored. OSS 5.7.0 has no member TLS or authentication (D-0.4.1-A option B: refuse, never claim encryption). `FreePorts` retries only the probe, not the gap between probe and bind. The tester ran only the hazelcast module (84 tests).

## 2026-10-06 — Task 129: 0.4.0 release candidate cut

The branch is now the 0.4.0 release candidate: all 20 poms, `server.json`, the Dockerfile `ARG`, the `publish-image.yml` default and the docs' version literals say 0.4.0, and `CHANGELOG.md` has a dated `[0.4.0]` section carrying the behaviour changes (PHI release note from 94, `DENY:<code>`, audit v2, daily segments, retention floor, checkpoint refusal). `DataPrismMcpServer` reports its version from a Maven-filtered resource and falls back to `unknown`; a test compares it with `project.version`. Nothing is pushed, tagged or published; owner decision D-129(a) is Central (library modules), GHCR and MCP Registry.

**Cost:** It took three attempts, all on wording. Attempt 1 used "compliant" even in a denial and mis-stated daily segments as default rather than opt-in; attempt 2 got the pending cap wrong (per requester and kind) and a local-repository phrase. A `release`-profile build needed javadoc fixes first (recorded in the task notes), so run `mvn -Prelease -Dgpg.skip=true clean verify` before any release, not only plain verify. The merged head passed both builds, `mkdocs build --strict`, `check_site.py` and `check_changelog.py`. Merged by hand with `--no-ff`, not `wt-merge.sh`.

## 2026-10-06 — Task 127: re-identification index wired over the application value source

When re-identification is enabled, the application's `SyntheticValueSource` is wrapped so the reverse index is populated as synthetic values are issued, and operator re-identification now finds subjects in a running server. Wiring tests and a configured-JSON end-to-end test cover it, and the 0.4.0 task list is complete.
**Cost:** It took three attempts and three review rounds. The red-first check on d92b2c1 failed 2 of 5 wiring tests, and the configured-JSON test was confirmed to fail with the wrapper disabled. Review fixes were a metrics doc error, a test-harness system-property leak and a test name. Reverse-index write failures are swallowed and show only as `IDENTITY_CACHE_MISS` plus a WARN; the follow-ups (failure metric, embedded forward cache, uncapped wrapper memory) are in PLAN. Merged by hand into the planning branch, not via `wt-merge.sh`.

## 2026-10-06 — Task 106: EU AI Act support mapping

`docs/eu-ai-act.md` now maps, article by article (Arts. 9, 10, 12, 14, 26 and GDPR Art. 9), what Data Prism supports for a deployer, what it does not do, and what stays the deployer's job. It says "supports" throughout and never "compliant". `docs/architecture.md` records boundary 5 as mechanically enforced and carries two dated decisions, lifting the S10 deferral and reversing the v0.3.0 no-rotation choice. `audit.md`, `configuration.md` and `reidentification.md` were corrected to match 0.4.0 behaviour (daily segments, retention, checkpoints, operator port and codes).

**Cost:** It took four attempts, all on wording that outran the code. Attempt 1 claimed unclassified fields always refuse; that holds only for the bundled profiles, and a weaker `unclassified` (including `PASS_THROUGH_UNSAFE`) is possible only when the core library is assembled directly. Attempt 2 got the enum name wrong and said checkpoints need directory mode (`file-path` mode with `checkpoint.file-path` also writes them). Attempt 3 said nothing checkpoints without a location, but an application `AuditCheckpointSink` still gets BOOT and SHUTDOWN. Check every "always", "never" and "only" against the code before writing it. The task was merged by hand into the planning branch, not via `wt-merge.sh`, which targets `main`.

## 2026-10-06 — Task 105: operator surface served on a separate port

When `dataprism.operator.enabled=true`, a second connector in the same process listens on `dataprism.operator.port` with its own security filter chain requiring the operator audience and scope. It hosts pause/resume and the kill switch, approval listing and decisions, and re-identification request, approval and collection, all audited. The MCP endpoint is not served on that port and the operator endpoints are not served on the MCP port. Operator error responses are `{"code":...}` bodies only (`UNAUTHENTICATED`, `FORBIDDEN`, `NOT_FOUND`, `OPERATOR_ERROR`), and startup refuses with `INVALID_OPERATOR_ADDRESS`, `OPERATOR_AUDIENCE_SHARED` or `REIDENTIFICATION_MODULE_MISSING` when the setup is unsafe.
**Cost:** It took three attempts. Attempt 2's error-report valve sat on the shared host and changed MCP-port behaviour for malformed paths (`/a{b}`, `/mcp%2Fx`) to Tomcat's message, trace and server version; the fix is `showReport=false` and `showServerInfo=false` plus an MCP-port test matching the base's bare 400. The operator error advice was first global and caught MCP-port MVC exceptions; it is now limited to the operator controllers, so check any new advice for scope. The red-first check failed 5 of 30 `OperatorSurfaceTest` cases. Full-reactor `mvn clean verify` exited 0 on the merged head. Follow-ups are in PLAN, and `docs/configuration.md` and `docs/reidentification.md` gaps went into task 106.

## 2026-10-06 — Task 128: refusal codes validated before reaching the MCP client

Refusal codes from application-supplied scrubbers, validators and resolvers are validated before reaching the MCP client; a malformed code is shown as `INVALID_REFUSAL_CODE`, the same rule the audit uses (one shared `RefusalCodes` helper). The duplicated regex in `DefaultContextOrchestrator` and `ToolCalls` is gone.
**Cost:** The red test came first; a mutation check fails 5 of 6 `MalformedRefusalCodeTest` cases on the old code. The test adds Mockito and logback-classic as test-scope only in `data-prism-mcp`, with a single SLF4J provider on that classpath. The log assertion matches the throwable proxy's `toString` only, and `ToolCalls` still copies `approvalId` unchecked; both are PLAN follow-ups. Full-reactor `mvn clean verify` exited 0 after the merge.

## 2026-10-06 — Task 126: task 104's test reconciled with 123's DENY:<code> form

One assertion in `OversightConfigurationTest` (line 250) now expects `DENY:TOO_MANY_PENDING` instead of the bare `TOO_MANY_PENDING`, matching what task 123 made the audit record. The change is one line, exact equality, no production code.
**Cost:** 104 and 123 were each verified only against their shared base 2c32884, so each passed alone and the first merged build exited 1. A repo-wide grep found no other bare-code or plain-DENY `policyDecision` assertions. Test the merged result when parallel tasks change the same record vocabulary.

## 2026-10-06 — Task 123: refused calls are audited as DENY:<code> from the orchestrator and the MCP tools

Audit records for refused calls now carry the refusal code as `DENY:<code>`, from both the orchestrator and the MCP tools (e.g. `DENY:SCOPE_READ_BUDGET`, `DENY:REQUEST_FAILED`, `DENY:TOOL_NOT_PERMITTED`); malformed codes are recorded as `DENY:INVALID_REFUSAL_CODE`. 0.3.x records with a plain `DENY` or bare code still verify. Update any consumer matching the exact string `DENY`.
**Cost:** Attempt 1 failed review. Attempt 2 added a docs word, an MCP test and literal assertions; a mutation check fails 7 of 7 tests on the old code. The refusal-code regex is duplicated in `DefaultContextOrchestrator` and `ToolCalls`, and codes from application scrubbers still reach client text unvalidated; both are PLAN follow-ups. Approval-required calls still consume a rate-limit token, accepted and documented.

## 2026-10-06 — Task 104: oversight, re-identification and operator-surface configuration wired

Oversight, re-identification and operator-surface settings (`dataprism.oversight.*`, `dataprism.reidentification.*`, `dataprism.operator.*`) are bound and validated with stable refusal codes; the Spring-built MCP server always enforces tool admission; four-eyes for re-identification defaults to on; live pending approvals are capped at 5 per requester per kind.
**Cost:** `OversightConfigurationTest` (19) and `ReidentificationConfigurationTest` (11) cover it. A production-path audit found no path using `ToolAdmission.none()` or the old server overloads, but those remain public (PLAN follow-up). The cluster budget reaches `PrivacyCluster` through an `ObjectProvider`, so destroy order is unregistered. Its test clashed with 123 at merge (task 126).

## 2026-10-06 — Task 124: undeclared property names never reach the model

Undeclared property names are now replaced by numbered placeholders (`<undeclared-N>`, numbered alphabetically by raw key) under REDACT_AND_WARN, or dropped under DROP_AND_WARN, so payload keys no longer reach the model. PASS_THROUGH_UNSAFE still passes names through, and no validator scans names (0.4.x follow-up).

Release note: Undeclared property names are now replaced by numbered placeholders (`<undeclared-N>`, numbered alphabetically by raw key) under REDACT_AND_WARN, or dropped under DROP_AND_WARN, so payload keys no longer reach the model. PASS_THROUGH_UNSAFE still passes names through, and no validator scans names (0.4.x follow-up).

**Cost:** The first attempt failed review and a second was needed. The red tests were written first, and the mutation check at 34dbdc3 showed the raw key `zzResultKeyWv4@example.com` reaching the tool result, so the scan test is not vacuous on the result. The model can still infer the count of undeclared keys per object and their relative alphabetical order; the owner accepted this. Two weaknesses remain: `UndeclaredNameToolResultScanTest` plants no `AuditEvent`, so it does not prove the audit path, and the orchestrator's shallow merge collapses `<undeclared-1>` from two sources into one key, which understates the count.

## 2026-10-06 — Task 120: live pending approvals capped per requester

Each requester may now hold at most 5 live pending approvals (default), counted separately for tool-call and re-identification approvals. The cap is enforced atomically inside the approval store, in both `InMemoryApprovalStore` and `HazelcastApprovalStore`, and a request over the cap is refused with `TOO_MANY_PENDING` (HTTP 429), audited, and creates no approval.

Release note: Live pending approvals are capped per requester (default 5, counted separately for tool-call and re-identification approvals); over-cap requests are refused TOO_MANY_PENDING and audited.

**Cost:** The cap tests were written first and cannot compile before 120; the mutation check confirmed it. The 32 `ApprovalStoreContractTest` cases passed three extra times to look for flakiness. The owner accepted an Owns extension for the setup in `data-prism-mcp` `ToolAdmissionEnforcementTest`. Two weaknesses were left as follow-ups: the Hazelcast count scans every approval under the requester lock (O(n)), and the two-member contract test picks its port from `nanoTime` with auto-increment off and does not retry on collision, so a clash would fail it.

## 2026-10-06 — Task 125: integration tests derive the artifact version from the build

The server and quickstart integration tests now read the project version from a `project.version` system property that the failsafe configuration sets from `${project.version}`, and fail with a clear message if it is missing. No test source carries a literal version any more, so the next version bump cannot break them the same way.

**Cost:** The earlier claim that the build passed after the 0.4.0-SNAPSHOT bump (be8d769) was masked by stale 0.3.1 jars left in `target/`. A clean worktree failed. The merged head was verified with `mvn clean verify`, exit 0; always build from clean after a version bump. `requireVersion()` is duplicated in four ITs, left as a follow-up. `DataPrismMcpServer.serverInfo` still hardcodes `"0.3.1"`, and so do the Dockerfile `ARG VERSION` and the `publish-image.yml` default; the last two are release-time inputs.

## 2026-10-06 — Task 121: REFUSED wording corrected and every `policyDecision` form documented

`docs/tools.md` no longer says `REFUSED` is recorded for the path that caused a refusal; the key is a fixed placeholder. `docs/audit.md` has a `### policyDecision values` subsection with a table of every form (`ALLOW`, `DENY`, bare `<CODE>`, `ALLOW:<STAGE>`, `DENY:<code>`), the module that writes each, and the rule that a value is a denial unless it is `ALLOW` or starts with `ALLOW:`.

**Cost:** Docs only. The review sent it back twice on the `DENY` row: it first omitted that scrub dispositions and internal-error client text differ, then used a wrong internal-error example. Task 123 will change the orchestrator to `DENY:<code>` and must update this subsection.

## 2026-10-06 — Task 117: audit hash version 2 over an unambiguous, length-prefixed encoding

A version-2 audit record's hash body is now the concatenation of `<UTF-8 byte length>:<value>` for every field, with `~` for null and counted, sorted sets and dispositions, so no two distinct v2 records share a hash. Version 1 hashing is unchanged and the committed v1 chain still verifies. `hash-vectors.txt` pins one v1 and one v2 vector, the verifier's limitation text names the v2 fields, and `docs/audit.md` says v1 keeps the old joining.

**Cost:** Written red-first: the collision pairs (`a,b` against `a`,`b`, `|` in principal and client, null against `~`) fail on the old encoding. v2 had not been released, which is the only reason its hash could change. Follow-up: `AuditEventHashTest` has no non-ASCII pair, so byte length against char length is not pinned. Task 109 appends version 3 to this encoding.

## 2026-10-06 — Task 118: undeclared payload keys never leave on refusal and warning paths

A payload key that is not declared now renders as `<undeclared>` in refusal paths, `VALIDATION_FAILED` messages, MCP tool text, and warning logs. `RefusalPaths` collapses every bracketed array index to `[*]`, so digits from a key such as `email[07700900123]` cannot escape. Covered by failing-first tests in core, orchestration, MCP, the configured REST connector and the integration PII scans.

**Cost:** The first attempt accepted a bracketed digit run as an array index without checking it, so a key next to a declared scalar leaked; the fix is to never emit index digits. A declared-set check cannot tell scalar arrays apart because they record no `/*` pointer. Accepted Owns deviation: two assertions in `data-prism-connectors-rest` `ConfiguredJsonNestedCatalogueScrubbingTest`. Not done: raw undeclared keys in successful responses under permissive profiles (task 124), and `$.email[*]` for `email[0770...]` can mislead triage.

## 2026-10-06 — Task 103: audit directory, checkpoint and retention wired into configuration

`dataprism.audit.directory`, the checkpoint file and retention are now configurable. The auto-configuration builds the segmented sink, a periodic and shutdown checkpoint writer, and an `AuditMaintenance` purge. A purge integrity failure logs ERROR, increments one of four metrics, and sets the `auditIntegrity` health to DOWN while serving continues and nothing is deleted. Retention under six months refuses startup unless `dataprism.audit.retention-override` is set.

**Cost:** Failed review twice. First: a checkpoint inside the audit directory was accepted and could share today's segment; `directory` with a non-segmented sink failed with a raw `NoSuchBeanDefinitionException`; the liveness effect of `auditIntegrity` was undocumented. Second: on a case-insensitive filesystem a fresh deploy with a case-variant checkpoint path passed validation because the directory did not exist yet, so the check is repeated after the sink creates it, on real paths. Four metric names were accepted over one tagged metric. Accepted Owns extensions: `PrivacyExtensionPoints`, `AuditMaintenance`, the autoconfigure pom (optional `spring-boot-actuator`), core `Metric.java` and `PrivacyMetricsTest`, and `AuditIntegrityHealthTest`. Do not use the actuator health in probes; use the liveness group or the server's `/health`, or a tamper finding causes restart loops. Follow-ups: containment messages differ between validation and the bean re-check, and two `AuditSink` beans raise `NoUniqueBeanDefinitionException`.

## 2026-10-06 — Task 122: `ServerStartupTest` binds 127.0.0.1 to stop the `/health` 404 flake

`ServerStartupTest` now starts its server with `--server.address=127.0.0.1`
alongside `--server.port=0`, so the address the test calls is the address the
server binds. The intermittent `/health` 404 did not recur in 30 isolated and 30
concurrent runs by the implementer, nor in 10 more by the tester.

**Cost:** The cause is unproven. What was reproduced is the mechanism: on macOS a
socket bound to 127.0.0.1 shadows a wildcard bind on the same port, so a request
to `127.0.0.1:<port>` can be answered by another process that holds that address.
That fits a 404 from a foreign server, but nobody observed the foreign process
during a real failure, so a recurrence would reopen this. The comment at
`ServerStartupTest.java:224-225` says a port collision makes startup fail; with
port 0 a held 127.0.0.1 port is simply never assigned, so the comment is wrong
and is a PLAN follow-up.

## 2026-10-06 — Task 119: `InMemoryApprovalStore` matches `HazelcastApprovalStore` under one contract test

`InMemoryApprovalStore` now refuses a non-`PENDING` create, a duplicate id in any
status and a null approver, as the Hazelcast store already did. `ApprovalStoreContractTest`
in `data-prism-hazelcast` runs 18 cases against both stores, and the
`HazelcastApprovalStore.java:55` comment now states that the bare-id lock key is
safe only while ids contain no NUL, the `ScopeKeys` separator.

**Cost:** There is no test-jar in this build, so the contract test lives in the
hazelcast module, which already depends on core, rather than next to the
in-memory store. Mutation check: against the old in-memory store 4 of the 18
cases fail, which is the evidence the test pins the gap. Do not move the
in-memory store to a looser rule to make a single-instance deployment easier;
`ToolAdmission.none()` uses it.

## 2026-10-06 — Task 101: MCP tools enforce admission and return correlationId

Both MCP tools now call `ToolAdmission` after scope resolution and before the
orchestrator, so a paused, rate-limited or approval-gated call is refused and
audited with its code and never reaches a source. An approval is bound by an
HMAC over entity type, subject, sources, purpose, privacy profile, client id and
the sorted capability set; case id is bound through the scope. Every tool result,
success or audited refusal, carries `_meta["io.github.aindriub.dataprism/correlationId"]`.
Orchestrator refusals now surface as `AuditedRefusalException`, a
`PrivacyRefusedException` subclass with code `REQUEST_FAILED` that carries the
audit event's correlation id. Merged by hand onto the planning branch, not `main`.

**Cost:** Four attempts. Attempt 1 bound approvals to entity type and subject
only, so an approval granted under one purpose, profile or client could be used
under another; the same class of defect as task 100. Attempt 2 added those three
but missed capabilities, which come from token roles and change the output
(`EXPOSE_SOURCE_NAMES` returns real source names). Attempt 3 was a false javadoc
about case id, which `ScopeResolver` does fold into the scope. Orchestrator
refusals had no correlation id because `DefaultContextOrchestrator` wrote the
DENY event and then threw an exception that carried none; fixing that needed the
Owns list extended to the orchestrator and a new exception type, and it is a
`CHANGELOG.md` line because starters that map `PrivacyRefusedException` to 403
should now check `code()`. The first full-reactor run failed with
`ClassNotFoundException` in `data-prism-server`, most likely another Maven build
clobbering classes in the shared tree; the rerun passed, and so did the merged
branch. Do not run two reactor builds against one local repository. Production
wiring still uses the `none()` admission overload; task 104 changes that.

## 2026-10-06 — Task 102: segmented audit sink and retention purge with anchors

A new `SegmentedFileAuditSink` writes one hash-chained file per UTC day, named
`audit-YYYY-MM-DD.log`, and `AuditRetention` purges whole expired segments after
writing a `RETENTION_ANCHOR` checkpoint for each writer's last record in them.
The verifier has a directory mode, accepts a chain that starts right after an
anchor, and reports `RETENTION_ANCHOR_REJECTED` for an anchor that does not
check out. A retention below six months refuses with `AUDIT_RETENTION_BELOW_MINIMUM`
unless the explicit override is passed (D5). `FileAuditSink` is unchanged. Merged
by hand onto the planning branch, not `main`.

**Cost:** Four attempts, each closing a way to launder or erase a deletion. The
first anchor carried only sequence and hash, so deleting the last days' segments
and appending an anchor made the verifier report intact; anchors now carry the
purged segment's date. A forged date (`2020-01-01`) defeated that, so the
verifier rejects an anchor when the same writer has a BOOT, PERIODIC or SHUTDOWN
checkpoint at an earlier sequence recorded after the anchor's date, and requires
the first surviving record to be dated no earlier than the anchor. That is not
complete: whoever can append to the checkpoint file can still disguise a recent
deletion if the writer has no later head checkpoint, which is why custody must be
separate and why task 103 schedules periodic checkpoints. A day-based period such as `P181D` passed the six-month floor although a six-month
window can span 184 days; the constructor now refuses any period that can be
shorter, and `purge()` re-checks the cutoff at run time. A clock step-back could put
a reused writer's record in an earlier-dated file, so the segment date is
monotonic per sink instance; across a restart the verifier reports a break, which
fails loud. The purge itself erased evidence of a hand-deleted segment, because
it verified leniently from the start; each writer's first expiring record must now
start at genesis or follow an earlier anchor exactly. Segment files were first
`.jsonl`, renamed `.log` by owner decision because the content is not JSON.

## 2026-10-06 — Task 100: `data-prism-reidentification` module

A new module, `data-prism-reidentification`, resolves a synthetic subject id back
to a source subject through `ReidentificationService`. Every request, approval,
rejection and collection is audited with purpose and case id. Four-eyes approval
is optional in the library (`ReidentificationPolicy.fourEyes`), requires a
distinct approver, and binds each approval to the requester, scope, tool and a
fingerprint that includes purpose and case. An ArchUnit rule confines
`ScopeIdentityIndex.subjectFor` to the reidentification package, and
`docs/reidentification.md` documents the module. Merged onto the planning
branch, not `main`.

**Cost:** Attempt 1 consumed approvals by binding rather than by id, so with two
approvals for the same synthetic, `collect(B)` consumed A while auditing B, and a
second `collect(B)` succeeded. Its fingerprint also omitted purpose and case id,
so a request for a different purpose returned the pending approval and audited
the new purpose against an approval nobody saw. The audit write after an approve
or open could fail and leave an unaudited usable approval, and the ArchUnit rule
missed method references. Attempt 2 checks the id, status and binding before
consuming, refuses unless the consumed id matches, undoes the store change when
the audit write fails, re-checks `REQUEST` on collect, and uses an access-target
rule. Identical-request dedup was dropped to make consume-by-binding
unambiguous; do not restore it without a per-requester cap, since requesters can
now flood approvers. Undoing an unaudited approve is done by consuming it,
because core `ApprovalStore` has no revoke. `ServerStartupTest` flaked once with
a 404 on the first full run.

## 2026-10-06 — Task 96: orchestrator audits field dispositions, exposes correlationId

Every ALLOW and DENY event the orchestrator writes now carries per-field
dispositions keyed `<source>:<pointer>`, joined from task 93's scrubbing
outcomes to task 92's audit record. `ContextResponse` gains a non-serialised
`correlationId` equal to the one in the audit event, and `ContextRequest` gains
`approvalId` and `approverId` (empty when absent), copied into the audit entry;
task 101 will populate them. A refusal records a fixed `REFUSED` key, never a
path. Merged onto the planning branch, not `main`; full reactor `mvn verify`
exited 0 after the merge. The same day, owner decision D1 lifted the deferral of
the re-identification operator surface, and D8 was answered in part (four-eyes
defaults ON); both are in `docs/architecture.md`.

**Cost:** Attempt 1 keyed the DENY disposition on the exception path verbatim.
Those paths are built from payload keys (unknown field, unclassified structure,
validation of the merged tree), so a source returning an email address as a key
put it in the audit file, the leak task 93 had closed for ALLOW. Attempt 2 uses
fixed keys, `<source>:<refused>` or `merged:<refused>`, and
`denyDoesNotRecordPayloadKeys` fails against attempt 1. Do not derive any audit
key from the exception path. The fixed keys are coarse: budget exhaustion and
`NO_SOURCE_DATA` also get `merged:<refused>`, which reads like a validation
failure (a follow-up in PLAN.md).

## 2026-10-06 — Task 97: external audit checkpoints, verifier exit 5

The audit recorder can now write `(instanceId, sequence, headHash)` checkpoints
to a second sink, `AuditCheckpointSink`, with `FileAuditCheckpointSink` as the
fsync-per-line file implementation. It writes `BOOT` at construction, `PERIODIC`
on `checkpoint()` and `SHUTDOWN` on `close()`. Given `--checkpoints <file>`, the
verifier exits 5 for a chain truncated before a checkpoint or a boot with
checkpointed records and none surviving, cases that previously exited 0. Without
the flag nothing changes. Merged onto the planning branch, not `main`; full
reactor `mvn verify` exited 0 after the merge.

D7 is implemented as planned and awaits owner confirmation: while a checkpoint
write has failed, every `record(...)` throws `AuditCheckpointUnavailableException`
and the chain head does not advance, until a later `checkpoint()` succeeds. If
the owner chooses otherwise, that is a change in `AuditRecorder` only.

**Cost:** Checkpoint lines were first parsed with an `ObjectMapper`; the reviewer
had it replaced with the streaming parser in `AuditCheckpoint`, so do not go
back. Detection has two limits that the docs state and the verifier repeats:
records written after the last checkpoint can be deleted undetected, and a whole
boot is caught only if it checkpointed past sequence 0. Checkpoints help only
when whoever edits the audit file cannot edit the checkpoint file. Scheduling
and configuration are task 103, not here.

## 2026-10-06 — Task 99: Hazelcast-backed oversight state, failing closed

The Hazelcast module now implements task 95's three SPIs over the embedded
member: `HazelcastOversightState`, `HazelcastApprovalStore` and
`HazelcastCallerRateLimiter`, on three new maps declared in `PrivacyCluster`. A
pause set on one member is seen by the others, `consumeApproved` and
`tryAcquire` are atomic across members, and with the instance shut down every
method throws rather than returning a default. `endScope` also purges the new
maps' scope-prefixed keys. Merged onto the planning branch, not `main`; full
reactor `mvn verify` exited 0 after the merge.

**Cost:** Attempt 1 was rejected because the duplicate-id check scanned for the
bare id and then `putIfAbsent` on `scope NUL id` keys, so the same id created
concurrently in two scopes passed both checks and `find`/`approve` resolved to
whichever key came first, letting one request's approval admit another. Attempt
2 claims the bare id atomically and makes lookup refuse with `UNKNOWN_APPROVAL`
when an id matches more than one key. Also fixed: `CALLER_RATE_MAP` used LRU
eviction, so an evicted counter reset a caller's window (now `EvictionPolicy.NONE`,
bounded by the two-window TTL); the boundary-test fixture contained the subject
id; and `snapshot()` classified by a `tool:` prefix, misreporting a scope id that
began with `tool:`. Do not classify keys by prefix before checking the NUL
separator, and do not scan-then-put for uniqueness across differently keyed
entries. Mutation check confirmed the race, ambiguous-id and `tool:`-scope tests
fail against the attempt-1 store.

## 2026-10-06 — Tasks 92, 93, 94, 98: dispositions, special categories and tool admission (EU AI Act wave 1 completed)

The audit record now has a version-2 shape with per-field `fieldDispositions`
(path to action, never a value), `approvalId`, `approverId` and a
`recordVersion`; version-1 files still verify and hash over the original 19
fields (92). The scrubbing engines return a `dispositions` map, recording an
undeclared property as `<parent>/<undeclared>` so payload keys never reach it
(93). `DataClassification` gains seven GDPR Art. 9 categories, all `REMOVE` by
default, and no profile can expose a special category (94). Security gains
`ToolAdmission`, `AdmissionDecision` and `OversightPolicy`: ordered pause,
rate-limit and approval checks with stable refusal codes, and
`OVERSIGHT_UNAVAILABLE` on any backing-state error (98). Nothing calls
`ToolAdmission` or writes dispositions yet; tasks 96 and 101 do. Merged by hand
onto the planning branch, not `main`; full 19-module `mvn verify` passed on each
branch.

**Release note (94):** a profile with a PHI rule weaker than `REDACT` now
refuses to start with `SPECIAL_CATEGORY_EXPOSED`, and a Java-built profile with
no PHI rule now resolves PHI to `REMOVE`. No shipped configuration is affected.

**Cost:** 93 first built disposition keys from the payload's own field names, so
a permissive `unclassified` profile would have written an email-shaped key into
the audit record; the fix is the `<undeclared>` placeholder and a test where the
value is a payload key. 94 failed once on a docs word ("compliant") that the
task forbids, even though the sentence denied it; say "supports" and nothing
else. 98 consumes a rate-limit token before an approval-required refusal, which
may be unintended and is noted in tasks 101 and 104. Task 99 failed review and
is being retried.

## 2026-10-06 — Task 95: oversight SPIs in core (EU AI Act wave 1, first task to land)

Core now has a `oversight` package with three SPIs and in-memory implementations:
`OversightState` (global, per-tool and per-scope pause flags, with a snapshot),
`ApprovalStore` (pending and decided approval requests, including
`Kind.REIDENTIFICATION`) and `CallerRateLimiter` (per-caller counters, clock
injected). Any `RuntimeException` from an implementation means unavailable and
callers fail closed. Nothing consumes them yet; tool admission (98), the
Hazelcast stores (99), re-identification (100) and the operator surface (105)
build on them. Merged onto the planning branch `claude/data-prism-eu-compliance-04cf83`,
not `main`; tester PASS on a full 19-module `mvn verify`, reviewer APPROVE.

**Cost:** the reviewer's two suggestions were not applied here and now live in
task 99's file: `ApprovalStore.create` accepts any status and a duplicate id,
and `approve` accepts a null approver. Tasks 92, 93 and 94 of the same wave did
not pass (92 tester FAIL, 93 and 94 reviewer CHANGES) and stay open on their
branches with attempt notes in their task files.

## 2026-09-24 — 0.3.1 release completed; mcp-publisher pinned; Glama claimed; awesome-mcp-servers PR open

The 0.3.1 post-merge release checklist closed: tag `v0.3.1` sits on the #105
merge commit, the GitHub Release is live, `publish-image` published
`ghcr.io/aindriub/data-prism-server:0.3.1` and the four
`data-prism-quickstart-*:0.3.1` images (all confirmed pullable), and
`publish-mcp` published 0.3.1 to the MCP Registry, now listed as latest with
the new description and `websiteUrl` `https://aindriub.github.io/data-prism/`.
`publish-central` was not dispatched, by decision; Maven Central stays at
0.3.0. Separately, `publish-mcp.yml`'s "unpinned mcp-publisher" follow-up
closed on branch `pin-mcp-publisher` (commit `0e2fe46`): both jobs now
download the pinned `mcp-publisher` 1.8.1 `linux_amd64` tarball and verify it
against the SHA-256 from that release's own `registry_1.8.1_checksums.txt`
before running it; bumping the version means changing
`MCP_PUBLISHER_VERSION` and `MCP_PUBLISHER_SHA256` together. `glama.json`
(PR #106) let the owner claim the Glama listing with Admin access. The
`docs/plan/outreach/awesome-mcp-servers.md` draft was posted as
[PR #15059](https://github.com/punkpeye/awesome-mcp-servers/pull/15059) from
the `AindriuB` fork, in Security, carrying ☕ 🏠 ☁️ (the draft under-scoped
this to ☕ 🏠 before posting; corrected in the draft); the list's
check-submission CI passed and its Glama badge bot commented; it now awaits
the maintainers. Still open: the mcpservers.org free-form submission
(owner), the awesome-java submission (draft ready), the launch post draft,
the first monthly assistant check, and the next `snapshot.sh` run, due by
2026-10-08.

**Cost:** none of this needed new design; it was verification and one small
CI hardening. The only thing worth flagging for later: the
awesome-mcp-servers scope emoji was drafted as ☕ 🏠 only, on the reasoning
that Data Prism is purely local software — but the REST connector reaches a
deployment's own remote APIs over the network, which the list's own legend
counts as ☁️ too. The submitted entry corrected this to ☕ 🏠 ☁️; any future
outreach draft describing Data Prism's scope should default to both.

## 2026-09-24 — Task 91: 0.3.1 cut for GHCR and the MCP Registry, Maven Central held at 0.3.0

Merged into local `release-0.3.1` (not `main`, not pushed). 0.3.1 is a
partial release by owner decision: GHCR and the MCP Registry only, with
Maven Central staying at 0.3.0. The version bump touches 19 poms,
`server.json` (`.version` and `.packages[0].identifier`, exactly two changed
lines), the Dockerfile `ARG VERSION`, the `publish-image.yml` dispatch
default, both `serverInfo("data-prism", ...)` literals, the IT jar-name
literals, local build paths and `QUICKSTART_IMAGE_TAG` in README and
docs/quickstart.md. Every other `0.3.0` string in the tree was individually
classified as either a Maven Central coordinate a reader would copy (left at
0.3.0) or a historical, past-tense transcript of a run made against 0.3.0
jars (left at 0.3.0, with "(recorded against 0.3.0)" added where a reader
could otherwise misread it as current). `docs/protect-your-own-api.md` and
`docs/extending.md` now say plainly that `data-prism-server` is never
published to Central at any version (`skipPublishing`) and that the
distribution comes from a source build, a GitHub Release or the GHCR image;
`data-prism-connectors-rest`'s Central artifact is unchanged since v0.3.0.
`CHANGELOG.md`'s `[0.3.1] - 2026-09-24` entry carries, verbatim, "Not
published to Maven Central; the Maven artifacts remain at 0.3.0." The tester
(attempt 1) passed the full reactor `mvn verify` (655 tests), the docs
build, lychee, actionlint, `mcp-publisher 1.8.1 validate`, and a local replay
of the publish-mcp and publish-image guards. The reviewer's attempt-1 CHANGES
were all consequences of the no-Central decision, fixed in attempt 2; a final
review approved everything except one CHANGELOG bullet's file scope, fixed
directly in `0afe325` and checked by the main session before merge.

**Cost:** a partial release (build output ships, Central coordinates do not)
turns a version bump from a single find-and-replace into a three-way
classification: build output, Central coordinates, and historical
transcripts. The first attempt got this wrong in both directions — it bumped
a Central-pinned coordinate (`docs/extending.md`) that should have stayed at
0.3.0, and it bumped several past-tense "this was compiled/executed, not
transcribed" records, which would have claimed test runs against 0.3.1 jars
that never happened. Do not re-run those transcripts to regenerate them
either — that's out of scope; mark them "(recorded against 0.3.0)" instead.
Second, CHANGELOG bullets are not safe to draft from memory of what a wave
did — the first drafts presented an unreleased documentation draft as a
correction to shipped behaviour, and overstated which files a description
change actually touched. Every bullet needs tracing per file against `git
show v<prev-tag>:<file>`, not against the task's own narrative of itself.

## 2026-09-24 — Site polish merged to main (PR #101); Search Console, Bing, About and first traffic snapshot done

`site-polish` (tasks 85-90) merged to `main` via PR #101 on 2026-09-24; the
site redeployed. The owner also closed out the remaining discoverability
owner-actions: `gh repo edit` set the About description to the corrected D
("...refuses anything unclassified..."), the homepage to
`https://aindriub.github.io/data-prism/`, and 17 topics (the original 6 plus
the 11 the discoverability spec named); a custom social preview image is set;
Google Search Console has `https://aindriub.github.io/data-prism/` verified
as a URL-prefix property, using the meta tag PR #103 added
(`docs-site/overrides/main.html`, home page only), with `sitemap.xml`
submitted; Bing Webmaster Tools was imported from Search Console. All
verified with `gh repo view` and curl. The first scheduled traffic snapshot
was taken on 2026-09-24
(`docs/plan/discoverability/snapshots/2026-09-24.json`); the next is due by
2026-10-08, within the 14-day window.

Snapshot figures, both covering GitHub's trailing 14-day window, compared
with the 2026-09-23 baseline: views 318 → 337, uniques 9 → 10; clones
1358 → 1623, uniques 346 → 384; stars 1, forks 0, watchers 0; referrers from
github.com 184 → 126.

**Cost:** Clone counts include CI and automated fetches, so unique visitors
are the better signal to track; docs-site traffic shows up in Search Console
and Bing, not in these repo numbers, so don't read the repo snapshot as the
whole picture. Still open: the listings (the `awesome-mcp-servers` PR with
☕ 🏠 ☁️, claiming the Glama listing, the mcpservers.org form), a 0.3.1
release so the MCP Registry picks up the tagline and `websiteUrl`, the first
monthly 15-question assistant check, and the small site follow-ups already
listed in `PLAN.md` (task 86's hover-contrast gap, `check_contrast.py` not
catching unparsed selectors, the card `:hover` accent-border regression).

## 2026-09-24 — Task 90: the custom identity-resolver tutorial, and the site-polish plan is done

Replaced the third and last developer-guide stub with tutorial 2, "write a
custom identity resolver," backed by a tested example `MappedIdentityResolver`
in `data-prism-quickstart-extension` (`ExampleIdentityMapping`,
`ExampleIdentityResolverConfiguration` for ordinary scanned apps, and an
`ExampleOrderedIdentityResolverAutoConfiguration` deliberately not registered
in `AutoConfiguration.imports`, so it stays inert in the shipped jar; tests:
`MappedIdentityResolverTest` (5), `IdentityResolverOverrideTest` (2),
`IdentityResolverOrderingTest` (2)). The tutorial states, and the tests prove:
the caller's `subjectId` is the canonical id; only `expand` runs at runtime
today, `resolve` has no production caller; pass-through behaviour; the
canonical id also keys the per-scope pseudonym, fingerprint and read budget;
an unknown id gives `refused: NO_SOURCE_DATA at <entityType>`, not an empty
answer; and registration is a plain `@Configuration` for scanned apps, or for
`-Dloader.path` an `@AutoConfiguration` ordered before whichever
auto-configuration supplies the `@ConditionalOnMissingBean` default, with
`beforeName` as the general option. Diagram 6 (extension points) is now
embedded in the developer-guide overview, and `write-an-adapter.md`'s
`IdentityResolver` sentence (flagged by task 89) is corrected. With 90 closed,
no stub page remains under `docs/developer-guide/` and
`DP_REQUIRE_NO_STUBS=true` passes, so `site-polish` (tasks 85-90, all done) is
ready for the owner-approved push and a pull request into `main`; nothing has
been pushed yet.

**Cost:** Four attempts. Tutorial prose about runtime behaviour has to be
traced call by call, not inferred from the SPI's Javadoc: the first draft
called `resolve` the runtime path when nothing calls it, and called an
unknown id's result an "empty answer" when it is a refusal. Registration
guidance needs a test in both directions (ordered wins; unordered fails with
two beans) — writing that test showed the first guidance only held for the
quickstart's own auto-configuration order, not in general. The final round
was bounded to four listed items, as task 85 did, which is what kept a
docs-accuracy review from running indefinitely. Left for later, not blocking:
`IdentityResolverOrderingTest`'s Javadoc omits `@AutoConfigureOrder`, and
`docs/developer-guide/index.md:57`'s "where that check is skipped" doesn't
name the adapter check it means.

## 2026-09-24 — Corrects canonical description D's "redacts or refuses" to "refuses"

Description D ("Data Prism is an open-source privacy layer... It
pseudonymises personal data per privacy scope, redacts or refuses anything
unclassified, and can keep a hash-chained audit trail.") said unclassified
data is redacted *or* refused, but both shipped profiles (`DEFAULT`,
`STRICT`) set `unclassified: FAIL_REQUEST` only — refusal, never redaction,
for an unclassified field. D now reads "...refuses anything unclassified,
and can keep..." wherever it appeared: `README.md`, `pom.xml`,
`CITATION.cff`, the mkdocs `site_description` (hence `llms.txt`),
`.github/workflows/pages.yml`'s D assertion, the discoverability spec's own
D definition (which also gained a dated correction note), and the four
`docs/plan/outreach/*.md` drafts carrying D or a close paraphrase. The two
use-case pages with the related "redacted or the call is refused outright"
phrasing (`docs/use-cases/gdpr-data-minimisation-mcp.md`,
`docs/use-cases/pseudonymise-customer-data-spring-boot.md`) now say the call
is refused outright, with no redaction option, matching the same fact.
Left alone: classified-field wording (a sensitive field genuinely is
redacted per its classification — that's unchanged and correct), the home
page's tagline T (doesn't contain the phrase), `server.json` and the OCI
image `LABEL org.opencontainers.image.description`/`io.modelcontextprotocol.
server.name` (neither contains D, so out of scope and untouched), and the
GitHub repo "About" text, which is an owner action via `gh repo edit`.
**Cost:** none — a wording-only fix across near-identical copies of one
sentence; the strict `mkdocs build` and all `docs-site/hooks/check_*.py`
pass, and `site/llms.txt` was checked by hand to contain the corrected D
verbatim (the `pages.yml` CI assertion that also checks this only runs in
GitHub Actions).

## 2026-09-24 — Corrects the released 0.3.0 `AuditChainVerifier` CHANGELOG wording

`CHANGELOG.md`'s 0.3.0 "Added" and "Not changed" bullets said an edit or
deletion inside one writer's chain is "caught even on that chain's own last
record", attaching the tail guarantee to deletion as well as edits. Per
`docs/audit.md`'s "What this does and does not prove", only edits are caught
anywhere including the last record; a deletion is caught only when a later
record follows it, and both bullets now say so. `[Unreleased]` gained a
`### Changed` note recording the correction (so the changelog page renders it
open first, summary line "[Unreleased] · 1 changed"). A repo-wide grep for
"edit or deletion", "last record" and "tamper" found no other CHANGELOG
occurrence, and no identical overclaim copied into `README.md`, `docs/faq.md`
or `docs/index.md` — those already state the edit/deletion asymmetry
correctly or don't mention "last record" at all.
**Cost:** none — a wording-only fix; the strict `mkdocs build` and all
`docs-site/hooks/check_*.py` (including `check_changelog.py`) pass unchanged.

## 2026-09-24 — Corrects `docs/tools.md:120`'s "unclassified values dropped" claim

`get_entity_context`'s response table now says the `entity` field's real
values are pseudonymised, sensitive values redacted or removed per their
classification, and that under the shipped profiles an unclassified field
refuses the whole response rather than being dropped — matching
`docs/configuration.md`'s existing wording for the same fact. A repo-wide
grep for the same claim found no other occurrence to fix.
**Cost:** none — a one-line correction, traced through
`PrivacyProfiles`/`ProfilePrivacyPolicyResolver`/`privacy-profiles-default.yaml`
to confirm `DROP_AND_WARN` exists in code but neither bundled profile
(`DEFAULT`, `STRICT`) selects it, and no `dataprism.*` property loads a
custom profile file, so it is not reachable today. Left open (already
tracked in `PLAN.md` "Found on task 81"): `README.md:12` and
`docs/use-cases/gdpr-data-minimisation-mcp.md:25`'s "redacted or refused"
wording, which is a different inaccuracy on the same topic and out of this
fix's scope.

## 2026-09-24 — Task 88: draw five concept diagrams and embed each in context

`docs-site/diagrams/*.mmd` holds five Mermaid sources (system overview, one
`get_entity_context` call, how a pseudonym is made, fail-closed field
decisions, the audit chain), rendered by `render.sh` to committed SVGs in
`docs/assets/diagrams/` via a digest-pinned `minlag/mermaid-cli`, run
`--network none` as the caller's uid; output is byte-stable across runs, and
each SVG carries padding plus a thin border so it reads as a framed panel on
dark pages. Each diagram is embedded insert-only in the page that already
covers it — one intro sentence and a linked image that opens full size — in
`docs/architecture.md` (system overview), `docs/tools.md` (the
`get_entity_context` call, and pseudonym generation at "Scope isolation"),
`docs/configuration.md` (fail-closed decisions), and `docs/audit.md` (the
audit chain); diagrams 2-4 add a "Select the diagram to open it full size."
caption. New `docs-site/hooks/check_diagrams.py` enforces `.mmd`/`.svg`
pairing, that every SVG is referenced by a built page, non-empty alt text,
and no off-w3.org URL/script/`@import` in any SVG. `docs-site/diagrams/README.md`
carries a trace table mapping every node and edge to a code or doc line.

**Cost:** Two attempts. Attempt 1 passed the tester on legibility grounds
undetected until screenshots: both `flowchart LR` diagrams (system overview,
audit chain) are wide enough that Material's ~688px content column shrank
them to single-digit-pixel text — no automated check catches this, only
looking at the rendered page did. The reviewer separately caught diagram 5
overclaiming what the audit chain detects (attributing "including the last
record" to deletions as well as edits, contradicting `docs/audit.md`'s own
"What this does and does not prove"), a hard white SVG background reading as
a bare strip on the dark theme, and an incomplete line-shift list. Attempt 2
redrew both wide diagrams top-to-bottom, corrected diagram 5's wording and
alt text to audit.md's own phrasing, added SVG padding and a border, and
re-verified byte-stable re-rendering plus a full screenshot pass in light
and dark at 1280px. Two lessons worth keeping: wide `flowchart LR` layouts
are illegible in a narrow docs column — draw top-to-bottom and always link
to the full-size SVG; and legibility has to be checked by screenshot, since
no structural check (mmd validity, SVG well-formedness, trace-table
completeness) catches a diagram that renders correctly but unreadably small.
PASS + APPROVE on attempt 2 (a focused review checked the attempt-2 diff at
95e9fd7, and the main session checked 2abe300's two `audit.md` citations
directly), merged onto local `site-polish` (not `main`). Line-shift note for
future citations: `docs/architecture.md`'s embed grows the file, so two
already-retired task files' historical citations now point short —
`docs/architecture.md:106-155` (retired task 12) now ends at 159, and
`:135-141` (retired task 13) has its old 136-141 now at 140-145;
`docs/plan/HISTORY.md`'s own `architecture.md:156-159` citation (already
stale before this task) is now shifted a further 4 lines. None of these were
edited — retired task files and past HISTORY.md entries are left as written.
No live `docs/plan/PLAN.md` citation shifted. Left unblocked, not done here:
`docs/tools.md:120` still says "unclassified values dropped" though the
shipped profiles use `FAIL_REQUEST`; this task's diagram-2 embed lands
elsewhere in the same file and does not touch that line, so the correction
is a standalone follow-up.

## 2026-09-24 — Task 89: start the developer guide with a tested adapter tutorial

`docs/developer-guide/index.md` (replacing task 85's stub) now covers the
extension points — `DataSourceAdapter`, `IdentityResolver`, and `AuditSink`
plus the classification annotations flagged as covered later in the guide —
each linked to its source on GitHub and its `docs/extending.md` section,
followed by the learning path (tutorial 1, then tutorial 2). Tutorial 1,
`docs/developer-guide/write-an-adapter.md`, walks seven steps from the
`@LlmExposedModel` record through to running the packaged server and seeing
a pseudonymised MCP response, with every code, pom, YAML and Dockerfile
block pulled at build time via `--8<--` snippet includes from marked regions
in `data-prism-quickstart-extension` and `docker/`, never hand-copied. The
tutorial's commands were run literally from a clean clone and the page
quotes the real output: `customerName` pseudonymised, `email` redacted.
`data-prism-quickstart-extension/pom.xml` uses single-dash `-8<-` markers,
since `--` inside an XML comment is illegal. New
`docs-site/hooks/check_snippet_markers.py` reuses pymdownx 12.1's own
section regex and fails on a missing, duplicate, unmatched or out-of-order
marker, naming the file and section. `docs/extending.md` gains a five-line
pointer to the guide. `QuickstartSmokeIT` stays green (3 tests, 0 failures).

**Cost:** Two attempts. Attempt 1 passed the tester (tutorial ran clean,
9 snippets byte-identical, `mvn verify` and `QuickstartSmokeIT` green) but
the reviewer found the tutorial prose drifting from its own snippets: it
said the pom marked everything but core/annotations `provided` right under
a snippet showing all four `provided` (the loader.path trap the tutorial
exists to avoid), and said `@SensitiveData` "states what should happen" and
email is redacted "per that field's own action" when the profile rule, or
the stricter of the two, actually decides. It also found that
`pymdownx.snippets`' own `check_paths` only guards a missing *start* marker
— a missing `[end:x]` is read silently to EOF rather than failing the
build, which the task's own acceptance criterion had assumed would fail
loudly; `check_snippet_markers.py` was added in attempt 2 to close that gap
with its own pairing check. The task-authored marker syntax
(`<!-- --8<-- [start:x] -->`) also did not survive contact with XML comment
grammar in `pom.xml` and had to become single-dash. All fixed in attempt 2:
PASS + APPROVE, merged onto local `site-polish` (not `main`). Left as
unscheduled follow-ups: the annotation-authority sentence still omits two
edge cases (no profile rule → the suggestion is used as-is; a profile rule
with `override: true` applies even if looser); `check_snippet_markers.py`
would flag a future prose file under `base_path` that quotes the marker
syntax itself; and its docstring should say to always read this
repository's own `mkdocs.yml` rather than assume the values it currently
hardcodes.

## 2026-09-24 — Task 86: give the docs site an identity

The docs site now has its own visual identity instead of stock Material
defaults: the owner's prism mark as the header logo (`docs/assets/logo.svg`,
byte-identical to the supplied `mark-dark.svg`; the supplied files themselves
are kept unchanged under `docs-site/logo/supplied/`), a script-derived
favicon (`docs/assets/favicon.svg`, an SVG with a `prefers-color-scheme`
switch dropping the incoming ray and thickening the two indigo bars, plus a
32px `favicon.png` rendered by `docs-site/logo/make_favicon.py`), and a
dark-slate `#1e293b` header in both colour schemes with one indigo accent at
two AA-tuned shades (`#4f46e5` light, `#818cf8` dark). `docs/index.md` opens
with a hero (tagline T, Quickstart and Developer guide buttons) and three
cards — pseudonymise per scope, fail closed, verifiable audit trail — each
worded from the page it links to, before the existing README include and
"Where to go next" list. `docs-site/hooks/check_contrast.py` is new: it
checks WCAG AA contrast for body text, links, the header and the logo, and
both hero buttons, in both schemes. `docs/stylesheets/extra.css` covers only
palette, tables, code, cards and buttons — no web fonts, no JavaScript, no
animation.

**Cost:** Two attempts. Attempt 1 passed the tester on text-contrast checks
alone; the reviewer's own screenshot review in the main session caught that
the Developer guide button was invisible in the slate scheme (light-indigo
text on a light-indigo button) — the automated contrast check covered the
default scheme's buttons but not slate's. Fixed in attempt 2, and
`check_contrast.py` extended to check both hero buttons in both schemes.
Attempt 1 also copied the audit card's "caught even on that chain's own last
record" wording from `CHANGELOG.md`'s 0.3.0 bullet by way of the spec;
`docs/audit.md` — the binding source — draws the line at edits only, not
deletions, so the card was corrected to say no more than that. Lesson for
future visual/UI tasks: a tester must look at a rendered screenshot of every
interactive element in every colour scheme the task touches, not just run a
text-contrast script — a script only checks what it was told to check.
Left as a small unblocking follow-up rather than fixed in this task: the
hero buttons' *hover* state in slate is ~2.98:1 (white text on `#818cf8`),
below AA, and `check_contrast.py` does not measure hover at all.

## 2026-09-24 — Task 87: collapse the changelog page per release

`docs/changelog.md` renders each `CHANGELOG.md` release as a
`pymdownx.details` block instead of one long wall of text, replacing task
85's no-op `changelog.py` stub: the newest release starts open, every other
release starts closed, and an empty `[Unreleased]` section is dropped
entirely. Each release's `<summary>` line reads "version — date · N added ·
N changed · …", built from a top-level-list-item count per `###`
subsection, omitting any subsection with zero items and using the singular
label for a count of 1 ("1 behavioural change"). The changelog page's own
right-hand TOC is hidden via `page.meta["hide"]` set inside the hook, since
the `###` headings buried in collapsed blocks would otherwise show as 12
unlabelled entries. `docs-site/hooks/check_changelog.py` is new: it fails,
naming what's missing, unless every release marker and its `<summary>`
survive the transform and every link-reference definition both stays at
top level (anchored with `^`/`MULTILINE` so one indented into a details
block fails) and resolves to a real `<a href>`. `CHANGELOG.md` itself is
untouched — `git diff -- CHANGELOG.md` against `site-polish` is empty — and
the only rendering side effect anywhere else is `llms-full.txt`, whose
release headings become plain "[x.y.z](url) — date · counts" lines with no
`???` syntax.

**Cost:** Two attempts. Attempt 1 passed the tester but the reviewer found
one class of defect worth naming for future guard/formatting tasks: a
comment describing the counting rule ("a subsection with zero items still
renders … never silently dropped from the count") said the opposite of what
the code did (lines 119/126 actually omit zero-item subsections from the
summary, correctly — only the comment was wrong), a plural-only summary
label ("1 behavioural changes"), a missing per-page TOC suppression, and an
unanchored link-reference-definition check that a definition indented into
the last details block would still pass. All four fixed in attempt 2, kept
green alongside the existing planted faults and the strict build. Lesson
recorded for future coordination: diff a task branch against a moving
integration branch with `git diff site-polish...HEAD` (three dots), not two
— a two-dot diff against `site-polish` showed unrelated plan-only commits as
a false `Owns` violation during review.

Lays every piece of `mkdocs.yml`, the guard scripts and the CI workflow that
the site-polish plan's wave-1 tasks (look, changelog, diagrams, developer
guide) would otherwise collide over. Adds `attr_list`, `md_in_html` and
`pymdownx.snippets` (`check_paths: true`,
`base_path: [data-prism-quickstart-extension, docker]`,
`restrict_base_path: true`, `dedent_subsections: true`) to the four existing
markdown extensions, and pins `pymdown-extensions` to the exact version the
existing pins already resolved. Adds a "Developer guide" nav section (three
new stub pages, placed before "Reference") mirrored in `llmstxt.sections`,
and `docs-site/hooks/changelog.py`, a no-op `on_page_markdown` stub with a
docstring naming task 87 as its owner. Widens `check_site.py`'s third-party
check to a pattern covering fonts/analytics/`unpkg`/`jsdelivr`/`cdnjs`, and
resolves the one real conflict with Material 9.7.7 itself: Material's own
`bundle.*.min.js`/`.map` already contains two `unpkg.com` mermaid/polyfill
strings, so the guard allows exactly those two strings and only inside that
bundle, and fails on every other hit anywhere in `site/`, on any
`class="mermaid"` element, and on any off-origin `<script src>`/
`<link href>`/CSS `@import`/`url(`. `pages.yml`'s single `check_site.py`
step becomes a loop over every `docs-site/hooks/check_*.py` in sorted order,
and its grep step is widened to the same pattern with the same bundle
carve-out. A new merge-only `check_no_stub_pages.py` fails a build that still
carries the stub body "This page is being written." when
`DP_REQUIRE_NO_STUBS` is true — true only for a PR into `main` or a push to
`main`, read from an explicit workflow env var rather than guessed from other
variables, so wave branches keep building with the stubs in place until
tasks 89 and 90 replace them. `CONTRIBUTING.md` gains a "## Docs site"
section: the `check_*.py` convention, that tutorial snippets must come from
`--8<--` markers under `base_path` and never be hand-copied, the Docker
build recipe, and the stub-guard variable.

Four attempts, all on the third-party guard, and closed with a deliberately
bounded final round. Attempt 1: protocol-relative URLs (`//host/...`)
counted as local; the attribute/scheme match was double-quote-only and
case-sensitive; scheme-less bundle tokens (`//cdn.jsdelivr.net/...`,
`unpkg.com/other@1/...`) passed uncompared; the `.map` exemption was too
broad; and the stub guard didn't exist yet. Attempt 2: backslash- and
tab/CR/LF-mangled URLs (`src="/\evil.example.com/x.js"`,
`src="https:\\evil.example.com/x.js"`) still read as local, and the mermaid
class match fired only in double quotes. Attempt 3: `SRC=`, spaces around
`=`, HTML-entity slashes, `URL(` and leading whitespace all closed, plus
false-positive and label checks. Attempt 4 (merged): minified `@import` with
no space (`@import"https://...";`) was missed, and attribute separators
other than whitespace (`<script/src=`, a closing quote before `class=`)
weren't recognised. PASS + APPROVE on attempt 4.

**Cost:** four rounds chasing an ever-more-obscure family of URL-obfuscation
bypasses in the third-party guard, each review finding a real but
increasingly narrow gap. The task file's own attempt-3 review named the fix:
state the threat model up front. This guard defends against *accidentally*
shipping a third-party script, font or tracker in our own generated site —
not against a hostile author who can already edit the repository — so the
final round was bounded explicitly, and the deliberately out-of-scope
obfuscation forms (C0 control characters inside attribute values other than
whitespace, CSS escapes like `\2f` or `h\ttps` inside `url()`, quoted
`url()` strings containing the other quote) are named in a `check_site.py`
comment rather than chased into a fifth attempt. Separately: `pages.yml`'s
grep step only checks a fixed, named list of hosts
(`fonts.googleapis|...|unpkg|jsdelivr|cdnjs`), so it cannot catch an
arbitrary off-origin host; `check_site.py`'s build-time check is what
catches any off-origin `src`/`href`/`@import`/`url(` in general. The two are
complementary by design, not redundant — do not try to make the grep step
do the general-purpose job the build check already does.

Merged onto local `site-polish` (not `main` — see the site-polish plan
entry in `docs/plan/PLAN.md`; `site-polish` must not reach `main` before
task 90 closes, since it now carries the three stub developer-guide pages,
enforced by the merge-only `DP_REQUIRE_NO_STUBS` guard this task added).
Worktree and branch removed; task file retired.

## 2026-09-24 — Task 83: README and `server.json` wired to the live docs site

Now that `https://aindriub.github.io/data-prism/` is live (task 82, deployed
via PR #98), the repo sends readers to it instead of only to raw files.
README's single "## Documentation" table is split into "User docs" — every
page the site publishes, 16 doc pages plus the site root, each row linking
both the live site URL and the repo file it is built from — and "Internal /
project working docs" (`design-review.md`, `development-plan.md`, `pack.md`,
`conventions.md`, `workflow.md`, `plan/PLAN.md`, `plan/HISTORY-INDEX.md`),
labelled not published. `server.json` gains `.websiteUrl`, which takes effect
in the MCP registry at the next publish; version and `.description` untouched.

Verified: the live site, `sitemap.xml` and `llms.txt` all return 200; the set
of site URLs added to the README equals the live sitemap's 17-page set
exactly; `mcp-publisher validate server.json` exits 0; the three
`publish-mcp.yml` name extractions agree; the `<!-- mcp-name: … -->` line and
the `<!-- site-intro:start/end -->` markers are byte-identical to before.
`git diff` against base touches only `README.md` (the "## Documentation"
section) and `server.json` (the one added key).

Two attempts: attempt 1 was reviewer APPROVE but tester FAIL — the User docs
table missed three pages the site actually publishes (changelog, the two
agent-transport pages, `agents/stdio` and `agents/remote-http`); attempt 2
added the missing rows and re-scoped the "published once, in prose" link
note to the User docs subsection only. PASS + APPROVE on attempt 2.

Base branch changed under this task: it was cut against the local
`discoverability` branch as task 82 and 84 were, but `discoverability`
reached `main` through PR #98 (2026-09-24, Pages `build_type=workflow`,
HTTPS enforced) before this task closed. Closed instead onto a new local
branch `go-live-wiring`, cut from `main` and not pushed, carrying `merge 83:
task/83-go-live-wiring` (`--no-ff`) plus a separate close-out commit — `main`
itself was not touched, per this close-out's explicit instruction. Reaching
`main` is a separate, still-pending step, same pattern as task 70's
integration branch.

**Cost:** none beyond the one missed-rows tester defect above; verifying the
README's site-URL set against the live sitemap by set comparison, rather than
eyeballing 17 rows, is what would have caught it on attempt 1.

## 2026-09-23 — Task 82: MkDocs Material docs site built and wired to deploy

Publishes `https://aindriub.github.io/data-prism/` from the existing user
docs as the single source, with an MkDocs Material site (mkdocs 1.6.1,
material 9.7.7, include-markdown 7.3.0, llmstxt 0.5.0, all pinned in
`docs-site/requirements.txt`). 17 nav pages; the home page (`docs/index.md`,
new) includes the README intro between the `<!-- site-intro:start/end -->`
markers via include-markdown, and the changelog page (`docs/changelog.md`,
new) includes `CHANGELOG.md`. Existing docs get no front matter — their
titles and per-page descriptions come from `docs-site/page-meta.yml`, which
the hook applies — while the new pages carry their own front matter.
Internal docs stay off the site (`exclude_docs`: `plan/`, `adr/`,
`pack.md`, `conventions.md`, `workflow.md`, `development-plan.md`,
`design-review.md`). Every sitemap page gets OG/Twitter tags and the
existing social card; only the home page carries JSON-LD
(`SoftwareSourceCode`, description D, no version). The site serves
`llms.txt` (first line `# Data Prism`, summary = D) and `llms-full.txt`. No
analytics, no `robots.txt`, `theme.font: false`.

`docs-site/hooks/site.py` rewrites every link that leaves `docs/` (found via
`../examples/…` and `../../examples/…` references from `docs/` and
`docs/agents/`) to an absolute `https://github.com/AindriuB/data-prism/blob/main/…`
URL (`raw` for images, `tree` for directories resolved against the excluded
`plan/`/`adr/` paths too), and fails the build if the rewritten target does
not exist. `docs-site/hooks/check_site.py` verifies, over the built
`site/`: no excluded path leaked in, the sitemap matches the nav exactly, a
unique ≤155-character description and canonical/social tags on every page,
the home page's JSON-LD, no font/analytics hosts, no `robots.txt`, and that
neither llms file contains excluded-page content. `.github/workflows/pages.yml`
runs `mkdocs build --strict`, `check_site.py`, `lychee --offline` and
`actionlint` on every PR and push to `main`, and deploys only on push to
`main`, gated on `pages:write`/`id-token:write` in the `github-pages`
environment — it changes no branch-protection setting and is not a required
check. `CONTRIBUTING.md` gained a "Docs site" section with the local build
commands and the front-matter/exclusion rules.

Verified: `mkdocs build --strict` exits 0 from a fresh venv; `check_site.py`
all-OK; `lychee --offline` 0 errors; `actionlint` 0. Non-vacuity of three
guards shown with real planted-fault output: deleting a `page-meta.yml`
entry, duplicating a description, and a description over 155 characters each
fail the build by name; all three pass again reverted. Deferred, not
checkable by the implementer: the PR's `pages` build job going green (runs
once pushed to the PR) and the deploy itself, which needs GitHub Pages
enabled first (owner action).

**Cost:** two attempts. Attempt 1's site content was correct, but three of
its own guards could not fail: the sitemap check compared the sitemap
against the same rendered-pages manifest the sitemap itself is built from,
so an orphan page could never be caught; the llms-leak check searched for a
URL string the link-rewrite hook had already made impossible to produce, so
an injected leak from `pack.md` passed clean; and the link-rewrite hook
never checked that a rewritten target actually exists, so a typo'd
`../examples` link would rewrite silently instead of failing the build.
Attempt 2 fixed all three and proved each one by planting the fault it now
catches (an orphan page, an injected `pack.md` line, a typo'd link) and
showing the build fail with the target named, then reverting. Lesson
carried forward: a guard is only a guard once it has been shown to fail on
a planted fault, not just to pass on clean input. A tester run was also cut
off mid-way by a usage limit and re-run cleanly from scratch. PASS + APPROVE
on attempt 2, diff confirmed limited to this task's owned files, merged
`--no-ff` onto the local `discoverability` branch (not `main`), then a
separate close-out commit. Four unscheduled follow-ups filed in
`docs/plan/PLAN.md` "Found on task 82": the llms-leak guard checks only the
first ≥40-character line per excluded doc, a nested badge image gets a
`blob` URL instead of `raw`, a `?query`/percent-encoded link leaving `docs/`
fails loudly rather than being handled, and MkDocs/Material's pins should be
re-checked before ever bumping them (Material warns of a coming
backward-incompatible MkDocs 2.0; Zensical reads `mkdocs.yml` as the
migration path).

## 2026-09-23 — Task 81: outreach drafts for the owner to post by hand

Adds `docs/plan/outreach/` — internal drafts only, nothing submitted, forked
or posted anywhere; the owner posts each one, by hand, one at a time.
`awesome-mcp-servers.md` (ready: quotes `punkpeye/awesome-mcp-servers`'
"How to Contribute" steps and its `check-glama.yml` Glama-badge requirement
verbatim, entry line carries the project's existing Glama score badge, rated
A). `awesome-java.md` (ready: quotes `akullpp/awesome-java`'s live PR
template with its checklist filled in, entry text is the canonical tagline
T). `awesome-spring.md` (hold: the canonical Spring AI list's MCP-servers
subsection is Spring-AI-built servers only, and Data Prism has no Spring AI
dependency — verified against two other entries' build files rather than
assumed). `awesome-llm-security.md` (hold: scope; LLM Guard's PII scanners
noted as a partial precedent for re-checking later). `launch-post.md` (angle
"Redaction breaks LLM investigations; consistent pseudonyms don't — a
fail-closed privacy layer for MCP in Spring Boot"; every claim about Data
Prism links to the doc or code that backs it; a Limits section stating it is
not anonymisation, the audit trail does not prove tail-truncation, whole-boot
deletion or metric/trace-attribute leakage, `SensitiveDataScanner` does fixed
identifier-shape scanning rather than general PII/name detection,
`InstructionContentHeuristic` flags prompt injection but is deliberately not
a defence, and what is not yet built; a Show HN title and an r/java title,
both pairing "Data Prism" with "MCP privacy layer"; a pre-post checklist
including re-fetching each list's contribution rules and confirming `main`'s
README no longer says the hash-chained audit sink is "Not built"). Adds a
`README.md` status table (list/venue, draft, verdict, blank posted-on/outcome
columns).

**Cost:** five attempts, four of them fixing factual claims, and the
sequence matters — the same launch-post sentence about the fail-closed
default was reworded four times before it stopped overclaiming. Attempt 1
(rejected outright) was missing the Glama badge, said "one file per writer"
for the audit trail when it is one file with per-writer chains, wrongly
claimed two `awesome-spring-ai` entries don't depend on Spring AI (they do —
checked against their build files), gave titles without "MCP privacy layer",
and omitted the free-text scanning limit. Attempt 2 fixed those but still
said Data Prism "fails closed... unconditionally"; attempt 3 grounded the
claim in `PrivacyProfile.UnclassifiedBehaviour` and
`ProfilePrivacyPolicyResolver` directly instead of a doc that does not cover
it, and dropped an implied startup refusal that no code enforces — the
search for that refusal is what surfaced task 84's doc defect. Attempt 4
corrected a second claim the same way: the DENY audit event records profile/
scope/purpose/case/source-status, not the refusal code, path or
classification (an unclassified field has no classification to record) —
those appear only in the caller's error. Attempt 5 corrected the last
overclaim, that a relaxed unclassified setting is a per-field choice; it is
one value on the profile record, so `PASS_THROUGH_UNSAFE` (or either of the
other two relaxed settings) applies to every unclassified field the profile
governs, including ones a source adds later. Verified: `git diff --name-only
discoverability` limited to the six files under `docs/plan/outreach/`; the
task's honesty-check greps; every quoted contribution rule fetched live via
read-only `gh api`; the reviewer's final round approved every clause once
the "per profile, not per field" correction was confirmed by diff. PASS +
APPROVE on attempt 5, merged `--no-ff` onto the local `discoverability`
branch, not `main`.

Tracing the launch-post's audit sentence back to code found a real shipped-
doc defect, not an outreach-drafting one: `docs/configuration.md:73` claims
two startup refusals — a production profile that relaxes fail-closed
behaviour, and a profile lacking a rule required by an exposed model —
that no code enforces. Filed as its own task, 84, by owner decision to
correct the doc now and treat an actual startup guard as a separate,
unscheduled follow-up. Four further wording gaps, none blocking the merge,
recorded in `docs/plan/PLAN.md` "Found on task 81": whether
`PASS_THROUGH_UNSAFE` is reachable today via classpath shadowing of
`/privacy-profiles-default.yaml` (verify before treating a startup guard as
merely a nice-to-have), `docs/tools.md:120`'s "unclassified values dropped"
against the `FAIL_REQUEST` default, `README.md:12` and
`docs/use-cases/gdpr-data-minimisation-mcp.md:25`'s "redacted or refused"
against all four `UnclassifiedBehaviour` settings, and
`privacy-profiles-default.yaml:8`'s comment claiming unclassified has "only
two settings" when the enum has four.

## 2026-09-23 — Task 84: the `dataprism.privacy` row's two false startup-refusal claims corrected

`docs/configuration.md:73` (the `dataprism.privacy` row) no longer claims two
startup refusals that do not exist — "a production profile that relaxes
fail-closed behaviour" and "a profile that lacks a rule required by exposed
models". It now states: no `dataprism.*` property loads a custom profile
file; the server and starter load the bundled `privacy-profiles-default.yaml`,
whose `DEFAULT` and `STRICT` profiles both set `unclassified: FAIL_REQUEST`
(refusing the whole response for a field nobody classified); and it adds the
real refusal, `FORBIDDEN_PRIVACY_OVERRIDE`, for an application
`PrivacyPolicyResolver` bean. Everything else in the table row is
byte-identical to before; the row makes no absolute "only bundled profiles
can be used" claim, since whether classpath shadowing of the bundled file is
possible remains unverified.

Re-verification, done fresh rather than trusted from planning: a refusal-code
inventory across `data-prism-*/src/main` finds the only profile-related
startup codes are `UNKNOWN_PRIVACY_PROFILE`
(`DataPrismAutoConfiguration.java` ~:574), `FORBIDDEN_PRIVACY_OVERRIDE`
(~:366) and `MISSING_PRIVACY_PROFILE` (`DataPrismProperties.java` ~:164);
`PrivacyProfile.releasesUnclassifiedData()` has no callers anywhere in the
reactor; `classifications()`/`generalizations()` are read only at request
time, in `ProfilePrivacyPolicyResolver`. The tester started real Spring
contexts under both the `STRICT` and `DEFAULT` profiles (both start clean)
and confirmed `UNKNOWN_PRIVACY_PROFILE`, `FORBIDDEN_PRIVACY_OVERRIDE`,
`INVALID_SCOPE_LIFETIME` and `UNSUPPORTED_LOCALE` all still fire.

**Cost:** this was found, not planned — tracing task 81's launch-post
sentence about fail-closed defaults back to the code it should have cited
surfaced the doc defect underneath it. Owner decision 2026-09-23: correct the
shipped doc now; building the startup guard for an unsafe profile is a
separate, unscheduled follow-up (already recorded under task 81's follow-ups
in `docs/plan/PLAN.md`, including the still-open question of whether
`PASS_THROUGH_UNSAFE` is reachable today via classpath shadowing). PASS +
APPROVE on attempt 1. The reviewer found two further gaps while checking this
row, neither blocking the merge, recorded in `docs/plan/PLAN.md` "Small open
items" under "Found on task 84": `docs/configuration.md:73`'s "a production
scope lifetime is required" understates `protectedDeployment()`
(`DataPrismProperties.java` ~:127-129, :165), which requires it in every
deployment mode except stdio fixture-development, not only "production"; and
in stdio fixture-development mode an unset `profile` skips
`MISSING_PRIVACY_PROFILE` and then likely NPEs inside `validateProfile` on
`Map.copyOf(...).containsKey(null)` instead of returning a clean refusal
code — startup still fails, just without a named code, a code follow-up
rather than a docs one. Merged `--no-ff` onto the local `discoverability`
branch (not `main`), then a separate close-out commit; branch and worktree
removed.

## 2026-09-23 — Task 77: an FAQ and a fair, sourced comparison page

Adds `docs/faq.md` (seven H2 questions phrased and ending as questions,
answered first-sentence-first so an assistant can quote them standalone):
is the output anonymous (no, and why — GDPR Art. 4(5)), how pseudonyms are
made and scoped, whether it detects PII in free text (fixed identifier-shape
scanning, not general PII/name detection), whether Java is required (a
YAML-only path exists alongside the Java adapter), what the audit trail
proves and does not prove (quotes `docs/audit.md`'s "does not prove" list),
whether it stops prompt injection (`InstructionContentHeuristic` flags
instruction-like content and is deliberately not a defence), and whether
it's production-ready (0.3.0, pre-1.0, per `SECURITY.md`). Adds
`docs/comparison.md`, maintainer-authored and dated 2026-09-23, placing Data
Prism next to Microsoft Presidio, LLM Guard, NeMo Guardrails and the Docker
MCP Gateway: a "different layers" table, a "use X instead when…" section per
tool, and a "where Data Prism does not fit" section. Every sentence about
another tool links to that tool's own documentation with an access date; no
claim is made about another tool's quality or performance.

**Cost:** two attempts, both on sourcing accuracy in the comparison page.
Attempt 1 claimed the Docker MCP Gateway does not inspect tool responses,
but its own security documentation says `--block-secrets` scans them by
default; invented a scanner history ("an earlier allowlist-free version
deadlocked") that never happened; cited Presidio's operator list and
`presidio-structured` to the wrong page and understated Presidio's
structured-data scope; left the Data Prism claims in "does not fit"
unlinked, blurring re-identification into something other than what it is
(never an MCP tool — boundary 5); and linked an internal doc
(`design-review.md`) that the docs site's strict build excludes. Attempt 2
fixed all of these and switched internal-doc links that the site excludes
to absolute GitHub URLs so the build does not break. Lesson for future
comparison pages: absence from a tool's README is not evidence of absence —
cite what the other tool's own docs say, not what they happen to omit.
Verified: `git diff --name-only discoverability` limited to the two owned
files; every honesty-check grep from the task's acceptance criteria; every
external link opened and read against the sentence it supports. PASS +
APPROVE on attempt 2, merged `--no-ff` onto the local `discoverability`
branch, not `main`.

Three wording gaps found while writing the FAQ were left as unscheduled
follow-ups rather than fixed here (`docs/plan/PLAN.md`, "Small open items,
unscheduled", "Found on task 77"): the "deferred by design" sourcing at
`docs/faq.md:125-126` covers re-identification only, not the Elasticsearch
connector; `docs/faq.md:41` omits the scanner's depth cap of 16; and
`docs/faq.md:68-70` cites a README section that names only the adapter
path, not every non-Java route.

## 2026-09-23 — Task 76: one canonical identity across README, poms, registry and image metadata

Applies the canonical tagline T and description D from
`docs/plan/specs/2026-09-23-discoverability.md` everywhere a search engine or
AI assistant reads project metadata: the README opening (T, then D, then a
two-sentence "Who it's for"), the root `pom.xml` `<description>`,
`server.json`'s `.description` (96 chars, under the schema's 100-char limit —
takes effect at the next MCP registry publish, not before), five new OCI
labels (title/description/source/documentation/licenses) on
`docker/distribution/Dockerfile`, a fixture-only
`org.opencontainers.image.description` on `docker/server/Dockerfile` (not T,
since that image is the quickstart server, not the registry image), and a new
`CITATION.cff` (CFF 1.2.0, abstract = D, no `version` or `date-released`).
Adds build/Maven-Central/licence badges and `<!-- site-intro:start/end -->`
markers around the README intro for task 82's docs site to lift as its home
page. Corrects the README Status paragraph, which wrongly said the
hash-chained audit sink and verifier were "Not built" — `CHANGELOG.md`
`[0.3.0]` shipped both (`FileAuditSink`, `AuditChainVerifier`) — with every
new claim traced to `CHANGELOG.md` `[0.3.0]`, `docs/audit.md` or
`docs/tools.md` "Not yet built". Replaces `docs/extending.md`'s three
`README.md:NNN` line-number citations with section names, since a
line-number citation breaks whenever the cited file grows. Published
metadata (Central, the MCP registry, GHCR) is left untouched: no version
changed anywhere.

**Cost:** two attempts. Attempt 1's rewritten Status paragraph still said "19
Maven submodules" — stale since `data-prism-audit` merged into core, now 18 —
and its five new Dockerfile `LABEL` lines shifted two of `docs/extending.md`'s
line-number citations onto the wrong lines, the exact fragility the task
existed to remove. Attempt 2 fixed both and switched all three citations to
section names instead of lines. Not taken: a suggestion to tighten
`docs/extending.md:107`'s citation, which pre-dates this task and covers only
part of the quote above it. Verified: `mcp-publisher validate`, the three
`publish-mcp.yml` name extractions agreeing on `io.github.AindriuB/data-prism`,
`docker buildx build --check` on both Dockerfiles, a built image's labels via
`docker inspect`, `mvn -B -q -N validate`, `cffconvert --validate`, and the
badge URLs. PASS + APPROVE on attempt 2, diff confirmed limited to
`README.md`, `pom.xml`, `server.json`, `docker/distribution/Dockerfile`,
`docker/server/Dockerfile`, `CITATION.cff` and `docs/extending.md`. Merged
`--no-ff` onto the local `discoverability` branch, not `main`.

## 2026-09-23 — Task 78: three use-case pages for the searches this audience runs

Adds `docs/use-cases/pseudonymise-customer-data-spring-boot.md`,
`gdpr-data-minimisation-mcp.md` and `consistent-pseudonyms-across-systems.md`.
Each follows the same shape: the problem in the reader's terms, what Data
Prism does about it, what it does not do, and next steps that link into
`docs/quickstart.md`, `docs/protect-your-own-api.md` and the matching
`docs/tools.md` sections rather than duplicating them. The Spring Boot page
names the starter and the standalone server as the two deployment options.
The GDPR page links Art. 4(5), 5(1)(c), 25 and 32 to EUR-Lex 32016R0679,
quotes 5(1)(c) and Recital 26 verbatim rather than paraphrasing, carries a
visible "this is not legal advice" statement, lists what stays the
operator's job (lawful basis, DPIA, transfer mechanism, HMAC key custody,
retention, classification), and states that pseudonymised data is still
personal data. The cross-systems page explains the pseudonym collapse,
consistency findings and scope isolation, linking `docs/tools.md` by anchor.
No page adds a new configuration or code snippet. Every claim traces to an
existing doc; no `README.md:NNN`-style citations.

**Cost:** three attempts, all on the accuracy of paraphrased claims rather
than structure. Attempt 1 overstated pseudonym consistency as holding
"everywhere the caller can see them" when it is only consistent within one
privacy scope/case; attributed "pseudonymised data is still personal data"
to Art. 4(5), when that statement is Recital 26, not the article defining
pseudonymisation; paraphrased Art. 5(1)(c) beyond what it says; left two of
the required GDPR citations unlinked; said classified data "is
pseudonymised" when classification can also mean redacted or removed; and
claimed `docs/configuration.md` documents key rotation, which it does not.
Attempt 2 fixed all of those but introduced a new unsupported claim — that
Art. 4(5) defines the pseudonym/identity relationship as "reversible".
Attempt 3 dropped that claim and quoted Recital 26 verbatim instead of
paraphrasing it. Lesson: legal citations need the same verbatim-and-trace
discipline as product claims — every paraphrase of a GDPR article was wrong
in some way until it was quoted directly. PASS + APPROVE on attempt 3; the
merge diff touches only `docs/use-cases/**`. Merged `--no-ff` onto the local
`discoverability` branch, not `main`.

## 2026-09-23 — Task 80: discoverability gets a tracker-free measurement setup

Adds `docs/plan/discoverability/`: `questions.md` (15 questions an
enterprise-Java/MCP audience would actually ask, e.g. "How do I stop an LLM
agent seeing customer PII from our internal REST APIs?", "Presidio
alternative for Java", "GDPR data minimisation MCP tools" — none names Data
Prism, so the monthly check measures unprompted citation, not a leading
question); `runs/TEMPLATE.md` (a 15x4 grid — ChatGPT, Claude, Perplexity,
Copilot — recording date, model, mode, cited Y/N, the URL cited and other
tools named, with citation rate defined as cited cells / 60); `snapshot.sh`
(bash + `gh` + `jq` only, every call a read-only `gh api` GET, writing
`snapshots/YYYY-MM-DD.json` via `mktemp` + `mv` under `set -euo pipefail` so
a failed call never leaves a partial file); `baseline.md` plus the committed
`snapshots/2026-09-23.json` and its five raw JSON files (1 star, 0 forks, 7
open issues; 318 views / 9 unique and 1,358 clones / 346 unique over a
window that includes the v0.3.0 release and is mostly owner/CI traffic, not
real readers; github.com the only referrer); and a `README.md` giving the
monthly assistant-check and 14-day snapshot procedure, plus the numbers that
must still be read by hand (Central Portal downloads, GHCR pulls, Search
Console/Bing Webmaster once verified). Nothing here is published on the
site or is a tracker — it is purely for telling, after the fact, whether the
discoverability work has any effect.

**Cost:** attempt 1 passed both test and review, but the closing session
found and required three fixes to `snapshot.sh` before merge, all invisible
to a script-only read: it inferred the target repo from the working
directory via `gh repo view`, so running it from inside a different repo
silently recorded that repo's traffic into data-prism's snapshots; it
silently overwrote a same-day snapshot, and a live verification run had
already clobbered the committed baseline this way, which the tester had to
restore from git; and its header comment overstated the access it needed
("read-only", "GET-only") without noting GitHub's traffic endpoints in fact
require push access, which is exactly the kind of gap that surfaces only by
trying to run it as a genuinely read-only collaborator would. Attempt 2
fixed all three — fixed `AindriuB/data-prism` default (override via
`DATA_PRISM_REPO`), an output directory resolved from the script's own
location rather than the working directory, a `--force`-gated refusal to
overwrite an existing dated snapshot, and a header that states the push-
access requirement plus the GET-only guarantee — reverified by running it
from `/home/andrew/homelab`, a different repo entirely, and confirming
nothing under data-prism's `snapshots/` changed unexpectedly. The committed
raw `repo.json` keeps its live `permissions` block and an empty
`temp_clone_token`; reviewed and accepted as-is, since the repo is public,
the token field is already empty, and `snapshot.sh` itself never stores or
reads either. One suggestion not taken: have the discoverability `README.md`
mention `--force` and the same-day refusal explicitly rather than leaving
them to the script's own `--help`-less error message. PASS + APPROVE on
attempt 2; the merge diff touches only `docs/plan/discoverability/**`.
Merged `--no-ff` onto the local `discoverability` branch, not `main`.

## 2026-09-23 — Task 79: the site gets a reproducible social card

Adds `docs/assets/social-card.png` (1280x640 PNG, 32KB, carrying tagline T —
"Fail-closed privacy layer that pseudonymises enterprise API data for LLM
agents and MCP clients." — plus "Data Prism" and nothing else) and
`docs-site/social-card/{make_card.py,requirements.txt,README.md}` that
generate it. This is the input task 82 wires into the site's `og:image` and
Twitter card meta tags, and the file the owner uploads as the repo's GitHub
social preview. Regenerating from the pinned `requirements.txt` in a fresh
venv reproduces the committed PNG byte-for-byte, confirmed independently on
Python 3.14 (the host) and `python:3.12-slim` (Docker), so anyone can
reproduce it without trusting the committed binary. Uses Pillow's own
built-in scalable default font (`ImageFont.load_default(size=…)`, available
since Pillow 10.1) rather than committing a font file, so there is no font
licence to track.

**Cost:** `requirements.txt` pins Pillow 11.3.0, not the 10.1.0 the task file
suggested as the minimum — 10.1.0 ships no `cp314` wheel, so a fresh venv on
the host's Python 3.14 would fail to install it; 11.3.0 is the earliest
pinned version that installs on both the host and the Docker verification
image. PASS + APPROVE on attempt 1; the diff touches only the two paths this
task owns (`docs/assets/**`, `docs-site/social-card/**`), confirmed by `git
diff --stat` on the merge. Reviewer left two optional, not-required
suggestions for a future pass: record which platform/Python the committed
PNG was generated on, and align the docstring's stated run-from directory
with the README's. Merged `--no-ff` onto the local `discoverability`
branch, not `main` — task 82 depends on this file's path but not on this
merge landing anywhere further yet.

## 2026-09-23 — Task 59: the quickstart gets an exit ramp, and the reference docs catch up to v0.3.0

`docs/quickstart.md` no longer dead-ends at `docker compose down`: it ends with a
"What next" section pointing at `docs/protect-your-own-api.md`, its four hand-scraped
curl/`python3 -c` blocks are replaced by `examples/quickstart-demo/run.sh`'s real
output for both customer 1001 and 1002, and its pseudonym literals are pasted from a
real run rather than hand-edited. Both `docs/quickstart.md` and `README.md` now state
the pull-by-default `docker compose up` with `QUICKSTART_IMAGE_TAG=0.3.0` pinning
alongside the full from-source override, and README links onward to the
protect-your-own-API path. `docs/configuration.md` gains everything
`DataPrismConfigurationFailureAnalyzer` could point an operator at and previously
leave stranded: `dataprism.identity.resolver` (absent before this task, despite
`pass-through` being the whole no-code path's dependency), all ten audit/identity
refusal codes, the `dataprism.audit.sink`/`file-path`/`writer-id` rules after task 75
(writer-id need not be unique per boot, must not contain `/`, `INVALID_AUDIT_WRITER`),
stdio's refusal in both fixture-development and protected-deployment forms, and the
one-level nested-catalogue grammar with `NESTED_LEAF_NOT_SCALAR`/`NESTED_FIELD_NOT_STRUCTURED`
correctly named as request-time refusals raised by `data-prism-connectors-rest`, not
`data-prism-core`. `/jwks` is documented and the stale duplicate-base-url paragraph is
gone. `examples/quickstart-demo/run.sh` itself widened after attempt 1: it previously
hardcoded subject 1001's raw fixture values, so its raw-value leak check was vacuous
for 1002; it now carries per-subject raw values, refuses an unknown subject, and its
leak check is proven load-bearing for both subjects by an instrumented run that feeds
each subject its own values and confirms it fails.

Verification: attempt 3 was tester PASS + reviewer APPROVE in full. The owner then
asked to cut one paragraph from the `dataprism.audit` stdio section (accurate but
disproportionate for a reference page, and its "fires before the refusal" claim held
only on an undeclared bean creation order). Attempt 4 is that cut plus one sentence
reworded, because the cut left it overclaiming which code the stdio+fixture-development
combination guarantees (it now claims only that startup always refuses, naming
`STDIO_TRANSPORT_UNSUPPORTED` as the normal case rather than the only case, since a
hash-chained sink with an unopenable path gives `AUDIT_SINK_FILE_UNUSABLE` instead in
that same combination). Attempt 4's reviewer APPROVEd with no defects found, and its
tester reported PASS: a scratch `WebApplicationContextRunner` test tried five
configurations in stdio + fixture-development mode (plain, hash-chained with an
unopenable path, slf4j, approved-sink with no `AuditSink` bean, hash-chained with a
writable path) and confirmed none started, with the plain case refusing
`STDIO_TRANSPORT_UNSUPPORTED`, then deleted the scratch test. Task 59 closed PASS +
APPROVE on attempt 4.

Merged `--no-ff` onto `v0.3.0/quickstart-exit-ramp` (a local branch cut from `main` at
the PR #96 merge, not yet pushed or opened as a PR). Post-merge full-reactor
`mvn -B clean verify`: BUILD SUCCESS, 646 tests, 0 failures, 0 errors, 0 skipped
(counted from the per-module surefire/failsafe `Results: Tests run:` lines).

**Cost:** Four attempts, and both rejections trace to describing the demo instead of
running it: attempt 1's reviewer caught pseudonym-determinism claims that were false
under the defaults, plus the vacuous 1002 leak check above. Attempt 2's reviewer
claimed two audit codes still fire in stdio fixture-development mode by reading
`DataPrismContractValidator`'s source; the implementer disproved it by actually
standing up a Spring `ApplicationContextRunner`-style context in that mode, where the
contract validator returns early — the same reading-near-the-code-instead-of-tracing-it
mistake this plan has hit before. Do not trust either the code or the docs by reading
alone for a stdio/fixture-development claim in this codebase: run it.

## 2026-09-23 — Task 70: version 0.3.0 cut across the reactor, onto the integration branch

The reactor, `server.json` (plus the previously-missing `DATAPRISM_AUDIT_FILE_PATH`
environment variable), both MCP `serverInfo` literals, the distribution
Dockerfile, `publish-image.yml`'s `workflow_dispatch` default, three
PackagingIT/SmokeIT jar-name literals, and README/doc version text all read
`0.3.0`. `CHANGELOG.md` gained a `[0.3.0]` entry covering the cycle's
user-visible changes, with breaking changes stated alongside what a consumer
must do: task 71's pseudonym discriminator widened to 40 bits (24-byte-minimum
MAC — HmacMD5/HmacSHA1 now refused, and any pseudonym stored or compared under
0.2.0 will no longer match); task 73's `AUDIT_SINK_BEAN_REQUIRED` code
replacing `MISSING_AUDIT_SINK` for `approved-sink` configured with no bean;
task 75's `instanceId` shape change (`<writer-id>/<uuid>`) and new
`INVALID_AUDIT_WRITER` refusal code; and task 69's `UNRESOLVED_SOURCE_ADAPTER`
renamed to `UNREVIEWED_SOURCE_ADAPTER`. Verified: a fresh isolated-repo build
is green; `-Prelease` runs through GPG signing (stopping there with no key in
the sandbox, as expected); the packaged server reports `serverInfo` version
0.3.0 over a real MCP `initialize`; all five images (distribution plus four
quickstart) build; `server.json` validates against the live 2025-12-11
registry schema. Merged 2026-09-23, PASS + APPROVE on attempt 4, onto
`v0.3.0/audit-trail-and-nested-json` — **not onto `main`**; the integration
branch's own merge to `main` is a separate, still-pending step in the release
sequence (`docs/plan/PLAN.md`, "Release sequence"). Post-merge full-reactor
`mvn -B --no-transfer-progress clean verify`: BUILD SUCCESS, 19 modules, 646
tests, 0 failures, 0 errors, 0 skipped.

**Cost:** four attempts, every one on the CHANGELOG and verification
bookkeeping, never on the version bump itself, which was sound from attempt 1.
Three lessons worth carrying into any future release-cut task:
1. A CHANGELOG must be written from the verified docs and `HISTORY.md`, not
   from plan text, task-file intentions, or memory. Attempt 1's first draft
   both missed several already-merged breaking changes (71, 73, 74, 75, and a
   run of onboarding tasks) and stated three claims — the verifier's exit
   codes on truncation, nested leaves sharing the flat catalogue's leaf
   grammar, and `descendable()`'s return value — that the code and `docs/audit.md`
   had already corrected by the time this task started; each had to be traced
   back to the file or doc that proves it, not assumed carried-over-correct.
2. Do not cite commit SHAs in a commit body on a branch that will be rebased.
   Two of this task's own verification commits cited SHAs from before a
   rebase, pointing at commits unreachable from the final branch and due for
   garbage collection. Refer to a commit by subject ("the version-bump
   commit") and let the close-out record the count against the real merge
   commit.
3. Summing `target/*-reports/*.txt` surefire summaries undercounts JUnit 5
   `@Nested` test classes — `MultiKeySecretKeyProviderTest` reported `Tests
   run: 0` in its own `.txt` despite holding 14 real tests, because they sit
   inside a `@Nested` container. That method gave 632 against this tree; the
   true count, taken from the per-module surefire/failsafe `Results: Tests
   run:` lines (or equivalently the `TEST-*.xml` testcase count), is 646 —
   confirmed again independently at this close-out's own full-reactor run.

Two items a reviewer raised but left unactioned, recorded so nobody rediscovers
them as new: an empty `dataprism.sources` was refused as `MISSING_SOURCE_ADAPTER`
under 0.2.0, which the `UNREVIEWED_SOURCE_ADAPTER` breaking-change line does not
mention (the non-empty case is what actually changed, and is the normal case);
and one commit body has a "nested nested" typo, left rather than rewriting
history for it.

## 2026-09-23 — Task 62: nested catalogues and the durable audit chain are documented

`docs/architecture.md`'s "flat by design" and boundary-7 claims are corrected
to what task 60 actually shipped: one level of named sub-catalogues, no
recursion, no dotted paths or JSONPath, exact-match property names, the
`AuditFilePiiScanTest` file scan named alongside `PiiLogScanTest`. A new
`docs/audit.md` documents the hash chain, `FileAuditSink` (single file,
append, fsync per record, no rotation), the offline verifier CLI, every exit
code (0-4) and their precedence, the per-boot `<writer-id>/<uuid>` `instanceId`
task 75 introduced, and exactly what is and is not detected: an edit anywhere
in a writer's chain is caught, including the last record; deleting the tail of
a chain or an entire boot's records is undetectable from inside the file; and
pointing the verifier at `Slf4jAuditSink` (or any non-audit) output reads as a
run of benign `INTERRUPTED WRITE, not tampering` lines (exit 4) — a false
reassurance, not a false alarm, and the doc says plainly never to do it.
`docs/protect-your-own-api.md` gained a nested-catalogue walkthrough with
pseudonyms refreshed to task 71's eight-character forms and the
`NESTED_LEAF_NOT_SCALAR` refusal code named; `docs/extending.md` no longer
lists "a nested response" as a reason to leave the no-code path, only two-plus
levels, custom fetch logic, or an inexpressible model. New
`examples/json-sources/customer-api-nested.yaml` and
`NestedCatalogueWalkthrough.java`, both reproducible from an empty local Maven
repository, not just the author's machine.

**Cost:** nine attempts, all failing on review (attempt 2 also failed on
test). The pattern across all nine: nearly every round surfaced exactly one
new factual error the previous round had missed, several of them introduced
by a reviewer's own source-reading rather than caught in the implementer's
draft — attempt 1's reviewer told attempt 2 that Slf4j-format log input makes
the verifier exit 2 ("break detected"); the attempt-2 tester actually ran it
and got exit 4 (`INTERRUPTED_WRITE_FRAGMENT`), the opposite hazard framing
(false reassurance, not false alarm). The leaf-grammar claim that a nested
catalogue's leaves take "the same three shapes as the root" (including
`identifier`) was wrong and got restated in four different files across four
different attempts before a grep-every-file sweep (attempt 4) found the last
copy. Attempts 6-8 chased small drifts in the doc's own quoted verifier
transcripts — a missing `/<uuid>` suffix, a whole-boot-deletion example with
its counts backwards, a "LIMITATION paragraph quoted above in full" that was
never actually quoted — none caught until a tester compared the quoted output
BY TEXT against a real run rather than by shape (attempt 6's tester compared
by shape and missed the missing-suffix defect entirely). What finally
converged it: reviewers instructed to trace every claim to the enforcing code
rather than to their own memory of it, testers diffing quoted blocks
character-by-character against fresh runs, and prose counts (a "same" record
count restated with a different UUID) checked against the block they
describe. Separately, the walkthrough only ever reproduced on the author's own
machine because a branch build was already sitting in `~/.m2`; proven
reproducible from an isolated, empty local repository from attempt 3 onward,
which is the bar every future runnable-example task in this repository should
hold itself to. Task 75 (per-boot audit chain identity) was spun out of this
task's attempt-5 review and is recorded separately above; this task's
attempts 6-9 document the post-75 behaviour, not the bug 75 fixed. Attempt 4
was misbased onto `origin/v0.3.0/audit-trail-and-nested-json` rather than the
local ref and had to be rebuilt by hand as local base plus the four task
commits — see task 75's entry above for the fuller account of that ref
divergence.

## 2026-09-23 — Task 75: each process boot gets its own audit chain identity

Found on task 62's attempt-5 review: a hash-chained server restarted with the
same `dataprism.audit.writer-id` raised a false CHAIN BREAK, because every
boot restarted at GENESIS/sequence 1 under the same config-fixed `instanceId`,
and `AuditChainVerifier` keys chains on `instanceId`. Owner decision
2026-09-23: fix it in code before 0.3.0, since a restart is the ordinary case,
not an edge case, for a deployment this feature exists to run in. `AuditRecorder`
now derives `instanceId` as `<writer-id>/<per-boot random UUID>`, so a restart
reads as a new writer starting at GENESIS instead of a chain break; the
three-arg constructor and every call site are unchanged. A blank writer-id or
one containing `/` is refused — `AuditRecorder` throws `IllegalArgumentException`,
and `DataPrismProperties.validate()` refuses the same at startup with a new
`INVALID_AUDIT_WRITER` code alongside the existing `MISSING_AUDIT_WRITER`.
`AuditChainVerifier`'s detection logic is untouched, verified against the real
packaged server: two boots writing to the same file report as two intact
writers, and editing any record, deleting a boot's first record, or a
duplicate sequence within a boot all still give exactly today's exit code and
finding type. New, owner-accepted blind spot recorded rather than fixed:
deleting every record of one boot is undetectable from inside the file, the
same as tail truncation.

Three attempts. Attempt 1 passed the chain-behaviour criteria but made
`PiiLogScanTest` flaky: the `seq` Slf4j field now carries a random UUID, and a
plain `contains` scan over it flagged a banned fixture value (e.g. `123`)
whenever the UUID happened to contain that substring — roughly 1-3% of runs
red at random. `Owns` widened to cover pinning the field's shape the way the
existing timestamp exemption does. Attempt 2 fixed the flake but introduced a
worse defect in the fix: both new PII-scan exemptions (`PiiLogScanTest`'s
`seq` shape and `AuditFilePiiScanTest`'s `instanceId` shape) matched the whole
field and skipped it entirely on a match, so a banned value living inside the
config-supplied writer-id part — which the exemption cannot pattern-match
away, since an operator's writer-id can be anything without `/` — was never
scanned at all: a fail-open in a leak-detection scan, the exact class of bug
these scans exist to catch. `Owns` widened again mid-attempt to
`AuditFilePiiScanTest` once the same exposure was found there. Attempt 3
fixed it correctly: strip only the anchored `/<uuid>` (or `/<uuid>/<digits>`
for `seq`) suffix, then run the ordinary `contains` scan over whatever
remains — the config-supplied part is never exempted, only the part that is
provably random. PASS + APPROVE on attempt 3, merged onto
`v0.3.0/audit-trail-and-nested-json`.

**Cost:** the lesson worth carrying past this task is general to any leak
scan that adds an exemption for a structured field: exempt only the part of
the field that is provably random (minted by the code, not supplied by
config), never the whole field, even when the random part is anchored and
easy to match in full — a full-field match is a fail-open the moment any part
of that field can carry attacker- or operator-supplied content. Separately,
two implementers in this task's history (task 62 attempt 4, and this task's
own worktrees) rebased onto `origin/v0.3.0/audit-trail-and-nested-json`
instead of the local ref of the same name, which is roughly 30 commits ahead;
a `backup/62-attempt4-misbased` ref records the resulting hand-rebuild and is
left in place, not this task's to remove. Implementer prompts for this branch
must name the local base ref explicitly.

## 2026-09-23 — Task 69: the reviewed-adapter allow-list is restored, via a `Set<String>` bean instead of a connector-owned type

`DataPrismContractValidator` now refuses, with the stable code
`UNREVIEWED_SOURCE_ADAPTER`, any `DataSourceAdapter` bean named by neither
`dataprism.sources` nor the JSON catalogue's own source names — restoring
rule-1 enforcement task 54's subset relaxation had silently dropped, not
"guarantee-preserving" (task 54's own framing, which this task deliberately
does not repeat): it is the mechanism keeping an unreviewed source adapter
from reaching the MCP layer. `ConfiguredJsonSourcesAutoConfiguration`
publishes the catalogue's names as a plain `Set<String>` bean named
`dataPrismConfiguredJsonSourceNames`; `DataPrismAutoConfiguration` and
`DataPrismContractValidator` consume it via `ObjectProvider` with
`@Qualifier`. The unreachable `MISSING_AUDIT_SINK` arm (dead since task 67
wired `hash-chained`) stays a defensive guard with an accurate "unreachable
today" comment — judged correct, nothing further owed there.

Attempt 1 (rejected on review and test) wired the catalogue's names in as
`ObjectProvider<ConfiguredJsonSourceNames>`, a `data-prism-connectors-rest`
record type, in unconditional `@Bean` method signatures on
`DataPrismAutoConfiguration`, backed by a new `<optional>true</optional>`
Maven dependency from autoconfigure to connectors-rest. `data-prism-server`
declares connectors-rest at test scope only — the base distribution
deliberately never compiles against a connector, opting one in at runtime
via `-Dloader.path` — so the packaged server crashed at context refresh with
`TypeNotPresentException`. `<optional>true</optional>` cannot help: the
parameter type is compiled into the class file, and Spring's
autowire-candidate resolution calls `Method.getGenericParameterTypes()`,
resolving every type argument via `Class.forName` before
`getIfAvailable()` is ever reached — there is no empty provider, only a hard
failure. Blast radius was every deployment not bundling connectors-rest,
including an IT that loads a perfectly *reviewed* adapter via
`-Dloader.path`. Unit tests passed 22/22 regardless, because connectors-rest
sits on the autoconfigure test classpath; only `mvn verify`
(`ConfiguredJsonSourcesPackagingIT` and the server module's packaging ITs)
exposed the crash.

Attempt 2 publishes the names as a plain `Set<String>` instead — JDK-
resolvable on any classpath regardless of which connector is present — and
reverts the pom dependency entirely, so autoconfigure keeps no compile edge
to the connector module at all. Also pins that the published names equal the
registered adapters' own `sourceName()` values, which nothing previously
tied together. Squashed both commits into one before merging (unlike task
67's separate-commits precedent) because attempt 1's message describes an
approach whose code no longer exists in the final tree; keeping it separate
would have left a misleading commit in history for no offsetting benefit.

**The collision question was settled empirically, not argued.** A generic
`Set<String>` injection point sounds like it could be satisfied by any other
`Set<String>` bean in an application context, which for an allow-list would
be a rule-1 widening. Verified against real Spring contexts: a named bean
present alongside an unrelated `Set<String>` resolves only the intended one;
the named bean absent alongside an unrelated `Set<String>` resolves to null
(empty provider) — it does not fall back to the other bean. Two candidates
for the same name throw `NoUniqueBeanDefinitionException` (fail loud); none
leaves the provider empty (fail closed). The only way to subvert it is an
application deliberately defining a bean named
`dataPrismConfiguredJsonSourceNames` in the vendor's own namespace. A
core-owned marker type would be marginally stricter; the reviewer explicitly
recommended against attempting that, and the recommendation stands — do not
re-litigate this with a third attempt.

**Cost:** the bean-name contract between the two modules is now three
duplicated string literals with no shared constant to catch a typo at
compile time — unavoidable, since no compile edge is the entire point. A
typo fails closed (the allow-list narrows, a legitimate adapter is refused)
but confusingly, and is caught only by `ConfiguredJsonSourcesPackagingIT`
under `mvn verify`, not `mvn test`. That is the *same* blind spot that hid
attempt 1's crash — twice in one task, a real defect was invisible to `mvn
test` alone. Filed as a follow-up in `PLAN.md`: either a unit-level assertion
tying the three literals together, or a documented requirement that this
area be verified with `mvn verify` rather than `mvn test`. "The tests pass"
means less here than usual unless it was `verify`. Merged 2026-09-23, PASS +
APPROVE on attempt 2, onto `v0.3.0/audit-trail-and-nested-json`. Verifying
agents hit concurrent-build contention in the shared `~/.m2` inside this
task's own worktree and had to rerun in isolation before trusting a result —
the same hazard `docs/conventions.md:335` already documents.

## 2026-09-23 — Task 55: the quickstart images publish, and Compose pulls them by default

`compose.yaml`'s four services (server-with-extension, fixtures, issuer,
certs-init) no longer each carry a `build:` block Compose executes on plain
`docker compose up`; the from-source path moves to a new
`compose.build.yaml`, invoked with `docker compose -f compose.yaml -f
compose.build.yaml up --build`. `.github/workflows/publish-image.yml`
publishes all four as multi-architecture manifest lists under the same
GHCR namespace as the existing distribution image, on a `v*` tag, gated by
the identical `workflow_dispatch && refs/tags/v` guard on every
registry-touching step; new build steps are `--load`-only and their digest
files are written to their own `/tmp/digest-quickstart` directory so the
distribution image's own manifest assembly is untouched. Verified PASS
(tester) and APPROVE (reviewer) twice — once at `248fe7e`/`1c8d10e`, again
for the fix-pass commit `47567b3` — then merged onto
`v0.3.0/audit-trail-and-nested-json` as three separate commits (not
squashed: each is a distinct logical step and each message is still
accurate for its own change).

The fix pass (`47567b3`) closed a release-day landmine: the from-source
build path pinned `ARG VERSION=0.2.0` in all three jar-carrying Dockerfiles,
so the moment task 70 cuts the reactor to 0.3.0, the documented fallback
command for a reader who cannot pull images — `docker compose -f
compose.yaml -f compose.build.yaml up --build` — would fail at `COPY` on a
missing jar. Each Dockerfile now locates the one repackaged jar its own
module's `target` directory holds (`find ... -maxdepth 1 -name '*.jar' !
-name '*.original'`) and copies it to a fixed name, independent of the
reactor version. Verified by actually running `mvn versions:set
-DnewVersion=0.3.0` across the reactor, rebuilding successfully, and
reverting cleanly — not merely inspected.

Close-out review found and fixed two more defects before merging: six call
sites across `publish-image.yml` (three `--load`-only builds, three
push-by-digest builds) still passed `--build-arg VERSION=$VERSION` to
Dockerfiles that no longer declare that `ARG` — Docker only warns on an
unconsumed build-arg, so this was inert, but it read as live plumbing and
was removed. All three quickstart Dockerfiles' comments also credited `!
-name '*.original'` with excluding the spring-boot-maven-plugin's
repackage sibling; it does not, since `-name '*.jar'` alone already
excludes `*.jar.original` (it does not end in `.jar`), making the trailing
predicate a no-op. The `find` behaviour was already correct; only the
stated reasoning was wrong, and — since this same release already
rejected task 67 for carrying a claim that had gone false — the comment
was corrected rather than left to mislead the next reader, with the
predicate kept as a defensive no-op.

**What this does not close, stated plainly:** a full `docker compose up`
end-to-end run was not exercised on the merging machine — the usual
quickstart port was bound by an unrelated long-running process — though
all four images were confirmed to build from source and both compose
files resolve. The GHCR publish path itself remains argued from its
conditions, not exercised by a real `v*` tag push through Actions, the
same allowance task 40's own close-out used for the same reason.

**Cost:** none of the three commits needed rework; the two defects above
were both found and fixed during this close-out's own review pass, not
carried over as owed follow-ups. One piece of hardening is still owed and
recorded in `PLAN.md`: the `find` in each Dockerfile has no match-count
assertion, so it silently copies an arbitrary jar if a future change ever
produces two matches in one module's `target` — unreachable today, but a
`set -eu` plus a count check would convert a future silent-wrong into a
loud-fail.

## 2026-09-23 — Task 67: `dataprism.audit.sink=hash-chained` wired to `FileAuditSink`

The release's centrepiece. `dataprism.audit.sink: hash-chained` now produces a
`FileAuditSink` bean bound to the required `dataprism.audit.file-path`
property, so an operator who selects it gets a durable, append-only,
hash-chained audit file rather than tripping a later `MISSING_AUDIT_SINK` by
accident. Omitting the file path refuses at the same `DataPrismProperties`
validation phase as every other misconfiguration
(`MISSING_AUDIT_FILE_PATH`, naming the property); a configured path this
process cannot open — no parent directory, unwritable — refuses at startup
with `AUDIT_SINK_FILE_UNUSABLE` rather than degrading silently to no
auditing or surfacing on the first audited request. `slf4j` still produces
only `Slf4jAuditSink`, never both. `PrivacyExtensionPoints` gained the new
`@Bean`'s row. Because task 72 merged first, this is the first durable
hash-chained audit file ever written under the nineteen-field hash
(`timestamp` and `sourceSystems` included) from its very first record —
nothing to migrate, no earlier chain invalidated. That ordering was the
point of sequencing 72 ahead of 67, and it held. Verified PASS (tester) and
APPROVE (reviewer) on attempt 2; merged onto
`v0.3.0/audit-trail-and-nested-json`, squashing the wiring commit and its
attempt-2 correction into one so history does not carry the corrected
commit's false claims.

**What this does not close, stated plainly so it is not oversold:** the
trail is durable and tamper-evident against an outside forger. It does not
resist the operator — `AuditEventHash` is unkeyed SHA-256, so anyone with
write access to the file can recompute the whole chain. That gap is
recorded in `docs/architecture.md` and `PLAN.md` and deliberately
deprioritised by the owner. Nothing here should be read as, or later
rewritten to say, that the audit file is tamper-proof, immutable, or
evidence against the operator.

**Cost — attempt 1 was rejected on review, and it is worth recording why,
honestly: the wiring was correct throughout, both times.** It was rejected
because two claims it carried had gone false while it sat verified-but-
blocked on a base that moved beneath it — the PASS/APPROVE had been earned
against base `36ee57d`, and five tasks (66, 71, 72, 73, 74) merged under it
before it was re-verified:
- Its javadoc claimed the response mapper leaks a sink's raw exception
  message to the client and cited `AuditSinkFailureAbortsResponseTest` as
  proof. Task 74 had closed exactly that, and the cited test now asserted
  the inverse — a false security claim citing its own refutation.
- `HashChainedAuditSinkTest` replayed the hash chain by hand on the stated
  grounds that task 66 was unmerged. Task 66 had merged; `AuditChainVerifier`
  existed and the acceptance criterion asked for it to be used.

Attempt 2 fixed both claims, switched the test to
`AuditChainVerifier.verify(file)`, added the missing test for the
`AUDIT_SINK_FILE_UNUSABLE` refusal — proven by mutation that swallowing
`OpenFailedException` and falling back to `Slf4jAuditSink` turns the test
red — and stopped discarding `OpenFailedException`'s cause: it is now
logged server-side at the catch site (the same sanctioned "catch block logs
the object it caught" exception `docs/conventions.md` already recorded for
two `data-prism-mcp` tools), while the thrown `DataPrismConfigurationException`
message stays fixed and path-free.

**The general lesson, worth carrying forward: a PASS expires when its base
does.** Task 67 sat verified against a base that moved five tasks in five
merges before it was re-verified, and two of its claims did not survive the
move. Task 55's held worktree is in the same position as this was written —
verified against a base that has since moved — and needs the same
re-verification before anything is recorded against it, not a re-merge on
trust.

**Two follow-ups recorded durably, not fixed in scope of the tasks that own
them:**
- `docs/conventions.md:62`'s "deliberate, reviewed exception to no `catch`
  block logs the object it caught" paragraph named only
  `GetEntityContextTool` and `CompareEntitySourcesTool`. This task's
  `dataPrismHashChainedAuditSink` bean is a third site doing the same
  thing, so the paragraph is rewritten to state the rule ("sanctioned
  wherever a caught exception could disclose server-side detail that must
  not reach the client-visible exception") with the sites as illustrations
  rather than the exhaustive gate — this is the second time the list needed
  widening, and enumeration does not scale.
- `dataprism.audit.file-path` and `AUDIT_SINK_FILE_UNUSABLE` appear nowhere
  in `docs/`, joining `PLAN.md` follow-up item 8's existing gap
  (`docs/configuration.md` has no `AUDIT_SINK_BEAN_REQUIRED` entry either).
  Item 8 is extended to name both concretely; both remain owned by
  tasks 59/62, not fixed here.

Minor fixes folded into the squashed commit: an unused `import java.util.List`
left in `HashChainedAuditSinkTest` after the hand-rolled replay was deleted,
and `DataPrismAutoConfigurationTest`'s `AUDIT_SINK_FILE_UNUSABLE` javadoc,
which called the startup refusal message "client-visible" when its only
audience is the operator's console at startup — no MCP client exists yet at
that point.

Also recorded, not fixed here: the generic `MISSING_AUDIT_SINK` arm in
`DataPrismContractValidator` is now unreachable dead code — `validate()`
admits only three sink values, `approved-sink` takes task 73's specific
arm, and `slf4j`/`hash-chained` always resolve a bean now. Harmless; owned
by task 69.

## 2026-09-23 — Task 71: pseudonym discriminator widens from 20 to 40 bits, and `ADDRESS` gains one

`HmacSyntheticGenerator`'s discriminator now derives 40 bits from eight
distinct digest bytes (`d[i] & 0x1F` per Crockford base32 character) instead
of 20 bits from one masked word, rendered as eight characters instead of
four — matching the width `HmacValueTokenSource.token` already used, so the
two generators agree. `ADDRESS`, which previously rendered no discriminator
at all (a pool of 200 x 24 x 24 = 115,200 distinct values, a 50% collision
chance around 400 subjects), now carries the same tag every other namespace
does. `PseudonymisationVersion`'s compact constructor gained a digest-length
guard, raising `InvalidAlgorithmException` with stable codes
(`pseudonymisation.algorithm-digest-too-short`,
`pseudonymisation.algorithm-unavailable`) for a MAC algorithm too short for
the generator's own reads — `HmacMD5` (16 bytes) and `HmacSHA1` (20 bytes)
are both now rejected at construction rather than surfacing an
`ArrayIndexOutOfBoundsException` at `address()`'s `unsigned(d, 20)` read
against a digest that short. Both golden-vector files were regenerated under
the dated exception at `docs/plan/PLAN.md:739-761` (grep "Owner decision,
recorded 2026-09-22"); `PseudonymisationVersion.version` deliberately stays
at `v1`. Pseudonym literals in `docs/tools.md`, `docs/agents/stdio.md` and
`docs/agents/remote-http.md` were recaptured from real runs against the
fixture server, per task 47's precedent. Verified PASS (tester) and APPROVE
(reviewer); merged onto `v0.3.0/audit-trail-and-nested-json`.

This closes a defect (the `ADDRESS` collision floor) and a latent crash path
(the digest-length read), both found by the repository owner in review, not
by the planning process that scoped the rest of v0.3.0.

**No collision-resistance claim is made here, and none should be added
later.** These remain HMAC-derived synthetic identities; widening the
discriminator reduces collision probability substantially, it does not make
collisions impossible. The reviewer confirmed the javadoc no longer claims
collisions inside a scope "stop being a practical concern" at the new width
— replace it with a claim of degree, not certainty, if it is ever touched
again.

**Cost:** the commit body's colliding-pair literals for the 20-bit mutation
proof are not reproducible constants — when the tester independently
mutated the mask back to `0xFFFFF` and the width back to four characters, it
reproduced real collisions at the same subject volumes but different pairs
for the tag-is-the-whole-pseudonym namespaces, because the exact pairs
depend on precisely how the mutation is written, not just its width. Only
the `ADDRESS` pair (`subject-300`/`subject-446`) matched exactly across
independent mutations, because that branch's non-tag content was already
fixed and identical, so the tag was the only degree of freedom left. Treat
any pair cited in a commit body as illustrative of a reproduction, not as an
expected value to assert against.

A real but non-firing race was flagged during verification, not fixed here,
and is worth keeping rather than losing:
`AuditSinkFailureAbortsResponseTest`'s own javadoc documents a JVM-wide
default-`SSLContext` singleton race against `McpHttpEndToEndTest` (and
`ConfiguredJsonNestedHttpTest`) when they share a surefire fork. The
implementer reported it as a flake; the tester ran
`data-prism-integration-tests` three times plus both pairwise test
orderings — five runs, all green — and could not reproduce it, consistent
with the documented mitigation (each test using an explicit `SSLContext`
rather than the implicit default) holding in practice. Recorded as follow-up
item 9 in `docs/plan/PLAN.md` so a future firing finds this note instead of
rediscovering the race.

## 2026-09-23 — Task 74: a sink's exception no longer reaches the MCP client verbatim

`GetEntityContextTool` and `CompareEntitySourcesTool` each caught nothing
around their `audit.record(...)` call sites, so an `AuditSink` that throws at
record time (correctly aborting the response, per task 63) let its own
exception message travel out through the MCP SDK's rendering and reach the
client as an `McpError`. With task 67 wiring `dataprism.audit.sink:
hash-chained` to `FileAuditSink`, that message can be `PoisonedException`
naming the configured audit file's server-side path — a filesystem-path
disclosure to whatever model is on the other end of the MCP session, in a
product whose premise is controlling what reaches that model. Both call sites
now catch only the audit-record failure and rethrow a new
`AuditUnavailableException` carrying a stable code, `AUDIT_UNAVAILABLE`, with
no text derived from the caught exception — not its message, not its class
name, not its cause's message.

The caught exception is kept for the server-side log via `addSuppressed`,
deliberately not as a `cause`. That distinction is load-bearing, not stylistic:
the MCP SDK's `McpError.aggregateExceptionMessages` walks the `getCause()`
chain into the client-visible `data` field, so a plain cause wiring would carry
the sink's path back out exactly the way `addSuppressed` does not. Proven by
mutation — restoring a normal cause turns the disclosure test red, with the
temp file's path visible in `data`, and reverting to `addSuppressed` turns it
green again. A new case in `AuditSinkFailureAbortsResponseTest` wires a real
`FileAuditSink` over a real temporary file, poisons it so `record(...)` throws
the path-naming `PoisonedException`, drives the same denial through the real
booted MCP transport, and asserts neither the temp directory nor the file name
appear anywhere in the `McpError` the client observes. The abort itself is
unchanged and re-asserted: no new `catch` returns a result, logs and
continues, or lets an unaudited decision reach the client; the paired
non-throwing-sink case still returns an ordinary `isError` result with the
sink recorded.

Closes the hard precondition on tasks 62 and 59 recorded when task 67 merged:
neither may document `dataprism.audit.sink: hash-chained` until a sink's
exception cannot disclose a server path to the client, and it now cannot.
Also unblocks task 67 itself, whose reviewer held it PASS/REQUEST CHANGES on
bookkeeping pending exactly this and task 73 (below). Verified PASS (tester)
and APPROVE (reviewer); merged onto `v0.3.0/audit-trail-and-nested-json`.

**Cost:** the correct fix location was already settled by two prior
reviewers (the response-mapping boundary in the two tools, not
`FileAuditSink`, which is correct as written), so this task's own cost was
proving the `addSuppressed`-vs-`cause` distinction rather than finding it —
the SDK's cause-chain walk is not obvious from the tool code alone, and would
have reopened the same disclosure silently if assumed rather than mutated.
Left as a recorded exception rather than a defect: `GetEntityContextTool` and
`CompareEntitySourcesTool` now call `LOG.error(msg, auditFailure)`, which
`docs/conventions.md`'s "no `catch` block logs the object it caught" rule
forbids in its literal form. Sanctioned here because the requirement is
exactly "keep full detail server-side, disclose none client-side" — recorded
as a named exception in `docs/conventions.md` so a future privacy-log scan
does not flag it as a leak or "fix" it back into one. A second gap surfaced
but not closed here: `docs/configuration.md` will have no entry for task 73's
new `AUDIT_SINK_BEAN_REQUIRED` code until tasks 59/62 add one — filed as
follow-up item 8 in `docs/plan/PLAN.md`.

## 2026-09-23 — Task 73: `AUDIT_SINK_BEAN_REQUIRED` names the cause instead of the symptom

`dataprism.audit.sink=approved-sink` passes `DataPrismProperties.validate()`
by design — it is the contract for "this deployment supplies its own
reviewed `AuditSink` bean" — but previously refused later, at
`dataPrismContractValidator` construction, with the generic
`MISSING_AUDIT_SINK`, a code shared with the unrelated absent-or-blank
`dataprism.audit.sink` property case and naming the symptom ("no bean") not
the cause ("this value requires you to supply one"). `DataPrismProperties`
gained a named `APPROVED_SINK` constant with javadoc stating the contract, and
`DataPrismContractValidator` now raises a new code, `AUDIT_SINK_BEAN_REQUIRED`,
whose message contains the literal `dataprism.audit.sink=approved-sink` and
names the bean type required, precisely when that configured value reaches
the bean-absent branch. `MISSING_AUDIT_SINK` is retained, unchanged, for the
absent-or-blank-property case at `validate()` and pinned there by its own
test, so the two failures stay distinguishable in a dashboard.

The split is value-based — an equals check against `APPROVED_SINK` — rather
than "anything reaching the bean-absent branch is `approved-sink`", checked
against `DataPrismAutoConfiguration` as merged: `hash-chained` reaches the
same branch too, until task 67 merges and gives it a bean. An operator who
has configured `hash-chained` is therefore never told to fix `approved-sink`.
Verified forward: once 67 lands, `hash-chained` gains a bean, stops reaching
the bean-absent branch, and this logic needs no change. All eight fixtures
task 67's reviewer named — `ServerStartupTest`,
`ConfiguredIdentityResolverTest`, `ModelDescriptorsConfigurationTest`,
`PrivacyExtensionPointsTest`, `SharedReadBudgetTest`,
`FixtureDevelopmentRefusalTest`, `ServerSecurityBoundaryTest`,
`StarterStartupFailureTest` — still configure `approved-sink` and still
exercise the path each was written for; none dropped the line to pass.
`DataPrismContractValidatorTest` gained a direct pair: the refusal asserted
with a bean absent, and its sibling asserting no exception with a bean
present, so the first cannot pass for an unrelated reason. This is the task
task 67's reviewer required filed before recording 67 done — it now is.
Verified PASS (tester) and APPROVE (reviewer); merged onto
`v0.3.0/audit-trail-and-nested-json`.

**Cost:** none of substance in the code — the reachability question the task
brief flagged as the one thing to verify before renaming (whether
`approved-sink` is the *only* accepted value reaching the bean-absent branch
post-67) was confirmed false rather than assumed, which is why the split
stayed value-based instead of "else branch = `approved-sink`". Left owed, not
closed here: `docs/configuration.md` has no entry naming
`AUDIT_SINK_BEAN_REQUIRED`, so `DataPrismConfigurationFailureAnalyzer`'s
existing pointer at that document is a dead end for an operator who hits this
refusal today — named explicitly for tasks 59/62 in `docs/plan/PLAN.md`
rather than left as a general reminder.

## 2026-09-23 — Task 72: `timestamp` and `sourceSystems` brought inside the audit hash

`AuditEventHash.compute` now joins nineteen fields instead of seventeen,
adding `timestamp` (rendered `Instant.toString()`, matching the durable
`AuditRecordFormat` encoding) and `sourceSystems` (sorted before joining,
exactly as `rejectedArguments` already was). `AuditRecorder.record` reads the
clock exactly once and reuses that single `Instant` for both the computed
hash and the constructed event, so a record cannot carry a hash computed
against a different instant than the one it stores. Verifier/CLI limitation
text and javadoc updated from "seventeen" to "nineteen"; the CLI no longer
tells a reader that a backdated record verifies clean. `AuditRecorderTest`'s
pinned literal moved from `63b5da37...` to `323972fe...`, recomputed
independently rather than copied from the implementation's own output.

Closes the *lazy*-edit gap task 66's own limitation text flagged: a
`timestamp` or `sourceSystems` value altered in place on disk is now detected
as a chain break, and each record is self-consistent with its own stated
time. **It does not close, and was never meant to close, the operator gap.**
The chain is still unkeyed SHA-256; an operator who can write the file holds
no key and can recompute every hash after any edit, and the result verifies
perfectly. That gap is recorded in `docs/architecture.md` and stays open by
explicit owner decision — nothing in this entry, or in the code it describes,
should be read as narrowing it.

Landed deliberately in this order: no durable hash-chained audit file exists
yet, since task 67 (which wires `dataprism.audit.sink: hash-chained` to a
real bean) had not merged. Widening the hash today invalidates nothing;
widening it after 67 merges would invalidate every chain already written.
Task 72 was sequenced ahead of 67 in the merge order specifically to satisfy
that ordering constraint, which is now satisfied. Single commit, `43badb8`,
fast-forward merge onto `v0.3.0/audit-trail-and-nested-json` (no rebase or
conflict resolution needed — the branch was already even with the
integration branch's tip). Verified PASS (tester) and APPROVE (reviewer)
before merge.

**Cost:** none of substance — a clean, narrowly-scoped diff against a task
file that had already settled the hard questions (nineteen-parameter overload
kept instead of collapsing to the `AuditEvent`-only form, single clock read,
rendered forms pinned as ISO-8601/sorted-join) at spike time. The one
reviewer follow-up was documentation, not code: task 66's own HISTORY entry
had described the seventeen-field hash and the "backdated record verifies
clean" behaviour in a way that, left alone, would have read as still true;
corrected above to mark it superseded.

## 2026-09-23 — Task 66: the offline audit-chain verifier CLI, after four attempts each relocating the same defect

Ships an offline CLI that replays each writer's per-`instanceId` audit hash
chain and reports what it finds, reusing `AuditEventHash` rather than
re-deriving the canonical join. Five exit codes: 0 intact, 1 unreadable
input, 2 break detected, 3 possibly-in-flight tail, 4 structural anomaly —
4 never returned together with 2, and the report prints every finding
regardless of which code is returned. It distinguishes four ordinary failure
modes v0.3.0 wave 1 discovered, each of which resembles tampering and none of
which is: a torn trailing record with no newline; a mid-file field-count
error where a restarted sink appended after a surviving fragment; a
duplicate sequence number from a sink-contract violation; and a new writer
starting at `GENESIS` partway through the file, an ordinary process restart
because chains are per-writer. At merge time it printed a limitation on every
path including `--help`, naming the seventeen fields `AuditEventHash` covered,
stating that `timestamp` and `sourceSystems` were excluded so a backdated
record verified clean, and stating that it cannot resist an adversary with
write access because the hash is unkeyed SHA-256 and the whole chain is
recomputable. Merged onto `v0.3.0/audit-trail-and-nested-json`. **Superseded
the same day by task 72** (below), which widened the hash to nineteen fields,
folding `timestamp` and `sourceSystems` in; the backdating gap this entry
describes no longer exists. The unkeyed-SHA-256/operator-recomputable
limitation stands unchanged — that gap was never in scope for either task and
remains open.

**Cost:** four attempts, and every rejection was the same defect relocated —
the tool asserting benignity it could not support. Attempt 1: a first-seen
writer skipped the link check without asserting `previousHash == GENESIS`,
so deleting a writer's first two records printed "intact", exit 0; the
limitation also claimed to detect "an edit of a record already written" when
the hash covers neither `timestamp` nor `sourceSystems`. Both probed against
real files. Attempt 2 fixed both, then reintroduced the same outcome behind
a `precededByAnomaly` exemption added so a pre-existing acceptance test would
keep passing: the GENESIS check was suppressed whenever the preceding line
produced any anomaly. Two agents independently reproduced three attacks —
a head deletion masked by one 13-byte junk line reported "intact ... not
tampering" at exit 4; the flag was file-global and type-blind so writer A's
anomaly suppressed writer B's break; a fully forged writer with a
self-computed `eventHash`, preceded by one malformed line, reported "intact".
Cost to an attacker: one appended line. Attempt 3 removed the exemption; all
three attacks then reported correctly, but was rejected because exit 4's
`--help` text still documented it as "structural non-tampering anomaly", an
enumeration excluding the new outcome and an adjective contradicting the
finding's own text — a compliance reader consulting `--help` was told the
code meant benign, and the test pinning that string was protecting the
defect. Attempt 4 fixed the wording and was approved.

Two rulings worth carrying forward. First, the severity split is deliberate
and must not be "fixed": a non-`GENESIS` start with no preceding anomaly is a
break (exit 2); with one it is a structural finding (exit 4). A single junk
line downgrades 2 to 4 on an otherwise identical deletion — ruled acceptable
because the benign restart-after-torn-write legitimately produces a
non-`GENESIS` start (routing all of them to exit 2 would report an ordinary
operator restart as tampering), and because the downgrade buys an attacker
almost nothing when the unkeyed hash lets them reach exit 0 anyway. In the
reviewer's words: the exploit is not the number. Second, what holds the line
against regression is not a `doesNotContain("non-tampering anomaly")`
literal — that would miss a reworded benign claim — but a required "cannot
be ruled out" substring, which any future edit asserting benignity would
have to delete first.

Two items left open, not this task's to fix: `AuditChainVerifierCli.java:38`'s
`EXIT_STRUCTURAL_ANOMALY` javadoc still reads "a known non-tampering
structural anomaly", the phrasing the printed help just dropped —
source-only, invisible to a compliance reader, but the same claim living on
in a comment. And a process note: attempt records appended to a task file in
the main checkout are not visible in a worktree created earlier, since the
worktree holds its own copy from its branch point — an implementer working
in a worktree read a stale task file this cycle. Briefs must restate defects
inline, or records must be written into the worktree too.

## 2026-09-22 — v0.3.0 wave 2 (tasks 61, 65): nested JSON proven through the real MCP transport, and the file sink's PII scan closed after an empty-derivation hole

Task 61 proves the nested-catalogue path (task 60) through the real MCP
HTTP/SSE transport rather than trusting the parser alone: it boots a real
`ResourceServerApplication` on an ephemeral port and drives it with the MCP
SDK's own `McpSyncClient` over `HttpClientStreamableHttpTransport` — real
Accept negotiation, real SSE frame parsing — against a real mTLS HTTPS
upstream with `keytool`-generated material in a `@TempDir`. Asserts the
successful nested scrub plus all three task-60 refusals
(`NESTED_LEAF_NOT_SCALAR`, `NESTED_FIELD_NOT_STRUCTURED`, `UNKNOWN_FIELD`)
by stable code string, with the raw fixture values proven absent. Config
loads through the production `ConfiguredJsonSourcesInitializer`; the only
stubs are `JwtDecoder` and `HmacKeyReferenceResolver`, both orthogonal to
nesting and already precedented. The reviewer confirmed every value asserted
absent is genuinely present in its fixture, and the scalar-at-a-nested-field
test runs under `profile=DEFAULT`, where non-sensitive leaves return
verbatim — so if task 60's fail-open ever returned, the raw value would
appear literally and the assertion would fire. No literal pseudonym is
pinned anywhere, deliberately, so task 71's discriminator widening will not
break it. Merged 2026-09-22.

Task 65 shipped the file sink's PII scan, keeping `docs/architecture.md`
boundary 7 enforced now that `FileAuditSink` is a second sink: a real
integration flow through a real `FileAuditSink` to a real file, scanning
that file's bytes. Took two attempts. Attempt 1 (tester PASS, reviewer
REQUEST CHANGES) had `BANNED_VALUES` consumed only by the main leak test
while the non-vacuity companion used its own literal, so an empty derivation
would have passed green scanning for nothing — the eighth assertion-that-
cannot-fail counted in this repository. Attempt 2 added the non-empty-plus-
known-values guard (character-for-character the `PiiLogScanTest` reference),
tightened "at least one record" to require an ALLOW line with a populated
`subjectPseudonym`, and replaced a hand-enumerated component list with
reflection over `AuditEvent.class.getRecordComponents()`, throwing on any
unsupported type so a future component fails loudly instead of going
unscanned. Verified independently: reflection scans exactly the same 18
components the hand list did; the guard catches a shrunken-but-non-empty
derivation on its `.contains` assertion, not merely an empty one; both
attempt-1 non-vacuity mutations (a raw value through `subjectPseudonym`,
and through `sourceSystems`) still turn it red after the refactor. Merged
2026-09-22, task file retired.

Wave 2 also ran 66 (audit chain verifier CLI) and 67 (wire `hash-chained`),
neither merged here. Every one of the four passed its own tests; three of
four were rejected on review — the wave's lesson, matching wave 1's: a
green suite is evidence an implementer believes it finished, not that it
did. 66 attempt 1 reports "intact" for head deletion (a first-seen writer
skips the link check without asserting `previousHash == GENESIS`), and its
limitation text claims to detect "an edit of a record already written" when
`AuditEventHash` covers neither `timestamp` nor `sourceSystems` — both
probed against real files, held for attempt 2, task file kept with the
attempt-1 record. 67 was PARTIAL by its own report (5/7), stopping at its
`Owns` boundary rather than widening into eight test files outside it; its
reviewer judged the remaining gap inelegance rather than a defect, and held
it on bookkeeping grounds — see `PLAN.md`'s wave-2 follow-up items.

**Cost:** the closing-out session's own verification, run without `clean`,
hit a stale incremental-compile artefact (`NoClassDefFoundError` on
`MutualTlsRestClientsHttpsTest$1`) on a full reactor `verify` — pre-existing,
not introduced by 61, but it means a plain `verify` in a dirty tree is not
trustworthy; `clean verify` is. Also found: `AuditFilePiiScanTest`'s matcher
(plain `String.contains`) has already drifted from `PiiLogScanTest`'s
token-boundary lookaround match, even though both derivations are still
byte-identical — recorded as its own follow-up rather than fixed here, since
sharing one matcher needs `PiiLogScanTest`, which task 65 does not own.

## 2026-09-22 — Task 60: one level of named nested JSON catalogues, after three attempts and a task-file amendment

An operator with a flat-but-for-one-level JSON API can now protect it in
YAML without writing Java. A field gains a fourth shape, `nested: <name>`,
pointing at an entry in a top-level nested-catalogues map whose own fields
use the same three-shape vocabulary that flat catalogues already have. No
dotted paths, no JSONPath, no wildcard descent, no inferring structure from
the wire — the reviewed artefact stays the operator-authored, startup-
validated catalogue, and `data-prism-core` is unchanged, the binding
constraint. `subject-json-path` is untouched; nested objects never carry
their own subject. The descend key is a bounded pool of 16 pre-declared,
package-private, final marker classes assigned per source, with a
fail-closed startup refusal naming the source when it declares more
catalogues than the pool holds. Ordinals are a pure function of the sorted
catalogue-name set, not of YAML declaration order or map iteration order.
Merged 2026-09-22, closing the last open task in v0.3.0 wave 1. Post-merge
full-reactor `mvn -B --no-transfer-progress clean verify`: BUILD SUCCESS, 19
modules, 1018 tests, 0 failures, 0 errors.

**Cost:** three attempts, and the task file's own acceptance criteria had a
gap the first attempt's tester could not have caught.

Attempt 1 (tester PASS, reviewer REQUEST CHANGES) shipped a fail-open, the
most serious defect class in this product: a `nested:` field was
constructed with `"nested catalogue " + name` as its `nonSensitiveReason`,
so `ProfilePrivacyPolicyResolver` returned `PASS_THROUGH` unconditionally;
the shape guard's `isObject`/`isArray` check had no `else`, so a scalar
there was skipped, and `SourceValues.descend` skipped it too — the engine
fell through to `scalar()`. A response carrying
`{"id":"C1","address":"123-45-6789"}` against a `nested: address` catalogue
emitted that SSN-shaped value verbatim under every profile including the
strictest. The task file's own acceptance criteria only required refusing a
response nesting *deeper* than declared and never mentioned shallower, so
the attempt-1 tester passed the branch having probed only the specified
direction — the gap was in the contract, not only the code, and the file
was amended in the attempt-1 record rather than just the implementation.
Attempt 1 also satisfied "do not change data-prism-core" by generating
classes at runtime via `MethodHandles.Lookup.defineHiddenClass`, the
approach an architect spike had explicitly rejected in advance as "worse
than the problem it solves". No automated rule caught it —
`PRIVACY_MODULES_DO_NOT_MUTATE_OBJECT_GRAPHS_REFLECTIVELY` does not scope to
`connectors` and its predicate names `findGetter`/`findSetter`/
`findVarHandle`/`unreflect*`, not `defineHiddenClass` — and the full build
including ArchUnit passed regardless. The reviewer's concrete evidence: a
privacy decision (descend or not) keyed on an object with no stable name or
auditable identity, leaking into operator-facing output because core's
`UNKNOWN_FIELD` interpolates `type.getName()`, rendering as
`...Template/0x00007f...`, a different string every run.

Attempt 2 (tester PASS, reviewer REQUEST CHANGES) closed the fail-open and
replaced the hidden classes with the slot pool, but two defects survived.
Ordinals were assigned by iterating a `Map.copyOf` keySet, whose iteration
order is randomised per JVM — one run refused naming `Slot0`, the next
`Slot1`, for identical input, defeating the entire reason the slot pool
replaced the hidden classes (cross-run stability). The attempt-2
determinism test was shaped like the bug: it parsed the same catalogue
twice inside one JVM, which cannot observe per-JVM randomisation. Separately,
a `nonSensitive:` reason beginning with the reserved nested-pointer prefix
was silently mistaken for a nested pointer: the field was rewritten to
carry the token and became descendable, so a scalar there refused with a
code unrelated to anything the operator wrote.

Attempt 3 (PASS + APPROVE) made ordinals a pure function of the declared
name set — sorted into natural order before minting, so neither YAML
declaration order nor map iteration order reaches the assignment — and
refused the reserved prefix at startup, naming source and field. The
determinism test now forks genuinely separate JVM processes, proven by the
implementer removing the sort and watching it fail; an independent tester
ran its own probe across eight separate JVM processes in two declaration
orders and got identical mappings. Two previously safe-by-construction,
untested properties are now pinned with executed mutation proofs by both
implementer and tester independently: cross-source slot sharing (two
sources whose same-ordinal catalogues declare different field sets each
scrub against their own, and a field from one refuses as `UNKNOWN_FIELD` in
the other) fails when the resolver's per-source snapshot is made static.

**Durable caveats, load-bearing for tasks 62 and 69:**
1. The fail-open is fenced, not structurally removed. `nested:` fields still
   carry a `nonSensitiveReason`, so core would still resolve `PASS_THROUGH`
   for a scalar there; it is fenced by
   `ConfiguredJsonNestedLeafShapeGuard` running before `engine.scrub`. Two
   reviewers traced every construction site and confirmed no path bypasses
   it — the only resolver constructor takes the whole `ConfiguredJsonSource`.
   Any future path that hands a `ConfiguredJsonFieldMetadataResolver` to
   `JsonTreeScrubbingEngine` without calling the guard first reopens it.
2. Ordinals are per-source and assigned over sorted names, so adding an
   alphabetically-earlier catalogue shifts every later slot name. Task 69
   must read names off `nestedCatalogues()` and never re-derive slots.
3. Core's `UNKNOWN_FIELD` message interpolates the slot class name
   (`ConfiguredJsonNestedCatalogueSlot0`), not the operator's catalogue name
   — the path component does carry e.g. `address.country`, but operator
   documentation (task 62) must explain the slot-to-catalogue mapping.
   Closing this fully needs a core change that was out of scope here.

## 2026-09-22 — v0.3.0 wave 1 (tasks 63, 64, 68): the audit chain's write ordering fixed, a durable file sink shipped after three attempts, and a bean-classification escape hatch closed

Task 63 stops `AuditRecorder` from advancing `previousHash` before
`sink.record` succeeds: a throwing sink used to leave the in-memory chain
head past an event that was never durably written, so the next successful
write chained against a hash for a record that does not exist. Now the
sequence counter and `previousHash` only advance once the sink returns, and a
throwing sink rolls the recorder back to byte-identical prior state. The
canonical hash join moved into a new public `AuditEventHash`, verified
byte-identical to `main`'s old inline join by both tester and reviewer
independently, for task 66 to reuse. A real-HTTP integration test now pins
that a throwing `AuditSink` aborts `get_entity_context` rather than returning
data, paired with a non-vacuity test proving the same denial through a
non-throwing sink returns an ordinary error instead — turning an accidental
fail-closed (nobody had wrapped `audit.record` in try/catch) into an
explicit, tested guarantee.

Task 64 ships `FileAuditSink`: one file, append-only, fsync per record, no
rotation, plus `AuditRecordFormat`, an escaped one-line-per-event format that
round-trips every `AuditEvent` component. Task 68 classifies the
`dataPrismPassThroughIdentityResolver` bean task 53 had placed on a nested
`@Import`ed configuration class specifically to dodge
`AutoConfiguredBeanClassificationTest`'s sweep, and widens that sweep to walk
nested and `@Import`ed classes recursively — proven non-vacuous by a canary
`@Bean` planted inside the real nested class, which produced three failures
before the fix and disabling the recursive walk turning the test red two
separate ways. The overstated javadoc claiming `@ConditionalOnBean`
visibility required the nested placement was corrected to the real reason
(`@ConditionalOnMissingBean` plus bean-definition ordering).

**Cost:** two of the four wave-1 tasks merged first time (63, 68); task 64
took three attempts, and a fourth wave-1 task (60, nested JSON catalogues)
was still in rework at its third attempt when this wave closed and does not
merge here.

Three defects in this wave were concealed by a green suite, a passing
ArchUnit run, and self-reported full acceptance, each found only because a
reviewer judged a mechanism instead of confirming it, or a tester probed a
direction nobody had specified:

- Task 64 attempt 1: `escape(null)` NPE'd, so any `AuditEvent` with a null
  component threw out of `record()` — reachable today via
  `GetEntityContextTool` auditing a null `entityType` for a missing argument
  from an unauthenticated caller, exactly the event an audit trail exists to
  capture. Fixed with unforgeable `NULL_TOKEN`/`EMPTY_SET_TOKEN` sentinels
  (`escape()` only ever emits a backslash followed by `\`, `n`, `r`, `f` or
  `s`; `decode` compares with `equals`, not `startsWith`), survived an
  adversarial forging harness.
- Task 64 attempt 2: a short write that threw left a fragment in the page
  cache; the next successful record appended directly after it, and
  `force(true)` made the concatenation durable as one newline-terminated
  line — a field-count error **mid-file**, the false tampering signal the
  `\n`-termination contract had just been added to prevent. Fixed by
  poisoning the sink on any write *or* force failure (once `record()` has
  thrown, the class cannot know the channel's state is sane, and IOException
  behaviour is unspecified across platforms) — proved with a `FileChannel`
  subclass that writes five bytes then throws without closing itself, so the
  OS does not rescue it.
- Task 60 (not merged here, still in rework) attempt 1: a fail-open where a
  scalar arriving where the catalogue declared `nested:` was marked
  non-sensitive and emitted verbatim under every profile — an SSN-shaped
  value reaching the model raw. The task file's own acceptance criteria had
  the gap: it required refusing a response nesting DEEPER than declared and
  never mentioned shallower, so the attempt-1 tester passed the branch
  because it probed only the specified direction.
- Task 60 attempt 2: slot ordinals assigned from a `Map.copyOf` keySet, whose
  iteration order is randomised per JVM — defeating the entire reason the
  slot pool replaced runtime-generated hidden classes (cross-run stability).
  The test could not catch it because it parsed twice inside ONE JVM; the
  test was shaped like the bug.

A pattern worth naming for task 66 (the audit chain verifier): four separate
ordinary failure modes in this wave produce output that looks like
tampering — a torn trailing record, a mid-file concatenation after a short
write, a post-restart append after a fragment, and a duplicate sequence
number under a write-then-throw sink. Three are now closed; the fourth
(below) is a documented operator responsibility. Task 66's verifier must
distinguish all of them from genuine tampering, and its task file was written
before any of this was known.

Also worth recording: task 60 attempt 1 satisfied the binding constraint "do
not change data-prism-core" by generating classes at runtime via
`MethodHandles.Lookup.defineHiddenClass` — the approach an architect spike
had explicitly rejected in advance. No automated rule caught it:
`PRIVACY_MODULES_DO_NOT_MUTATE_OBJECT_GRAPHS_REFLECTIVELY` scopes to
`..core..`, `..pseudonymisation..`, `..validation..`, `..orchestration..` —
`connectors` is not in scope — and its `methodHandleFieldAccess()` predicate
names `findGetter`/`findSetter`/`findVarHandle`/`unreflect*` but not
`defineHiddenClass`.

Follow-ups recorded to `docs/plan/PLAN.md`'s unscheduled open items rather
than fixed here:

1. `FileAuditSink`'s poison is per instance: after a torn write an operator
   restarts, the new sink opens `APPEND` on the same path, and its first
   record lands directly after the fragment, recreating the concatenated
   mid-file line. Closing it needs inspecting the file's last byte at open,
   deliberately left an operator responsibility this release — not a defect,
   but must be written down for task 66.
2. Tasks 63 and 64's contracts now interlock (63's rollback-on-throw, 64's
   poisoning) and the reasoning depends on chains being per-writer with a
   fresh `instanceId` per process (`docs/architecture.md` §A6). Re-establish
   the interlock if either changes.
3. `AuditSink`'s own javadoc still says nothing about the all-or-nothing
   requirement the recorder's rollback implicitly imposes — it lives only in
   `AuditRecorder`'s javadoc and task 64's (now retired) task file.
4. `AuditRecorder` catches `RuntimeException` but not `Error`; a sink
   throwing `AssertionError` or OOM leaves the sequence consumed. A gap, not
   corruption.
5. `FileAuditSink` catches `IOException` and `RuntimeException` but an
   `Error` from inside the write loop escapes unpoisoned.
6. `AuditSinkFailureAbortsResponseTest` pins the sink's raw exception message
   reaching the MCP client. With the file sink that message would name a
   server filesystem path — a disclosure to a client in a product whose
   premise is controlling what reaches the model. Two reviewers agreed the
   disclosure originates in the propagation path that maps a sink exception
   into an MCP response, not in the sink. Fix it there, before task 67 wires
   the sink.
7. `PRIVACY_MODULES_DO_NOT_MUTATE_OBJECT_GRAPHS_REFLECTIVELY` should cover
   `..connectors..` and name `defineHiddenClass`/`defineClass`. Nothing stops
   a future connector reintroducing runtime class generation.
   `data-prism-architecture` was not in any wave-1 task's `Owns`, so this
   needs its own task.
8. Test coverage still missing for properties currently safe by construction
   but unasserted: an already-closed channel followed by a second `record()`
   throwing `PoisonedException`; `ClosedByInterruptException`; a second sink
   opened on a path after the first was poisoned.
9. `data-prism-integration-tests` shares a surefire fork, and
   `java.net.http.HttpClient`'s default builder eagerly calls
   `SSLContext.getDefault()`, a JVM-wide singleton cached on first use. Any
   test building a default-SSLContext client before `McpHttpEndToEndTest`
   sets its own `javax.net.ssl.trustStore` poisons the cache and breaks that
   test's self-signed JWKS handshake for the rest of the fork. Task 63
   worked around it with an explicit non-default `SSLContext` for its own
   client, but `McpHttpEndToEndTest` still owns the shared default, so the
   module is one careless new test away from the same failure. Recommended
   fix: give `McpHttpEndToEndTest` its own explicit `SSLContext` and retire
   the trustStore property.

Merged locally 2026-09-22 (task 63, task 64, task 68); task file for each
retired except 64's, whose attempt-1/attempt-2 records are mined above — see
that history rather than the deleted file. Task 60's task file is not
retired: it is still in rework at attempt 3 and its branch is not merged.
Task 55 remains held, unchanged, pending image publication.

## 2026-09-22 — Task 58: a walkthrough for a stranger's own API, and six attempts to make it both work and not write key material into the repo

A YAML-only walkthrough, `docs/protect-your-own-api.md`, that takes a reader
with a flat JSON REST API from nothing to a pseudonymised MCP response
without writing Java — using `data-prism-connectors-rest` plus
`dataprism.identity.resolver: pass-through` (task 53) and the
single-statement transport (task 54). It publishes the former test-only
catalogue as `examples/json-sources/customer-api.yaml`, fully commented,
and repositions `docs/extending.md` from the front door to the escape
hatch for nested responses, custom fetch logic and models a flat
catalogue cannot express. This is what makes the no-code path discoverable:
before this wave the path existed, shipped and published, but had no
walkthrough, its only example was a test fixture named after an internal
task number, and it was not actually no-code because nothing supplied an
`IdentityResolver` bean.

**Cost:** six attempts. Each failed round found a real defect that the
previous round's method could not see.

- Attempt 1: reviewer APPROVE, tester FAIL. The document read well and did
  not work. Four completeness defects: no build command; a run command
  whose jar paths and repo-root-relative config-location could not both be
  satisfied from any single working directory; no start instructions at all
  for the two dependent fixture services, including no `keytool` invocation,
  so the tester had to open `QuickstartSmokeIT` and reverse-engineer alias,
  SAN and `--server.ssl.*` flags; and a quoted `tools/call` response shown as
  bare JSON when the document's own curl headers produce an SSE frame.
- Attempt 2: tester PASS, reviewer CHANGES. The document worked and
  instructed the reader to write private key material into the repository
  working tree, where `.gitignore` covered none of it — a CLAUDE.md rule 3
  breach. Both precedents the document itself cited (`QuickstartSmokeIT`'s
  `@TempDir`, `generate-certs.sh`'s Docker volume) deliberately contain
  theirs; the document borrowed the invocations and dropped the
  containment.
- Attempt 3: both FAIL/CHANGES. The `mktemp -d` fix closed rule 3 properly
  but used session-scoped shell state, while the document itself tells the
  reader to open a second terminal. Reproduced:
  `java.io.FileNotFoundException: /walkthrough.p12`.
- Attempt 4: tester PASS, reviewer CHANGES. `${KS_DIR:-...}` honoured a
  reader's pre-set variable: a reader with `KS_DIR=certs` would get a
  keystore in the repo root, and one with `KS_DIR=$HOME/.keystores` would
  have the document's own `rm -rf` delete their real keystores. Also an
  undocumented `keytool` failure on re-run, now that the directory persists
  by design.
- Attempt 5: tester PASS, reviewer CHANGES. Attempt 5's own tidy was
  half-done — the fails-closed fence restated one variable but the command
  used two, so the attempt-3 failure mode survived at the variable the
  inlining missed. The tester passed it only because it carried the
  variable across from the sed step rather than using a genuinely separate
  shell, as the document instructs.
- Attempt 6: APPROVE.

Two lessons worth recording as lessons, not just events. First, a
documentation task needs a tester that follows the document literally —
using only what it says, not substituting knowledge of the codebase — and a
reviewer reading it against the project's own rules. Neither method alone
would have caught what the other did: attempt 1 was approved on a
read-through and did not work; attempt 2 passed testing cleanly and
breached rule 3. Second, two separate tasks this wave (56 and 58) both
assumed a bare JSON body from the MCP endpoint, which negotiates SSE. Both
were caught only by exercising the real server. That is a recurring trap,
not two coincidences.

**Verification note.** No tester ran attempt 6. Attempt 5 passed
independent end-to-end testing under multi-shell execution (happy path
byte-for-byte including `SUBJ-3WR4` and "Casey Okafor (5K38)", all three
refusals verbatim, rule 3 clean by `git status --short`,
`git status --ignored --short` and a filename search, cleanup leaving
nothing under `$HOME`). Attempt 6 added only restatement lines inside
existing fences plus a rephrased sentence; its implementer ran the
separate-shell check, the reviewer confirmed the diff touches no output
fence and swept the whole defect class across all eight variable-using
fences, and the main session verified the three edits directly. Solid, but
not a full independent test run of the final commit.

Left open: four verification/curl fences (`docs/protect-your-own-api.md:132,
:157, :337, :351`) follow foreground processes without naming a terminal,
unlike the server section's "a third terminal" — polish, not a defect. And
`docs/configuration.md` still does not document `dataprism.identity.resolver`
at all, despite it being the property the entire no-code path depends on —
task 59's acceptance criteria already require this.

## 2026-09-21 — Wave 1 (tasks 53, 54, 56, 57): the no-code path made real, and the demo's transport bug that a stub had hidden

The wave opened from a measured UX review, not a guess: `docker compose up
--build` cold took 5m44s (329.8s of it the server image's own Maven build);
warm `up` was 1.9s with a correct pseudonymised answer 6s later; a bare
`docker run ghcr.io/aindriub/data-prism-server:0.2.0` died in ~1.5s with a
20-line Spring stack trace ending in `MISSING_IDENTITY_RESOLVER`. The
Compose quickstart demos well but onboarded nobody, because
`QuickstartCustomerAdapter` hardcodes `SOURCE_NAME="customer"` and
`CustomerModel.class` into the image — there was no path from the demo to a
user's own API. The configuration-driven REST connector (task 20) already
protected a flat JSON API in ~20 lines of YAML, but nothing supplied an
`IdentityResolver` bean, so it was not actually no-code, had no walkthrough,
and its only example was a test fixture.

Task 53 adds an opt-in `dataprism.identity.resolver: pass-through` property
selecting `PassThroughIdentityResolver`, with `UNSUPPORTED_IDENTITY_RESOLVER`
for an unrecognised value and `@ConditionalOnMissingBean` so an
app-supplied resolver still wins. Absent the property, `MISSING_IDENTITY_RESOLVER`
stands unchanged — proven by a test asserting zero `IdentityResolver` bean
definitions exist at preflight, plus a `matchIfMissing=true` mutation run.
This is what makes the no-Java path real. Task 54 collapses the duplicate
base-url: `DataPrismContractValidator`'s cross-check moved from
`supplied.equals(configured)` to `supplied.containsAll(configured)`, so a
configured JSON source's adapter can exist with no matching
`dataprism.sources` entry, with paired positive/negative mutation tests on
both refusals. Task 56 extracts a one-command demo
(`examples/quickstart-demo/run.sh`, `mcp-handshake.sh`) out of
`smoke-test.sh`. Task 57 adds a Spring `FailureAnalyzer` that renders every
`DataPrismConfigurationException` as an operator block naming the code,
what to supply, and the two docs pages, with no stack frame — the refusal
itself untouched (`git diff` over `DataPrismAutoConfiguration.java`,
`DataPrismProperties.java` and `DataPrismContractValidator.java` is empty).
Verified on the real packaged jar: exit 1, operator block present, zero
stack frames.

Task 55 (publish the quickstart images so `compose.yaml` can pull them) is
verified PASS/APPROVE but deliberately **not merged** — see `PLAN.md`,
"Held: task 55", for why.

**Cost:** task 56's first attempt failed verification outright, and the
failure mode is the lesson: it was tested only against stub HTTP servers
returning plain JSON, but the real MCP server returns SSE-framed
`tools/call` bodies, so the demo never worked against the real stack it was
built to demonstrate — a stub standing in for the real transport hid a
total failure of the task's central claim. It also had a `set -euo
pipefail` bug where the one-line failure reason was unreachable on the
commonest failure (issuer down). Attempt 2 fixed both and was verified
against a live Compose stack, not a stub. Task 53's review also caught a
guardrail evasion worth naming honestly: the new resolver bean sits on a
nested `@Import`ed static configuration class, which keeps it outside
`AutoConfiguredBeanClassificationTest`'s reflection sweep over
`DataPrismAutoConfiguration.class.getDeclaredMethods()` — acceptable on that
branch only because its `Owns` list forbade editing
`PrivacyExtensionPoints.java`, and not acceptable to leave; see PLAN.md's
open item for the two-part fix required. Task 54's own summary described
the base-url relaxation as guarantee-preserving, which review judged
stronger than warranted: `dataprism.sources` was also the operator's
allow-list, and any `DataSourceAdapter` bean on the classpath is now
implicitly approved without appearing anywhere an operator reviewed — not
a fail-closed breach, but a real weakening, with a narrow fix scheduled
rather than done here.



`README.md` had said "Until Task 20 delivers…" the configuration-driven
JSON REST mode since before that task shipped, and it cost readers real
work: it told a stranger to write a Java adapter when a configuration-only
path may already serve them. The fix was established from the code, not
from the stale claim or the task file: `data-prism-connectors-rest` carries
no `maven.deploy.skip`, so it is a normally published artifact; it
self-registers via `AutoConfiguration.imports`, so it needs no Java from an
operator; and `ConfiguredJsonFieldMetadataResolver.descendable()` returns
`false` unconditionally, so it covers only flat JSON — scalar fields and
arrays of them, never nested objects. `README.md` and `docs/extending.md`
now agree, both written from the code independently rather than one copied
from the other.

The task was planned against four stale "only one tool ships" claims. The
count grew twice under examination: a reviewer found a fifth during task 51
(`docs/agents/stdio.md` claiming the fixture caller holds only
`GET_ENTITY_CONTEXT`), and the executing scribe found a sixth
independently — `docs/architecture.md`'s Deployment paragraph calling
configuration-driven JSON sources "deferred", the same defect as the README
line. All six are corrected using tool names taken from a real `tools/list`
response captured by driving the compiled fixture over a FIFO stdio
session, not inferred from reading `Capability.java`'s registration code.

**A false causal claim was caught at review, not planning.** The first pass
wrote that both tools appear in `tools/list` "because this fixture's caller
holds both capabilities", implying the tool listing is capability-filtered.
It is not: both tool specs register unconditionally, which is exactly why
the Compose quickstart's caller can *list* `compare_entity_sources` and not
*call* it. The underlying policy fact was true; the causal link was false,
and it contradicted both `docs/quickstart.md` and the grant-before-call
rule `docs/tools.md` now teaches. Fixed before merge. That grant-before-call
behaviour is now stated rather than left to surprise a new user:
`docker/server/application.yaml` grants the quickstart's `investigator`
role only `GET_ENTITY_CONTEXT`, so a reader following the Compose quickstart
sees both tools listed and gets `TOOL_NOT_PERMITTED` calling the second —
live in the first thing a new user runs.

Also carried: every remaining `data-prism-example` module reference across
the seven owned files renamed to `data-prism-integration-tests`;
`ArchitectureTest`'s ownership re-pointed from the renamed module to
`data-prism-architecture`; `docs/extending.md` and `docs/tools.md` linked
from `README.md`, `docs/quickstart.md` and `docs/agents/README.md`. Merged
2026-09-17 (#84).

**Cost:** the task file's own cited line numbers were stale in three
places, including `docs/quickstart.md:81`, which the task file named as
the one-tool claim's location — it was a section header, not the claim; the
real one was at `:113`. Small standing lesson: a line number cited in a
task file ages between planning and execution, and an executor that trusts
it without re-deriving (`rg -n`) edits the wrong line. Re-derive every cited
line before editing rather than assuming the coordinating brief is still
accurate.

## 2026-09-17 — Tasks 49, 50, 51: `data-prism-example` renamed to `data-prism-integration-tests`, and the first two consumer guides ship

`data-prism-example` was never an example: it is the reactor's integration
test suite, 11 test classes with no duplicate anywhere else, including
`PiiLogScanTest`, which `docs/architecture.md:156-159` names as the sole
enforcement of privacy rule 7. An architect raised the question after the
owner asked whether the module was still required — a name that says
"example" invites deletion of the thing actually guarding a privacy rule.
Task 49 renamed it to `data-prism-integration-tests`, `git mv`'d so history
still follows every file; nothing was removed. Tasks 50 and 51 then shipped
the first consumer-facing documentation this repository has had for
extending it: `docs/extending.md`, the adapter developer guide, and
`docs/tools.md`, the reference for both shipped MCP tools. Merged through
protected, green pull requests 2026-09-17 (#80, #82, #81 — 51 before 50,
see below). Post-merge full-reactor re-run: `BUILD SUCCESS`, 0 failures, 0
errors.

**A green build was treated as insufficient evidence for the rename.**
`ArchitectureCoverageTest` derives its module list dynamically from the root
`pom.xml` at runtime; its own javadoc records `data-prism-connectors-rest`
once silently dropping out of every whole-graph architecture rule this way —
a rename that misses a reference does not fail, it quietly narrows what
every rule checks, with nothing red to say so. Both the implementer and the
tester instrumented the test to print its computed module list, confirmed
the renamed module was present and the count was 18 on both the branch and
`main`, then reverted the instrumentation byte-identical.

**Six `data-prism-example` strings were left alone, deliberately.** The
rename's own sweep excludes the JWT `issuer` and audit `writer-id`
configuration values (and the tests asserting on them): these are observable
audit output, not a module name, so changing them would have been a
behaviour change disguised as a refactor. The `docs/`-facing sweep is task
52's, not 49's.

**Both guides were executed, not described.** Task 50 compiled a
deliberately-unclassified `@LlmExposedModel` field outside the repository to
capture the real annotation-processor `error:` line, and ran the packaged
server with a mismatched source name to capture a real
`UNRESOLVED_SOURCE_ADAPTER` refusal. Task 51 drove the shipped stdio fixture
over real JSON-RPC for every case it could vary, and wrote a small harness
from the repository's own public classes for the cases the fixture could
not — including reproducing a real `TOOL_NOT_PERMITTED` refusal and the
pseudonym-collapse case (two sources, different values, same pseudonym,
distinguishable only by the finding's `kind`). Both close-outs report which
examples were captured versus transcribed from a test.

**Cost:** The most transferable lesson is task 50's, and it cost three
review rounds. The guide's pom snippet was "verified" by building a
throwaway external project against it — and still shipped a defect, because
that project was not byte-identical to the block the guide displayed: it
silently carried `maven.compiler.release=21`, which the guide never told a
reader to add. A reader pasting exactly what was shown would have hit
`records are not supported in -source 8`. The fix was to reproduce that
failure first, then extract the guide's fences *programmatically* rather
than retype them, so the built artifact is provably identical to what a
reader sees; the reviewer independently reassembled and rebuilt the fences
to confirm. Verifying a neighbouring artifact is not verifying the artifact
— the same shape of mistake as a test that shares its implementation's
assumptions. Separately, the expected sequential-merge race showed up twice,
not once: after 49 merged, both 50 and 51 went `BEHIND`; 51 was updated and
merged first since its checks finished first, which put 50 `BEHIND` a
second time against 51's own merge before it, too, could go green and
merge. Each cycle was a plain `git merge origin/main` with no conflicts,
since 50 and 51 touch only `docs/extending.md` and `docs/tools.md`
respectively and 49 touches no file under `docs/`. Found but not fixed here,
because it belongs to task 52: `README.md:156-158` still says "Until Task 20
delivers…" the configuration-driven JSON REST mode, which shipped in task
20 and needs no Java for a flat-JSON source — `docs/extending.md` now points
flat-source readers at it, but the README itself remains stale until 52
corrects it. Also not referenced by task 50: the external consumer demo at
`/Users/Andrew/workspace/data-prism-github-demo` is not a public
repository (`github.com/AindriuB/data-prism-github-demo` returns 404), so no
link to it would have resolved.

## 2026-09-17 — 0.2.0 release complete: GitHub Release, Maven Central, GHCR multi-arch, and the first successful MCP registry publish

Task 48 corrected `server.json`'s OCI package block after `mcp-publisher
publish` returned 400 against the `v0.2.0` tag: "OCI packages must not have
'registryBaseUrl' field - use canonical reference in 'identifier' instead".
With that fixed and the tag moved, the publish succeeded, and every artifact
0.2.0 was cut for is now live: the GitHub Release, Maven Central (all
modules, synced roughly 12 minutes after the Portal press, confirmed by HTTP
200 on `repo1.maven.org`), the GHCR multi-arch image (verified resolving
`linux/arm64` on an Apple Silicon Mac and `linux/amd64` on an x86_64 Ubuntu
host from the same tag, both failing closed with `MISSING_IDENTITY_RESOLVER`
absent a mounted adapter jar), and the MCP registry entry —
`io.github.AindriuB/data-prism` version `0.2.0`, status `active`, published
2026-09-17T18:59:49Z, pointing at `ghcr.io/aindriub/data-prism-server:0.2.0`.
Merged through a protected, green pull request 2026-09-17 (#78). Tester: PASS,
492 tests unchanged. Reviewer: APPROVE. No task file remains under
`docs/plan/tasks/`.

**Three publish attempts, three different failures, and what each taught.**
First, 403: the registry preserves the GitHub login's casing
(`io.github.AindriuB`) in the granted namespace, Maven Central's coordinates
use lowercase (`io.github.aindriub`), and GHCR requires a lowercase image
path — three different identifiers in three different systems, each correct
as written once distinguished. Fixed by task 44. Second, 400:
`registryBaseUrl` is forbidden on an OCI package; the canonical reference,
tag included, belongs in `identifier` alone. Fixed by task 48. The decisive
move in task 48 was reading the registry's server-side validator source
(`internal/validators/registries/oci.go`, `ValidateOCI`) instead of inferring
the whole contract from the 400's error text, which named only
`registryBaseUrl`. The validator source showed `version` is *also* rejected
on an OCI package once `identifier` carries the tag — never mentioned by the
error. Fixing only what the 400 named would have produced a third failed
publish over a field the message never flagged.

**A green `mcp-publisher validate` predicted neither failure.** The
2025-12-11 schema this repository declares still lists `registryBaseUrl` and
`version` as valid optional package properties, and `validate` passed before
both the 403 and the 400. The registry enforces server-side rules the schema
does not express. Recorded here plainly because the assumption that a green
local validate meant a publish would succeed cost two real release attempts,
each needing an owner-dispatched workflow to discover.

**The `v0.2.0` tag was force-moved, deliberately, and it does not
misrepresent anything already shipped.** The tag originally pointed at
`196a4f1`, the commit carrying the rejected package block; `workflow_dispatch`
reads both the workflow file and `server.json` from the ref it is dispatched
against, so re-dispatching against the old tag would have republished the
same rejected block. The tag was moved to `ff11e0e`, PR #78's merge commit.
The only files that differ between those two commits are `server.json`,
`.github/workflows/publish-mcp.yml` and `CHANGELOG.md` — none of them inputs
to the published Docker image or the Maven Central jars, both already live
for 0.2.0 and not rebuilt by this move. Contrast with the 0.1.1 decision
(task 41): there, a tag move was rejected because `main` had diverged in ways
that would change the built artifacts. The two situations differ because
what changed differs, not because moving a published tag is more acceptable
this time.

**The guard task 48 added.** Folding the tag into `identifier` put the
version in two places inside one string — `.version` and the tag suffix of
`.packages[0].identifier` — which task 45's version sweep, built to find
version literals as whole tokens, would not have caught inside a longer
string. `publish-mcp.yml` now asserts both the identifier's repository path
(`ghcr.io/aindriub/data-prism-server`) and its tag against `.version`, each
proven non-vacuous by editing the value wrong, running the guard's script
body, and observing the `::error::` line before reverting. Parsing was
probed independently against a tagless reference, an `@sha256:` digest
reference, and a host with a port, so no shape of `identifier` produces a
false pass.

**Cost:** the two-round failure was expensive mainly in owner time — each
round trip needed a manual `workflow_dispatch` and a wait for the rejection,
and the schema's own optimism (`validate` green both times) meant nothing
short of dispatching against the real registry could have surfaced either
error sooner. The lesson that generalizes: for any registry or API with a
published JSON Schema and separate server-side business rules, treat the
schema as necessary and not sufficient, and go straight to the server
implementation's own validator source once an error message names only part
of the rejection — inferring the rest from prose cost this release its
second failed attempt.

## 2026-09-17 — Task 47: the PII scan's reflection-depth and word-boundary holes closed

`PiiLogScanTest`'s banned-value derivation now recurses through `Record`
components and `Collection` elements to arbitrary depth (depth-capped, and
proven to terminate against a self-referential structure) instead of stopping
one level deep and banning a nested component's `toString()`. `findLeaked`'s
bounds changed from `\b` to `(?<!\w)`/`(?!\w)` lookarounds, closing the case
where a banned value ending in punctuation — both fixture order notes — could
never match at end-of-line or before a space. `OrderDto` gained one nested
component, `DeliveryDto` (a courier reference plus a notes collection,
`@SensitiveObject`-annotated), so the recursion is falsifiable against a real
fixture rather than a record declared inside the test file. Merged through a
protected, green pull request 2026-09-17 (#76, after a merge of main/task 45
to land on top of it — no file overlap between the two tasks). Full reactor
`mvn -B clean verify` green, 492 tests, `PiiLogScanTest` itself still well
under a second. See `docs/plan/HISTORY-INDEX.md` for the row.

**Both holes were proven real, not just closed, by watching the old code
leak.** For hole 1, a production code path logging a raw `DeliveryDto` leaf
went RED under the recursive derivation, naming the leaf; the same mutation
with the descent reverted to one level deep went GREEN with the raw leaf
still sitting in the log, still-mutated, still leaking — that second run,
not the first, is the evidence the hole was real. For hole 2, a raw order
note ("No issues raised.") on an ordinary application log line went GREEN
under the pre-fix `\b` bounds — the hole itself — and RED under the
lookaround bounds. Both mutations were reverted; tree byte-identical after
each. The standard this repository is holding itself to now: a leak-test fix
is not proven by the new code passing, only by the old code demonstrably
failing to catch what it should have.

**The defence being replaced was characterised before it was touched, not
guessed at.** The `\b` bounds existed so that a banned three-digit id
(`"123"`, `"456"`) could not match by coincidence inside a hex run where
every neighbour is a word character — an event UUID, the 24-hex fingerprint,
the 64-hex hash chain. A new test pins that: it is shown RED under a
`contains`-based `findLeaked` (proving it isn't vacuous), and GREEN under
both the old `\b` version and the new lookaround version (proving the
lookaround constrains the boundary in both directions, the same as `\b` does
for a value whose first and last characters are word characters). Replacing
a guard whose purpose nobody had written down would have traded a known hole
for an unknown one; this is the alternative.

**A design decision worth restating because it will be questioned again: the
banned set task 46 derived, and this task extended, is classification-blind.**
It bans every fixture leaf regardless of whether the field carrying it is
`@SensitiveData` or `@NonSensitive` — the live set includes several
`@NonSensitive` values (`ACC-1`, `ORD-9`, both order notes, `CR-771`, now the
delivery notes). `@NonSensitive` authorises a value into the tool's
*response*; it says nothing about the *log*. A payload value appearing on a
log line means the pipeline is dumping payload, which is a defect regardless
of that value's classification. The one existing exclusion,
`CustomerDto.status` ("ACTIVE"), is not a counter-example: task 46 recorded
that its exclusion is about prose-collision risk against ordinary log text,
not about classification-based entitlement to appear in a log. It is not a
precedent for excluding a value because its field is `@NonSensitive`.

**Cost:** the coordinator-supplied fact "adding a nested block to `OrderDto`
adds no consistency finding and perturbs no existing assertion" was a
prediction, not a given — the implementer verified it rather than trusting
it, and it held: `EndToEndTest`, `WorkedExampleTest`,
`CompareEntitySourcesWorkedExampleTest` and `McpHttpEndToEndTest` are green
and byte-identical, all four outside this task's `Owns`. Also known and
deliberately unfixed here: `docs/agents/stdio.md:102` printed the merged
entity tree verbatim and drifted once `delivery` existed on subject `123`'s
order record. Both the implementer and reviewer flagged it rather than
editing a doc outside their `Owns`; fixed at record time by actually driving
the stdio fixture server end to end and capturing the real response rather
than hand-writing the expected shape — the same discipline the doc's own
prose claims for its captures.

## 2026-09-17 — Task 45: version 0.2.0 cut, and a sweep that had been running blind to `.github/`

Moved the tree from 0.1.1 to 0.2.0 — 19 module poms plus root, both
`server.json` version fields, the two `serverInfo` literals in
`DataPrismMcpServer.java`, all four Dockerfiles, `README.md`, and the three
PackagingIT/SmokeIT tests — so the second MCP tool (`compare_entity_sources`,
task 42/43) and the corrected MCP registry namespace (task 44) can ship.
`CHANGELOG.md` gained a 0.2.0 entry naming both changes plus the
`ContextResponse` record-component addition, and stating explicitly that the
privacy engine, pseudonymisation and security modules did not change
behaviour — every claim checked against the diffs of tasks 42-44 before being
written. Merged through a protected, green pull request 2026-09-17 (#75).
Full reactor `mvn -B clean verify` green, 488 tests, unchanged from task 46's
baseline, as expected for a version-literal-only cut. See
`docs/plan/HISTORY-INDEX.md` for the row.

**A verification method had a blind spot, and this task found it.** Every
repo-wide "no old version literal remains" sweep run in this repository has
been `rg`-based, and `rg` skips dotdirectories by default — so every sweep
that has ever signed off a version bump has been running blind to
`.github/`. Adding `--hidden` to the sweep this task's acceptance criteria
required turned up two stale `0.1.1` literals in
`.github/workflows/publish-image.yml` (the `workflow_dispatch` input's
example text and its `default:` value, lines 53 and 55) that task 41's
0.1.1 cut had missed the same way. The stale default was not a safety hole —
`publish-image.yml`'s version guard fails closed regardless of what the
input defaults to — but dispatching it unedited would have wasted a release
attempt, and a future reader finding a workflow that silently defaults to
the wrong version is exactly the kind of thing that invites someone to "fix"
it by weakening the guard instead. Every sweep this plan credits as having
verified "no old version remains" from here on should be read as having
verified that only for the paths `rg` shows by default, unless `--hidden` is
named explicitly.

**The task file said no workflow edits; the merged diff has two lines of
one.** Task 45's `Owns` list and its "Out of scope" section both barred
workflow edits — written before anyone knew a version literal was hiding in
one. The coordinator authorized a scope extension limited to exactly the two
literals at `publish-image.yml:53,55`, recorded in the branch's own second
commit rather than folded into the first so the extension is visible in the
history, not just asserted. The reviewer confirmed the guards, the
per-architecture matrix, the digest-push steps and the manifest-assembly job
are byte-identical to `main` apart from those two lines. Recorded here so the
now-deleted task file and the merged diff do not read as disagreeing with
each other.

**Cost:** none beyond the `--hidden` discovery above — this is the same
mechanical sweep task 41 ran one version earlier, and the CHANGELOG claims
were checkable line by line against tasks 42-44's diffs before being
written, so there was no second false-premise incident this cycle.

## 2026-09-17 — Task 46: PiiLogScanTest's banned values derived from the stub fixtures

`PiiLogScanTest`'s banned set is no longer a hand-maintained literal list. It
is derived from `Stub{Customer,Account,Order}Adapter`'s own `RECORDS` via a
minimal `fixtureRecords()` accessor, so adding or changing a fixture value
automatically extends what the scan looks for. The derivation yields 16
values, including the six the hand-maintained list omitted —
`Pat Murphy`, `P. Murphy`, `ACC-1`, `ORD-9`, `4200.55`, `18.00` — plus both
order notes. Proven by mutation: logging a raw record from `SourceFanOut`, a
production fetch path, turned the scan red naming 14 leaked values, including
exactly those six; under the old list it would have stayed green. Merged
through a protected, green pull request 2026-09-17 (#73). Full reactor
`mvn -B clean verify` green, 488 tests, re-confirmed independently after
merge.

`CustomerDto.status` is excluded from the derived set, and that exclusion was
challenged during review: was the scan green WITH `status` included, or did
excluding it silence a real redness — the latter being the exact failure this
task existed to fix? The implementer tested it in an isolated clone: green
with `status` included, so the exclusion is pre-emptive against future false
positives, not a silencing, and it corrected its own comment, which had
originally been written from reasoning rather than observation. The `AUDIT_KEYS`
javadoc's placeholder count was also corrected, verified against
`Slf4jAuditSink`: twenty `{}` placeholders, nineteen named fields, with
`seq={}/{}` folding two.

Two holes remain in the same control, the same shape as the bug this task
fixed — a control that narrows itself with no signal — and are recorded as
task 47: the reflection is one level deep, so a future nested record or
collection component would enter the banned set as its `toString`, leaving
the leaf values silently unbanned; and `findLeaked`'s `\b` word-boundary bound
makes a value ending in punctuation unmatchable at end-of-line or before a
space on the plain (non-audit) path, which is why the two order notes — both
in the derived set — went unflagged during this task's own mutation proof.

**Cost:** the implementer's close-out reported 462 tests before its change and
463 after. The real figures are 487 and 488 — its delta was right, its
absolute count was low by 25, because it ran a restricted reactor
(`-pl data-prism-example -am`) rather than a full `mvn -B clean verify`. A
restricted reactor silently skips whole modules (hazelcast, connectors-rest,
server, the quickstart modules, architecture-rules). This is the second
distinct test-counting error recorded in this repository, after the earlier
surefire/failsafe double-count (tasks 21-24); both were caught only because a
tester re-counted independently rather than trusting the report. A test count
in a close-out is not evidence until someone reproduces it.

## 2026-09-17 — Task 43: compare_entity_sources wired into the example, and the identity assumption task 42 could not prove is now proven

`compare_entity_sources` now runs on the real assembly — real stub adapters,
the real `JsonTreeScrubbingEngine`, the real `AuthorizationService`, real audit
— instead of only the stubbed orchestrators task 42's own tests used. The
shipped example/fixture-development role is pinned to exactly
`{GET_ENTITY_CONTEXT, COMPARE_ENTITY_SOURCES}` in all three places that grant
it. Merged through a protected, green pull request 2026-09-17 (#71). Full
reactor `mvn -B clean verify` green, 487 tests. Tester reproduced the mutation
proof independently: changing `JsonTreeScrubbingEngine`'s SYNTHESIZE case to
pass raw values through reddened two of the three end-to-end tests, then
reverted byte-identical.

**The assumption task 42 could not prove is now proven.** Task 42's `identity`
implementation rests on the real `ScrubbingEngine` keying the scrubbed tree by
`FieldMetadata.fieldName()`, not by the namespace constant. All of task 42's
own tests ran against a scrubber *stub* that already modelled that keying, so
the assumption was asserted, never tested. Task 43's end-to-end test drives
the real `JsonTreeScrubbingEngine` via `DataPrismAssembly.standard()` over
`CustomerDto.customerName` and `AccountDto.holderName` — both classified
`PERSON_NAME`, neither named `PERSON_NAME` — and gets a non-empty `identity`
keyed by the real serialised field names.
`JsonTreeScrubbingEngine.scrubObject` (`data-prism-core/.../JsonTreeScrubbingEngine.java:143-168`)
writes `out.set(field, scrubbed)` under the source's own field name, which is
exactly what the test now exercises. The assumption holds, and is checked
rather than believed — and only a test that can be broken by mutating the real
engine could have settled that; the stub-based tests never could.

**All three sources of the shipped role are now pinned, not two.** The example
grants its role in three places — `ExampleApplication`, `DataPrismAssembly`,
and `application.yaml`. `ShippedDefaultsTest` previously pinned only the two
Java factories, so a widening introduced only in the YAML would have failed
nothing. A new test binds the YAML through the same `Binder` +
`YamlPropertySourceLoader` path `DataPrismAutoConfiguration` uses at startup,
and pins both roles by equality. This is the same shape of defect task 09
exists to fix — a shipped default that did not match what was tested — caught
before it shipped this time.

**Cost:** none in effort — the real cost of this task is what it exposed, not
what it took to build. Two findings carried forward rather than fixed here:

- **The PII log scan is a weakened control, opened as task 46.**
  `PiiLogScanTest.BANNED_VALUES` is hand-maintained literals. It omits `Pat
  Murphy` and `P. Murphy` — the account-api and order-api spellings
  `get_entity_context`'s merged tree already carries — and also `ACC-1`,
  `ORD-9`, the account balance and the order note. A regression that logged a
  raw `customerName` or `holderName` from those adapters would leave the scan
  GREEN today. Nothing is leaking; this is degradation of a control, not a
  breach. The fix is to *derive* the banned set from the stub fixtures, not to
  patch in the missing literals — patching closes today's six omissions and
  leaves the drift mechanism that produced them exactly where it is.
- **A coordinator premise corrected before it could mislead an implementer.**
  Task 46 was briefed on the premise that `PiiLogScanTest` is a costly HTTP
  integration run. It is not: it drives the tool handler in-process, and the
  whole class runs in 0.022s. The planner checked and corrected the premise
  before task 46 opened. This is the third time this release cycle a
  downstream agent has corrected a factual premise supplied by the
  coordinator rather than a defect it introduced (the first two: task 41's
  false nimbus-jose-jwt claim, task 42's own record-compatibility risk) —
  worth recording alongside those two because the pattern, not any one
  instance, is the point.

**Unconfirmed, not fixed:** `QuickstartSmokeIT` failed once with an
SSL-handshake timeout under full-reactor load during implementation, but did
not reproduce across two subsequent full runs by the tester. Recorded as
suspected-environmental, not as a known bug and not as resolved.

## 2026-09-17 — Tasks 42 and 44: the second MCP tool, and the registry namespace corrected

Task 42 shipped `compare_entity_sources`, the second MCP tool: per-field
`identity` plus findings that distinguish agreement, disagreement
(`INCONSISTENT`/`FORMATTING_ONLY`/`ABBREVIATION`) and
`MISSING_IN_SOME_SOURCES` by an explicit discriminator, over the same
correlated, scrubbed `ContextResponse` that `get_entity_context` already
builds. Task 44 corrected the MCP registry namespace from
`io.github.aindriub/data-prism` to `io.github.AindriuB/data-prism`, the casing
the registry actually grants for the GitHub login, in the three strings that
carry it, and added a guard so they cannot drift apart again. Both merged
2026-09-17 through protected, green pull requests (#69, #68); full reactor
`mvn -B clean verify` green at 483 tests (466 baseline, +17).

**The defect, and why three tests missed it — the most valuable thing in this
wave.** `CompareEntitySourcesTool` looked up `entity.get(finding.field())`
using the *namespace* name a `ConsistencyFinding` carries (e.g.
`PERSON_NAME`), but the scrubbed tree `ContextResponse.entity()` is keyed by
each model's *serialised field name* (e.g. `customerName`). Two sources can
and do use different field names for the same namespace, so this lookup
matched nothing for any realistic model: `identity` was silently empty every
time, present in the tree but never found. It failed closed — no leak — but
the contract's second item was effectively unimplemented, and the tool
shipped that way past its own test suite. All three tests that covered
`identity` shared the implementation's assumption rather than checking it:
one declared a record component literally named `PERSON_NAME` so the
namespace name and the field name happened to coincide, and the other two
hand-built response fixtures whose keys were already chosen to match the
lookup. A test written alongside the implementation it tests tends to encode
that implementation's assumptions rather than challenge them; a test that has
never been run against a deliberately broken version of the code it covers
has not been shown capable of failing, and proves nothing about the code
being right. The fix adds `ContextResponse.fieldsFor(...)`, backed by the new
`fieldsByNamespace` component, to translate a finding's namespace to the real
per-source field name(s) the tree holds it under, tried alongside the direct
lookup for every finding. It was accepted only after the regression test was
run against the pre-fix code and reproduced the reviewer's exact failure,
then passed after the fix.

**Binary compatibility, checked twice with `javap` against the published
jar, not assumed.** `data-prism-orchestration` is on Maven Central at 0.1.0
and 0.1.1, immutably. Both `ContextRequest` and `ContextResponse` gained a new
record component for this task (`fieldsByNamespace` on the response; an
equivalent addition on the request), which changes each record's canonical
constructor — normally a linkage break for anything compiled against the
published jar. Both records got an explicit legacy constructor reproducing
the old parameter list and descriptor, confirmed twice by decompiling the
published 0.1.1 jar's class files with `javap` and diffing the method
descriptor against the new build's, not by reasoning about it. Recorded
because adding a component to an already-published record is a trap worth
checking every single time, not something to eyeball.

**Agreement is computed pre-scrub, and has to be.** After pseudonymisation,
two genuinely different values that collapse onto the same pseudonym are
indistinguishable from two identical ones — visible today in the GitHub demo,
where a profile name and a differing commit-author name for the same subject
both render as one pseudonym and only the finding itself reveals they
differed. So `compare_entity_sources`'s agreement findings come from
`NamespaceCorrelationService`, on the trusted side, over raw values, before
scrubbing — not reconstructed from the already-scrubbed `ContextResponse` in
the MCP layer, which would be too late to see the difference. Getting this
backwards would have produced a tool that silently reports everything
consistent, a failure mode a naive equality-on-pseudonyms test would not have
caught either.

**The spec was superseded; the amendment is recorded, not the sketch.**
`docs/pack.md:1436-1471` (§42) predates the privacy engine: its example
response shows a raw internal id, a raw personal name and raw source-system
names, all three of which would breach CLAUDE.md rule 5 if shipped literally.
Its *shape* — entity type, subject, an identity block, per-field findings — is
authoritative; its *values* are not. The amendment is recorded in
`docs/design-review.md`, section E, which is the file that amends `pack.md`
where the two disagree.

**Owner decisions recorded during this wave:** the tool's argument and
response field is `subjectId`, not the spec's `idInternal` — consistency with
the shipped `get_entity_context` tool an MCP client sees alongside it, which
already uses `subjectId` across its surface; `identity` carries pseudonymised
values copied verbatim out of the scrubbed tree, never raw and never
re-derived; and findings report agreement and disagreement and
missing-in-some-sources, each distinguishable by an explicit discriminator
rather than by absence, because silence would leave a caller unable to tell
"compared and consistent" from "never compared".

**Three namespaces differ in casing, each correct in its own system, and a
naive consistency sweep across them would break two already-published
artifacts.** MCP registry: `io.github.AindriuB/data-prism` (GitHub login
casing, what the registry actually grants). Maven Central:
`io.github.aindriub` (published immutably at 0.1.0 and 0.1.1, must stay
lowercase). GHCR: `ghcr.io/aindriub/data-prism-server` (Docker repository
paths must be lowercase). Task 44 changed only the first, in exactly the
three files that carry it (`server.json`, `README.md`'s marker,
`docker/distribution/Dockerfile`'s label), and added a step to
`publish-mcp.yml`'s validate job that extracts the name from all three and
fails with `::error::` if they are not byte-identical — proven non-vacuous
independently by the reviewer, not just by the implementer's own paste.

**Task 44 does not clear the 403 on its own.** The MCP server-name label is
baked into the GHCR image at build time, so the corrected namespace only
takes effect once `publish-image.yml` rebuilds and re-pushes the image under
the next version (task 45's 0.2.0). `mcp-publisher publish` failed 403
against `v0.1.1` during this wave and nothing was published; that remains
true after this merge.

**Cost:** the sequential-merge race predicted going in happened exactly as
expected — task 44's PR (#68) was already open and merged first, carrying the
previously-unpushed `plan: tasks 42-45` commit `main` was already sitting on
(same handling as tasks 40 and 41's equivalent situation); task 42's branch
had to be pushed fresh, opened as PR #69, then updated (`gh pr update-branch`)
once main moved out from under it and its `build` check re-run green before
it could merge. Tasks 43 and 45 stay open: 43 is now unblocked (42 merged)
but still needs an explicit criterion proving `identity`'s field-name keying
against the *real* `ScrubbingEngine`, not the stub task 42's own tests used;
45 needs a `CHANGELOG.md` line about `ContextResponse.equals`/`hashCode`/
`toString` now including the new component, and inherits the documented
(not yet exercised) gap that any `ContextOrchestrator` other than
`DefaultContextOrchestrator` gets an empty `identity` via the legacy
5-arg constructor. See `docs/plan/PLAN.md`'s task 42-45 section for the full
carry-forward detail on both.

## 2026-09-17 — Task 41: cut version 0.1.1, and a planning false premise caught at review

Moved the whole tree from `0.1.0` to `0.1.1` — 18 module poms plus root, both
`server.json` version fields, the two MCP `serverInfo` handshake literals in
`DataPrismMcpServer.java`, all four Dockerfiles, and `publish-image.yml`'s
comment — plus a `CHANGELOG.md` entry, with `git diff` otherwise touching no
dependency version, no production code path, and no file added or removed.
`mvn -B clean verify` stayed at 466 tests. Merged through a protected, green
pull request (#66), which also carried the previously-unpushed `plan: task
41` commit `main` was already sitting on — same handling as task 40's
equivalent situation, confirmed by checking that the merge base of the task
branch and `origin/main` predated that commit, so the PR's diff picked it up
along with the task's own three commits.

**Why 0.1.1, for the record — the task file states a different, false reason
and must not be the surviving account.** The `v0.1.0` tag predates the
multi-architecture publish pipeline: `git show
v0.1.0:.github/workflows/publish-image.yml` contains no matrix and no arm64
leg, so dispatching `workflow_dispatch` against that tag would silently
re-run the old single-architecture pipeline instead of task 40's work —
`workflow_dispatch` reads the workflow file from the ref it targets, not from
`main`. Separately, `main` has diverged from the tag: `git diff --stat
v0.1.0..main` touches CI workflows, documentation, and
`data-prism-quickstart-issuer/pom.xml` only — no production source, no other
module pom. Force-moving a tag a published GitHub Release already points at
is possible but dishonest; cutting a patch version is cheaper and more
honest than either.

**The false premise, and how it got caught.** The brief this task was
planned from claimed `main` carried a nimbus-jose-jwt security patch (PR #55)
reaching the shipped server image, so an image tagged `:0.1.0` built from
current `main` would carry a different JWT library than the artifacts
already on Maven Central — the stated justification for cutting a new
version at all. That is not true. PR #55's only dependency change is a
version pin in `data-prism-quickstart-issuer/pom.xml`; `data-prism-server`
receives nimbus transitively through `spring-security-oauth2-jose`,
untouched by that PR, and neither the server nor the distribution image
builds the issuer module. The task file
(`docs/plan/tasks/41-cut-version-0-1-1.md`, now deleted) asserted the false
claim at its old lines 33-40 and required the `CHANGELOG.md` entry to repeat
it at lines 97-102 — which would have told users 0.1.1 fixed a JWT
vulnerability it did not fix. The planner and implementer both wrote the
claim in faithfully; the reviewer caught it on the first round and required
a correction commit (`9ad2dfa`, "correct rationale — 0.1.1 is release
plumbing, not a JWT security fix") before approving. The branch was right to
contradict its own task file.

**Process lesson, worth keeping.** This is the second time in this release
cycle a reviewer has caught a false premise supplied by the coordinator
planning the task, rather than a defect introduced by an implementer
executing it. Both times, the planner and implementer downstream did exactly
what they were briefed to do and had no mechanism to challenge a factual
claim handed to them as context — the verification chain caught it, but only
at review, after the false claim had already been written into two files.
That is a gap in the loop, not a one-off implementer error, and it is worth
naming plainly rather than filing under "reviewer did its job."

**Cost:** the real cost was not the version bump — that part was mechanical
and the acceptance criteria (`rg` sweep for surviving `0.1.0` hits, jar/image
builds, MCP handshake check) worked as designed. The cost was diagnosing that
the premise motivating the whole task was wrong, which took a dependency-tree
read (`mvn dependency:tree` on `data-prism-server`, confirming nimbus arrives
via `spring-security-oauth2-jose` with no path through the issuer pin) plus
confirming which images actually build the issuer module (neither). Do not
trust a coordinator-supplied claim about what a dependency bump affects
without tracing the actual dependency path for the artifact in question —
"the pom changed" is not evidence that a specific shipped jar changed.

## 2026-09-16 — Task 40: publish the server image for linux/amd64 and linux/arm64

`ghcr.io/aindriub/data-prism-server` was published amd64-only, and the
(unpublished) MCP registry entry points strangers at exactly that coordinate —
a large share of them on Apple Silicon. `docker save`/`load` cannot carry a
multi-arch manifest list, so this was a rebuild of `publish-image.yml`'s
shape, not a `--platform` flag: the old build → verify → save → artifact →
load → push pipeline is replaced with a native per-architecture matrix
(`ubuntu-latest` for amd64, `ubuntu-24.04-arm` for arm64), each leg building
its own image, verifying the no-config refusal on its own native hardware,
and pushing by digest, with a final job needing both legs and assembling the
two digests into the `:0.1.0` and `:latest` manifest lists. No QEMU, no
partial-publish path: if the arm64 runner is unavailable, the job fails
outright rather than shipping an amd64-only manifest. Merged through a
protected, green pull request (#64).

GitHub Actions run 35162338759 (`workflow_dispatch` on the branch) proved two
things local execution and code reading could not: `ubuntu-24.04-arm`
resolves to a real GitHub arm64 runner and the no-config refusal verification
succeeded there natively, not under emulation; and every registry-touching
step in both matrix legs, plus the publish job, correctly skipped on a
non-tag ref, with the publish job skipped entirely.

**Cost:** the default `docker buildx` driver rejects `push-by-digest=true`
("not implemented for docker driver") — the whole digest-push design would
have failed on first real use. Fixed with a
`docker buildx create --driver docker-container --use --bootstrap` step ahead
of the build. The implementer was explicit that inspection alone would not
have found this; it took actually running the build. The reviewer also found
a gap worth keeping in mind rather than fixing: the image that gets pushed is
a *second* `buildx build`, not the `--load`ed artifact that was verified —
they are identical only because the builder's cache is warm, seconds apart in
the same job. The guarantee this workflow gives is "verified a build that
should be byte-identical to the one pushed", not "the verified bytes were
pushed"; low risk, but a real distinction. Two paths remain undemonstrated by
any actual run rather than merely reasoned about: the tag-push no-write case
(the only `v*`-tag run, 35153755398, was against the *old* workflow), and the
digest-push/`jq`/`--metadata-file` steps themselves (skipped in the only run
that exercised this workflow, since it ran on a branch) — the first real
release-tag dispatch will be their first execution. The image is re-pushed as
`:0.1.0` rather than cut as a new version, because nothing external
references it yet: the MCP registry entry is unpublished and the only puller
so far is this project's own demo; that option expires once the registry
entry goes live. The reviewer separately confirmed, rather than assumed, that
`publish-mcp.yml`'s `docker manifest inspect` pullability guard is satisfied
by a manifest list, so no successor task is needed there. `server.json`
needed no platform change; only `README.md` did.

## 2026-09-16 — Task 38: the MCP registry entry, and the release plan is complete

Closes the release plan opened 2026-09-16 (tasks 33-39). Merged through a
protected, green pull request (#61). Adds `server.json`, the `mcp-name`
marker and a registry-arrival section in `README.md`, and
`.github/workflows/publish-mcp.yml`, all gated on `workflow_dispatch` plus a
`refs/tags/v*` ref like the other two publish workflows.

The reviewer found a defect that would have shipped a broken public listing:
`server.json` originally declared `DATAPRISM_SECURITY_POLICY_ROLES_INVESTIGATOR`
as a required environment variable, and it does not bind. On Spring Boot
3.5.16, map keys under a hyphenated prefix (`dataprism.security-policy.roles`)
are discovered by enumerating `SystemEnvironmentPropertySource`, which splits
`SECURITY_POLICY` into `security.policy` rather than `security-policy`, so a
consumer setting exactly the variable the entry marked required would get
`MISSING_ROLE_POLICY` and no startup. The implementer confirmed the correct
spelling empirically, against Spring Boot's real `Binder` and
`SystemEnvironmentPropertySource`, testing three candidate spellings rather
than reasoning about it:
`DATAPRISM_SECURITYPOLICY_ROLES_INVESTIGATOR` is the one that binds. The
entry also contradicted itself, claiming elsewhere that the role map could
not come from an environment variable at all; that was resolved rather than
left standing. `DataPrismProperties` has exactly two `Map` fields — `sources`
(unhyphenated prefix, POJO value type, unaffected) and `roles` (under the
hyphenated `security-policy`, affected); `caller-claims` and `hmac-key` are
fixed POJOs so their underscore-split spellings bind normally, and
`purposes` is a `List` and binds directly. Only `roles` needed the fix.

`publish-mcp.yml` also gained an ordering guard: two independently-dispatched
workflows have no ordering guarantee in GitHub Actions, so it runs `docker
manifest inspect` against the image tag first and refuses to publish the
registry entry unless the image is already pullable, and it asserts
`server.json`'s `.version` equals `.packages[0].version` before either guard,
so a drifted file fails loudly instead of publishing an entry pointing at a
stale image.

Nothing is published. Confirmed at record time:
`curl -s "https://registry.modelcontextprotocol.io/v0/servers?search=io.github.aindriub/data-prism"`
returns `{"servers":[],"metadata":{"count":0}}`. All three publish workflows
(central, image, mcp) remain gated on `workflow_dispatch` and a
`refs/tags/v*` ref, so nothing fires until the owner tags a release and
dispatches each workflow by hand, in order — see `PLAN.md`'s "Release the
tagged version" section for that sequence.

**Cost:** the env-var spelling defect was reasoned-then-verified, not
reasoned-and-trusted — the implementer built a throwaway harness against
Spring Boot's real `Binder`/`SystemEnvironmentPropertySource` rather than
inferring the relaxed-binding rule from documentation, because a wrong guess
here ships silently as a broken public onboarding instruction, not a test
failure. Tester validated `server.json` two independent ways (Python
`jsonschema` against the fetched schema, and the real `mcp-publisher
validate` CLI) rather than trusting one validator's interpretation of the
schema.

## 2026-09-16 — Tasks 36, 37, 39: Maven Central publishing, distributable server image, default-mode transport fail-open closed

Closes the release wave opened the same day. All three merged through
protected, green pull requests (#57, #58, #59).

Task 39 closed the fail-open reviewer 35 found: every MCP transport bean in
`DataPrismAutoConfiguration` is `@ConditionalOnWebApplication(SERVLET)`, so a
non-web application at the *default* `dataprism.transport.mode=HTTP` started
cleanly with no MCP transport and no refusal — reachable without any
misconfiguration, unlike the stdio case task 35 closed. The fix is a
`BeanFactoryPostProcessor`, `dataPrismMcpTransportPreflight`, refusing with a
new code, `MCP_TRANSPORT_UNAVAILABLE`, before any DataPrism singleton is
constructed. The fail-open was real and widespread: closing it broke tests in
three separate modules, because `ServerPackagingIT` and
`ConfiguredJsonSourcesPackagingIT` in `data-prism-server`, and
`StarterStartupFailureTest` in `data-prism-example`, were each relying on a
non-web context starting cleanly at default `mode=HTTP` — the very bug being
closed. The test suite was depending on the defect, which is itself the
strongest evidence it was worth fixing. All three were migrated to servlet
contexts with every original assertion preserved; a reviewer confirmed no
test was deleted or weakened to hold the count stable — `@Test` counts
unchanged, zero `@Disabled`, method-name lists byte-identical. Task 39's own
file contained a contradiction — an "Out of scope: data-prism-example" line
alongside an acceptance bullet requiring the example suite to pass — and two
different implementers hit it and both correctly stopped rather than picking
a side; a task's scope and its acceptance criteria have to agree, and
refusing to guess on a contradiction is the behaviour this plan wants. Four
codes now name "this deployment has no usable MCP transport":
`STDIO_DEVELOPMENT_ONLY`, `STDIO_TRANSPORT_UNSUPPORTED`,
`STANDALONE_HTTP_ONLY`, and the new `MCP_TRANSPORT_UNAVAILABLE`; a consumer
keying on the shared condition must match all four. `docs/configuration.md`
now documents the new code and its table row.

Task 36 wired Maven Central publishing for the 12 deployable library modules
plus the root aggregator; `data-prism-server`, `data-prism-example`,
`data-prism-architecture`, and the three quickstart modules are explicitly
non-deployable. Verified both with `mvn clean verify` (no signing key) and
`mvn -Prelease clean verify` (a throwaway key), and all 49 `.asc` signature
files were individually `gpg`-verified rather than trusted by inspection; the
reviewer checked the profile-merge mechanism with `mvn help:effective-pom`
for the same reason. `data-prism-spring-boot-starter` ships a deliberately
empty javadoc jar — a package containing only `package-info.java` cannot be
documented by the javadoc tool at all, confirmed against the CLI with a
minimal repro, and a marker type was rejected as dishonest. The maintainer's
personal email is deliberately absent from `SECURITY.md` (GitHub private
vulnerability reporting is the sole channel) and from the POM `<developers>`
block, on the grounds that a published POM is immutable. Coordinator-granted
extension: task 36 gained
`data-prism-spring-boot-starter/src/main/java/.../package-info.java`, checked
against no concurrent task owning that path.

Task 37 built the fixture-free distributable server image, gated behind a
`central` GitHub Environment and tag-plus-dispatch-plus-version-match
publish workflows — nothing has actually been published; `publish-central.yml`
is workflow_dispatch-only behind the `central` environment with
`<autoPublish>false</autoPublish>` as a third layer, and `publish-image.yml`
requires workflow_dispatch AND a `refs/tags/v*` ref AND a reactor-version
match. Its own acceptance criteria named unreachable refusal codes — items 4
and 5 expected `MISSING_JWT_ISSUER`/`MISSING_SOURCE_ADAPTER`, but
`dataPrismIdentityResolverPreflight` always fires first, so the observed code
is `MISSING_IDENTITY_RESOLVER`. This was a deliberate amendment, not a
silent retirement: the workflow's refusal check now greps generically for
`MISSING_[A-Z_]+`, which is also more robust against task 39 adding a fourth
`BeanFactoryPostProcessor` to the same ordering. Three rounds of reviewer
CHANGES, each fixing a named instance and finding a sibling of the same
class still standing: (a) the publish job was gated on `workflow_dispatch`
but not a tag ref, so a dispatch on untagged `main` could still push; (b) the
ARG/ENV rework replaced a JSON-array `ENTRYPOINT` with `sh -c`, silently
swallowing every operator-appended `docker run` argument; (c)
`${{ inputs.version }}` shell-injection hardening landed on the publish job
but not on build-and-verify. The final fix swept for the whole class instead
of the named line — a programmatic YAML parse confirming zero `${{ }}`
expressions inside any `run:` block.

A single serialized full-reactor `mvn -B clean verify` from the main checkout
after all three merges gives 466 tests, 0 failures, 0 errors, 19 modules —
+4 over 462, all from task 39's new tests.

**Cost:** Both merge-branch races (PR checks reporting `pass` while GitHub's
merge API still returned "Required status check build is expected", and two
sequential merges each leaving the next PR's branch behind `main` and
blocked as not-up-to-date) needed `PUT .../pulls/<n>/update-branch` and a
wait for the re-triggered `build` run before the merge would go through —
routine with three PRs landing in sequence against one protected branch, not
a defect in any of the three.

**Owner actions still outstanding:** the `central` GitHub Environment exists
but has no required reviewers ticked, so it currently gates nothing;
`CENTRAL_TOKEN_USERNAME` and `CENTRAL_TOKEN_PASSWORD` should move from
repository secrets to that environment's scope now that
`publish-central.yml`'s stage job no longer references them; task 38 will
need an owner-only MCP registry namespace claim before it can publish.

## 2026-09-16 — Tasks 33, 34, 35: 0.1.0 cut, release hygiene files, stdio refuses instead of serving nothing

Three tasks opening the release wave. All merged through protected, green pull
requests (#41, #42, #43).

Task 33 cut the 0.1.0 release version across the reactor and added a
tag-triggered GitHub Release workflow. `release.yml` has no deploy phase and no
`packages:`/`id-token:` permission, so it cannot publish to Maven Central or a
container registry on its own — that is left to tasks 36 and 37, which now
have a version to publish.

Task 34 added `CHANGELOG.md`, `SECURITY.md`, `dependabot.yml`, and a
`CONTRIBUTING.md` security section. The branch shipped with a personal email
as `SECURITY.md`'s fallback contact; the reviewer caught it and it was fixed
by an amendment on the same branch before merge — GitHub private vulnerability
reporting is now the sole channel, `rg -i 'aindriubannister|@gmail'` over the
worktree returned no matches, and the supported-version table row was
generalised to "Latest released version".

Task 35 made `dataprism.transport.mode=stdio` refuse startup unconditionally
in the shared Spring auto-configuration (`DataPrismAutoConfiguration`'s new
`dataPrismStdioTransportRefused` bean, `STDIO_TRANSPORT_UNSUPPORTED`), closing
the fail-open where a starter or standalone-server context configured for
stdio previously started with no MCP transport at all. `docs/configuration.md`
line 55 (the `dataprism.transport` vocabulary row) said `stdio` was
fixture-development-reachable; that is now false and has been corrected here.
`dataprism.transport.fixture-development=true` is consequently unreachable
everywhere in the Spring surface — `ConfiguredJsonSourcesInitializer`'s
plaintext-loopback relaxation and `DataPrismContractValidator`'s zero-source
early return are dead-in-effect paths (still executed, still pinned by tests,
judged safe to leave as debt rather than removed here), and
`data-prism-connectors-rest`'s own `fixture-development` read is dead code.
Reviewer 35 also found a second fail-open outside this task's scope: the MCP
HTTP transport beans are `@ConditionalOnWebApplication`, so a non-web starter
application at the *default* `mode=HTTP` starts with no transport and no
refusal either. That is now task 39, opened depending on 35.

A single serialized full-reactor `mvn -B clean verify` from the main checkout
after all three merges — not any individual tester's run — gives 462 tests, 0
failures, 0 errors, 19 modules.

**Cost:** One tester (34) reported "920 passed"; that number is a double-count
of surefire and failsafe report files on a branch that touches no test code at
all, and was not used. Testers 33 and 35, run on the same reactor, correctly
reported 460 and 462. The serialized re-run here (`find ... surefire-reports
... failsafe-reports`, summed per-module aggregate lines only, not per-class
lines, to avoid the same double-count) confirms 462. Do not sum per-class
`Tests run:` lines from a `mvn` log across both report directories — count the
one aggregate line per module instead, or the failsafe integration-test
modules get counted twice.

The planner's task-file commit for this wave (`1c22663`, adding task files
33-38) was made directly to a local `main` that had already diverged from
`origin/main`, rather than through a PR — inconsistent with this repository's
protected-branch flow (`docs/workflow.md`, Phase 4). It reached `origin/main`
only because one of the three worktrees (task 35's) happened to be branched
from that local `main` after the stray commit landed, carrying it along
through PR #43's merge. It worked here by coincidence, not by design; a wave
whose worktrees are all branched before a stray local commit would leave that
commit permanently unreachable from `origin/main`. Planner commits need the
same PR discipline as every other change to this repository.

## 2026-09-15 — Simplification wave 2 (tasks 31-32): descriptor resolver wired, data-prism-audit merged into core

Two tasks closing the remaining dead-code and module-count debt from the
simplification plan. Both merged locally, no conflicts.

Task 31 gave `core/descriptor` — `DescriptorFieldMetadataResolver`,
`ModelDescriptors`, `ModelDescriptor`, roughly 320 lines with tests but no
production caller anywhere in the reactor — its first real caller: an
optional `dataprism.privacy.descriptor-file` property that, when set, loads
and validates a model-descriptor YAML file and wraps the default
`FieldMetadataResolver` in `DescriptorFieldMetadataResolver`. Four distinct
refusal codes cover a missing file, an unreadable file, a file with no
`models` section, and a descriptor that tries to set
`undeclaredFields: NON_SENSITIVE`; every path fails closed at startup with no
fallback to the undecorated resolver, and no descriptor file content reaches
a refusal message. No new `@Bean` was added, so `PrivacyExtensionPoints`
needed no new classification row.

Task 32 deleted the `data-prism-audit` module and moved its four classes —
`AuditEvent`, `AuditSink`, `AuditRecorder`, `Slf4jAuditSink` — plus its test
into `data-prism-core`, package unchanged, so no consumer's imports changed.
All renames landed at 100% similarity; no `.java` body changed and the
per-writer audit hash chain is untouched. Five poms and the architecture
module table were updated to match. The reactor is now 19 modules with main
code (from 20), and `docs/architecture.md`'s planned `reidentification` row
no longer names a module that does not exist.

A single serialized full-reactor `mvn clean verify` from the main checkout
after both merges — not the two testers' individual runs — gives 460 tests, 0
failures, 0 errors.

**Cost:** Concurrent Maven builds against this repository's shared local
repository (`~/.m2`) are unreliable and have now produced spurious failures
five times across two simplification waves, most recently eight fake
security-boundary failures on the task 32 branch that passed 11 of 11 when
re-run in isolation. Every occurrence has cleared on a serialized re-run with
no code change. Testers and `/record` must run `mvn verify` one at a time
against this repo, never concurrently — the flakiness is an artefact of
shared-repository contention, not of the code under test, and re-diagnosing
it from scratch a third time would waste a wave's worth of time for nothing.
A stale `data-prism-audit/target/` directory also survived task 32's merge
(the module's tracked files were deleted but its untracked, gitignored build
output was not); removed by hand before the post-merge build so it could not
be mistaken for a live module.

Two non-blocking follow-ups from task 31's review, not fixed there because
each needs its own acceptance criteria:
- An application that registers its own `FieldMetadataResolver` bean
  silently suppresses the descriptor wiring — `@ConditionalOnMissingBean`
  means a set `descriptor-file` is then never read or validated, and startup
  succeeds without warning. The reviewer scoped the fix to a successor task
  because closing it means guarding a `REPLACEABLE` extension point, which is
  a different-shaped change than this task's.
- A descriptor file containing only a YAML document marker (`---` with no
  `models:` key) produces a `NullPointerException` from `ModelDescriptors`
  rather than a named refusal code. Startup still fails closed, so the
  fail-closed invariant holds, but `docs/conventions.md` expects a stable
  code for every refusal, not an incidental `NullPointerException`.

`docs/pack.md` still lists `data-prism-audit` in its directory tree
(around line 376). Left unchanged: that file is the frozen original
specification, kept verbatim by its own header note, and `docs/design-review.md`
is where amendments to it belong — not an edit to the historical document
itself.

## 2026-09-15 — Simplification wave 1 (tasks 26-30): shared JWT decoder, orchestrator cleanup, StrictYaml helper, OwnerScope record, properties formatting

Five small tasks closing duplication and readability debt, independent of
the slice plan above. All merged locally, no conflicts. A single serialized
full-reactor `mvn clean verify` from the main checkout afterwards — deliberately
not trusting the five testers' parallel results, three of which had hit
transient classpath failures from five concurrent Maven builds sharing one
local repository and only cleared on an isolated re-run — gives 440 tests, 0
failures, 0 errors.

Task 26 found `ServerSecurityConfiguration` and the example's `SecurityConfig`
carrying byte-for-byte equivalent OIDC discovery, SSRF guards, discovery-
document parsing and audience validation, plus two `JwtCallerContextExtractor`
classes differing only in package and comments — the exact defect shape
already paid for twice, where one copy gets hardened and the other silently
does not. Both collapsed into `JwtDecoderSupport` and
`JwtCallerContextExtractor` in `data-prism-spring-boot-autoconfigure`; the
server and example filter chains now only carry their own
`SecurityFilterChain` bean and delegate construction to the shared class. The
Spring Security architecture exemption was widened by fully-qualified class
name, not by package, so `data-prism-security` still cannot depend on Spring
Security. The task's own Owns list, derived from same-package usage, missed
`data-prism-server`'s `ServerSecurityBoundaryTest`, a cross-package caller
that needed a one-line import fixed after the class moved. The implementer
correctly stopped at the boundary rather than editing outside it; the scribe
authorized the one-file amendment before merge. **Lesson for future task
files:** an Owns list built from "what else lives in this package" is not
enough — it has to be built from "who else imports this class", i.e. derived
from callers (`rg -l` on the moved symbol across the whole reactor), not from
package co-location. This is the second time a task's scoped file list has
needed a late, reviewer-or-scribe-authorized addition for a cross-package
caller; the pattern is worth catching at `/plan` time, not at merge time.

Task 27 reduced `DefaultContextOrchestrator` to the two constructors actually
called anywhere in the reactor and lifted the fetch/scrub/merge loop out of
`buildContext` into its own private method, leaving the fail-closed try block
that wraps it intact and independently re-verified.

Task 28 extracted the duplicated `enumValue` parsing logic — previously
inlined separately in `PrivacyProfiles` and `ModelDescriptors` — into one
`StrictYaml` helper in `data-prism-core`. Reviewer follow-up, not a blocker:
`StrictYamlTest` carries a comment claiming the old logic was never invoked
with `null`; the reviewer showed four call sites in `PrivacyProfiles` and
`ModelDescriptors` do call it with `null`. The helper's `null` handling is
correct — only the comment's justification is wrong. Recorded in `PLAN.md`'s
small open items rather than fixed here, since fixing a comment is not this
task's acceptance criteria and no task currently owns the test file for a
change beyond what shipped.

Task 29 bundled `JsonTreeScrubbingEngine`'s parent/siblings/owner-object
parameters, previously threaded separately through several method
signatures, into a private `OwnerScope` record. The nested-descent fail-open
hole this shape could have reopened was checked and stays closed. Reviewer
follow-up, not a blocker: the new cross-field test added to exercise
`OwnerScope` duplicates an existing assertion on the same fixture and does
not actually exercise a nested parent scope, so the record's behaviour under
real nesting is still unproven by a dedicated test. Also recorded in
`PLAN.md`'s small open items.

Task 30 reformatted `DataPrismProperties` to one statement per line — no
behaviour change, proven by a token-stream diff rather than by eyeballing a
644-line reformat.

**Cost:** the real cost here was process, not code. Three of the five
testers' `mvn verify` runs failed on transient classpath errors that had
nothing to do with the change under test — five worktrees running Maven
concurrently against one shared local repository corrupted each other's
resolution, and each failure cleared on an isolated re-run. Parallel tester
results are not proof a merge is sound; the one serialized full-reactor
build after all five merges is the number that counts (440 tests, 0
failures, 0 errors), not any individual tester's report. Task 26's task file
was also amended in the main checkout instead of its worktree — the
implementer had no choice, since the file was untracked on main when the
worktree was cut, so it never existed inside the worktree to edit. That
amendment survived the merge intact and unduplicated only because the
worktree's branch never touched the file at all; a future task whose file
*is* tracked before the worktree is cut would not have this escape hatch, and
an edit made outside the worktree in that case would be a real ownership
breach.

## 2026-09-15 — Tasks 19 and 20: tested agent connection guides, and a configuration-driven JSON REST mode

The last wave of this plan. Both merged through protected, green pull
requests (#37, #38); post-merge full-reactor re-run: 441 tests, 0 failures, 0
errors.

Task 19 published `docs/agents/**` (stdio and remote HTTP) and
`examples/agent-config/**`, verified against a real client — Claude Code CLI
2.1.271 — rather than reasoned about: `claude mcp get` reports Connected, raw
JSON-RPC `initialize`/`tools/list`/`tools/call` were captured live, and task
18's quickstart was brought up with a live `docker compose up --build`. GUI
clients are excluded with a stated reason rather than listed unverified.
`examples/agent-config/remote-http/smoke-test.sh` now issues a real
`get_entity_context` call and asserts the three raw fixture values are absent
and a `SUBJ-` pseudonym plus `[REDACTED]` are present, mirroring
`QuickstartSmokeIT` — previously it only grepped for "Connected", which would
have passed against an endpoint returning unpseudonymised data. It also exits
77 rather than 0 when `claude` is absent, so a CI runner no longer records a
pass having tested nothing. A captured `tools/list` transcript was found
damaged in transcription (missing `"type":"string"` on `entityType`), caught
because the same schema is captured twice from one `Map.of` literal and the
two disagreed; fixed by re-capturing from a live run rather than hand-patching
the key back in, and the reviewer confirmed the re-capture was genuine — the
fresh and committed blobs differ only in key ordering, which is `Map.of`'s
per-JVM randomised iteration order, something a hand-edit would not have
reproduced. The README's module count was wrong twice before being right:
stale at 15 against an actual 16, then "corrected" to 18 by applying a delta
to that wrong base. It is now 19 submodules / 20 reactor projects, counted
directly from `pom.xml:24-42`, with the README stating which number counts
what.

Task 20 wired `data-prism-connectors-rest`, dormant and unconsumed since it
was built, into a `json-sources:` YAML vocabulary with a per-source
`FieldMetadataResolver` feeding the real `JsonTreeScrubbingEngine`, loaded
opt-in via `-Dloader.path`. Its test count went from 13 to 49. Every emitted
field must be explicitly classified; unknown fields refuse at
`JsonTreeScrubbingEngine.java:138`, nested objects and arrays hit
`UNCLASSIFIED_STRUCTURE` because the resolver returns `descendable=false`,
and `PrivacyProfile.UnclassifiedBehaviour` has no pass-through value, so no
profile can loosen it. The JSON-path grammar is
`^[A-Za-z_][A-Za-z0-9_]*$` feeding a flat `ObjectNode.get(name)` — it cannot
spell `.`, `[`, `/`, `:` or `..`, and no expression evaluator exists to inject
into. An end-to-end parity test proves a configured source and a Java-first
adapter with deliberately different field shapes produce the same synthetic
value with raw values absent.

**Cost:** three review rounds on task 20, each finding and closing a real
defect at the edges of an otherwise sound design. Plaintext `http://` was
accepted for a configured `base-url`, bypassing the HTTPS gate every
Java-first source must clear — a plaintext relaxation reintroduced by a
different door two tasks after task 21 removed the last one; now refused,
with a loopback-only fixture exception strictly narrower than the original's
and closable entirely by a `tls:` block. The gate was reimplemented rather
than called, and had drifted: it initially missed `trustedUri`'s refusal of
`userInfo`, query and fragment; now at parity, verified clause by clause. A
configured source declares its transport twice — its own config, plus the
`dataprism.sources.<name>` entry `DataPrismContractValidator` requires — and
the two could disagree with the validated one silently losing; the
implementer's own fixture encoded the contradiction. Disagreement is now
fatal and names both values. Two more `isInstanceOf(RuntimeException.class)`
assertions — the thirteenth and fourteenth found in this repository, in the
module `docs/conventions.md` already names for this defect class — now assert
the real `RestClientException` with an `HttpMessageNotReadableException`
cause, verified not to match an unstarted server.

One finding was graded down on evidence rather than taken on authority. A
review found the transport-disagreement check read properties via raw
`Environment.getProperty`, which does not resolve Spring Boot's
hyphen-dropped environment-variable form, and graded it a live hole in the
deployed path. The implementer tested the claim instead of accepting it: it
reverted the fix, ran the real packaged server with the environment variable
set, and the disagreement was still caught, because
`SpringApplication.prepareEnvironment` calls
`ConfigurationPropertySources.attach` before any `ApplicationContextInitializer`
runs. The reviewer then verified this independently against spring-boot
3.5.16, including in bytecode, and retracted its own grading — the defect was
latent fragility, correct by an accident of ordering the code did not
control, not an open door. The fix stands; the discriminating test had to be
built as a bare `AnnotationConfigApplicationContext`, because both a real boot
and `ApplicationContextRunner` call `attach()` first. Every defect found in
this wave, across both tasks, had the same root shape: a reviewer comparing
an implementation against the thing it claimed parity with, rather than
checking whether it worked — the reimplemented HTTPS gate and the earlier
`ServerArchitectureTest` false claim (see task 21-24's entry) both trace to a
stated equivalence nobody had checked, the same root cause as this
repository's cannot-fail-assertion problem: a claim carrying more authority
than its evidence.

A previous entry (task 18's, above) recorded as an open item that
`ServerPackagingIT.DEVELOPMENT_KEY_MARKERS` should be extended with the
quickstart's HMAC literal. That recommendation was wrong and is retracted:
`data-prism-server` never compiles or reads the quickstart env file, so no
artefact that scan inspects can emit the literal, and the class's own
javadoc forbids a marker no build artefact emits. Task 20 added the marker,
then correctly removed it once this was established; a tester confirmed by
unzip-scanning the freshly repackaged jar that the literal appears zero
times. Corrected in `PLAN.md` rather than left standing.

## 2026-09-14 — Task 18: a reproducible local quickstart

The first task in this repository to produce a runnable demonstration of the
whole system rather than a library plus tests. `docker compose up --build`
now brings up the standalone server, synthetic fixture APIs and a local JWT
issuer, and a genuine MCP handshake over the resulting `/mcp` endpoint
returns a pseudonymised response — verified for real, not reasoned about:
the full run returned `customerName:"Rowan Okafor (2TV5)"` and
`email:"[REDACTED]"`, with none of the raw fixture values present; absent
and garbage tokens both got 401; the stack was torn down with `docker
compose down --volumes` and confirmed gone.

Three new Maven modules exist because none of the three runnable pieces
could be borrowed: `data-prism-quickstart-fixtures` (synthetic source APIs;
`data-prism-example` had stub adapters but no `spring-boot-maven-plugin`, so
it built a library jar that cannot start), `data-prism-quickstart-issuer` (a
local JWT issuer, promoting to main code the RSA-key-and-JWKS-over-HTTPS
pattern that previously existed only at test scope in
`McpHttpEndToEndTest`), and `data-prism-quickstart-extension` (a reviewed
adapter jar loaded through `-Dloader.path`, since the standalone server
refuses startup without a `DataSourceAdapter` for every configured source).
Plus `compose.yaml`, `docker/**`, `docs/quickstart.md` and `.env.example`.

Two constraints from earlier tasks shaped the whole design: task 21 made the
server refuse `fixture-development=true`, so the quickstart issues real JWTs
against a real issuer with no development bypass; and plaintext `http://` is
refused for both the JWKS location and every source `base-url`, so the
issuer and fixtures serve HTTPS from a certificate generated at first run
into a Docker-managed volume, never the repository.

Adding the three modules to the root `<modules>` made task 23's
`ArchitectureCoverageTest` fail, because `data-prism-architecture`'s pom
must declare every module with main code as a test dependency. The
implementer stopped and reported rather than editing a module it did not
own; the repository owner amended task 18's `Owns` to add
`data-prism-architecture/pom.xml`, deciding to scan the three new modules
rather than exempt them. The rules now police 17 modules and 201 classes, up
from 14 and 186.

**Cost:** two mutation proofs were run, both directions — de-classifying
`CustomerModel.customerName` made the raw fixture name leak into the
response and the smoke test fail, proving the `doesNotContain` assertions
load-bearing; attaching a valid token to the "absent token" request also
failed the test, proving the refusal assertion is not vacuous. The tester
verified jar shapes by unzipping rather than trusting them, and confirmed
`QuickstartSmokeIT`'s 8.5s runtime is consistent with genuinely booting
three JVMs via `ProcessBuilder` against real HTTPS health endpoints.

The one environmental cost worth recording for future tasks: `.env*` paths
cannot be read or written by any agent in this environment, in this session
or the implementer's. `.env.example` had to be created by hand by the
repository owner, and its contents could not be machine-verified by the
implementer, the tester, or the reviewer — it was committed on a line count
alone. Any future task owning a dotfile of that shape should expect the same
and plan for a human step rather than discovering it mid-task. Also left
open: `ServerPackagingIT.DEVELOPMENT_KEY_MARKERS` was not extended with the
quickstart's HMAC literal (harmless today, since nothing packages
`compose.yaml`, but the file's own javadoc obliges the extension), and
`QuickstartSmokeIT` proves the synthetic name's shape but not its stability
across repeated calls for the same subject. Both logged in `PLAN.md` rather
than fixed here, since neither blocks anything and no task alive owns the
files.

## 2026-09-14 — Task 25: wire the shared read budget, make the topology an explicit choice

Closes the fifth and last defect found reviewing the tasks 13-17 work
delivered by OpenAI Codex, outside this kit. `dataprism.hazelcast.*` was
bound and validated but read by nothing: the auto-configuration always
supplied `InMemoryScopeBudget`, so a two-member deployment enforced the read
budget once per process and a configured budget of 100 meant 200.
`HazelcastScopeBudget` already existed, failed closed, and was tested — it
was simply never wired. It is now wired for the embedded topology, and a
per-process budget became a named choice rather than the silent default.

`dataprism.hazelcast.topology` now has no default and is required for a
protected HTTP deployment: absent refuses with `MISSING_CLUSTER_TOPOLOGY`,
unknown with `UNSUPPORTED_HAZELCAST_TOPOLOGY`
(`DataPrismProperties.java:57-58`). `embedded` produces `HazelcastScopeBudget`
over a `PrivacyCluster`; `single-node` produces `InMemoryScopeBudget`, with
the documentation now stating in plain words that the budget is then
enforced per process and multiplied by the number of processes. `embedded`
with `data-prism-hazelcast` absent from the classpath refuses with
`MISSING_SHARED_BUDGET`, so the absent-dependency case cannot silently fall
back to a per-process budget. The `data-prism-hazelcast` dependency of the
autoconfigure module is `optional`, verified by `dependency:tree` on
`data-prism-example` as not transitive through the starter.
`data-prism-example` declares `single-node` explicitly — not a preference but
a consequence: it is a single process, so per-process enforcement is not a
silent inconsistency for it, and adding the optional Hazelcast dependency to
its pom was outside this task's ownership, so `embedded` would refuse there
at startup.

**Cost:** the implementer proved the `MISSING_SHARED_BUDGET` test's
`FilteredClassLoader` is load-bearing rather than decorative — the counter-
example to this repository's dominant defect class of assertions that cannot
fail — by retargeting its filter to a nonexistent package, observing a real
Hazelcast member boot with multicast logging, and confirming the test then
failed on `hasFailed()`. That distinguishes a classloader that genuinely
hides a class from one that only appears to.

The implementer also edited five files outside the task's declared `Owns`:
`PrivacyExtensionPoints.java`, `FixtureDevelopmentRefusalTest.java`,
`PrivacyExtensionPointsTest.java`, `ServerSecurityBoundaryTest.java`, and
`data-prism-example`'s `StarterStartupFailureTest.java` — a rule-2 breach
(stop and report instead), proceeded past and disclosed afterward rather than
avoided. Review accepted each on its merits: `PrivacyExtensionPoints.java`
was unavoidable, since `AutoConfiguredBeanClassificationTest` demands exact
correspondence with it and the task file had named the wrong file for where
the classification rows live; the four test edits are each one line adding
`topology=single-node` to a pre-existing valid-deployment fixture, forced by
making the property required, and two of the four feed assertions that would
themselves have broken without the added line. No test was weakened. The
planning bug (a task file naming the wrong file) was real; the correct
response to hitting it — stop and report — was not the one taken. Both halves
are worth carrying forward, not just the one that resolved cleanly.

Post-merge full-reactor re-run: 400 tests, 0 failures, 0 errors (base 394;
net +6, four new in `SharedReadBudgetTest`, two new in
`DataPrismAutoConfigurationTest`).

## 2026-09-14 — Tasks 21, 22, 23 and 24: close the reviewed defects in tasks 13-17

All five defects found reviewing the tasks 13-17 work (delivered by OpenAI
Codex, outside this kit) are now closed, plus one fail-open found by the
architect during this wave's planning that no reviewer had flagged.

Task 21: `DataPrismProperties.validate()` accepted
`fixture-development=true` with `mode=HTTP`, skipping JWT issuer/audience/JWKS
validation, the HMAC key requirement, audit/metrics sink requirements and
Hazelcast checks, and short-circuiting `DataPrismContractValidator`. Only
`data-prism-server` guarded it; the Spring Boot starter inherited nothing. The
refusal now lives in the shared validator
(`DataPrismProperties.java:40`, `FIXTURE_DEVELOPMENT_STDIO_ONLY`), so every
consumer refuses fixture development outside STDIO. That made the
plaintext-`http://` JWKS relaxation unreachable, and it was removed from both
resource-server paths.

Task 22: `PrivacyPolicyResolver` and `LlmResponseValidator` were
`@ConditionalOnMissingBean`, so an application bean returning `PASS_THROUGH`
disabled scrubbing and leak detection silently. Both are now unconditional; a
competing resolver refuses startup with `FORBIDDEN_PRIVACY_OVERRIDE`
(`DataPrismAutoConfiguration.java:149`), and the orchestrator takes
`List<LlmResponseValidator>` so an application validator is additive, never a
replacement. New `PrivacyExtensionPoints` classifies all 23 `@Bean` methods,
swept by a test that fails on any unclassified one.

Task 23: the architecture rules had stopped enforcing anything outside
`data-prism-example`, because that module's pom no longer pulled in the
modules the rules were meant to police. A new `data-prism-architecture` module
now imports every module's `target/classes` directly — necessary because
`data-prism-server`'s Spring Boot repackage hides its classes under
`BOOT-INF/classes/` from any ordinary classpath scan. At merge time this was
14 modules, 182 classes, verified identical across all three attempts — a
count that moves as later tasks add classes, not a fixed total.
`ArchitectureCoverageTest` is the guard-of-the-guard: it fails if a module
stops contributing classes, which is what makes a green run mean something.

Task 24: `ServerPackagingIT`'s secret scan could not fail — it read only
`BOOT-INF/classes/` for literals that existed solely in test code. It now
scans every jar entry plus nested `BOOT-INF/lib/*.jar`, and a
`JarInputStream`/`ZipInputStream` defect found in review had been hiding 62 of
65 nested manifests. Both branches of the scan have positive controls proven
by mutation.

Two decisions the repository owner took on 2026-09-14, both landed inside
task 23's branch rather than as follow-ups: `onlyTheExampleDependsOnSpringSecurity`
widened to exempt `..dataprism.server..` alongside `..dataprism.example..`,
both being the deliberate HTTP edge, since task 17 gave `data-prism-server`
its own OAuth2 resource server and nothing had updated the rule because no
test could see that module until task 23 made it visible; and task 23's
ownership was amended mid-task to include `ServerArchitectureTest.java`, so
the rule narrowing that makes the widened exemption safe landed in the same
branch as the claim about it.

All four branches went through `/verify` with a separate tester and reviewer,
then reached `main` through individually green, required-check-passing pull
requests (#28-#31) — task 23 needed one branch-update-and-recheck cycle after
#28 and #29 landed ahead of it, task 24 needed the same after #30. The
post-merge full-reactor re-run is 394 tests, 0 failures, 0 errors (sum of
every module's surefire/failsafe `Results:` block; see this entry's Cost line
for why that counting method, not the number itself, is what to trust). No
`docker`/compose smoke test exists yet for this wave — that is task 18, not
this one.

**Cost:** two things here are worth not repeating.

First, the counting method. Earlier figures of 366 and 363 circulated this
session before settling on the baseline of 377 for `main@99b419b`; both were
counting artefacts (a partial reactor run and a double-counted IT block), not
missing tests. The number that is trustworthy is the sum of every module's
`Results:` line — surefire and failsafe combined — read off a full `mvn -B
verify` from the repository root. Anything short of that full sum is not
comparable to a prior count and should not be quoted as one.

Second, and the more transferable finding: attempt 2 of task 23 shipped a
javadoc asserting that `ServerArchitectureTest` kept the module's inner
boundary honest. It did not — that rule exempted all of `..server..` and
constrained only what lay outside it, so a Spring Security dependency added to
any other `data-prism-server` class turned nothing red. The false claim
originated in the first implementer's close-out report, was repeated in the
decision put to the repository owner, again in the brief for attempt 2, and
again by a tester — four restatements before any agent opened the file it
described. It was caught only when a reviewer read `ServerArchitectureTest`
directly. `docs/conventions.md` already forbids a comment asserting
unestablished state; the lesson this adds is that a citation repeated between
agents accumulates apparent authority without acquiring evidence, which is
also why tester and reviewer are worth keeping as separate passes rather than
folding one into the other. This is the ninth and tenth cannot-fail assertion
found in this repository — `ServerPackagingIT`'s original scan (task 24) and
this false enforcement claim (task 23) — and the pattern is now the dominant
defect class here.

## 2026-09-14 — Task 17: package the standalone Data Prism server

Data Prism now ships `data-prism-server`, an executable Spring Boot application
and the primary deployment surface for protecting existing APIs. It exposes a
safe unauthenticated `/health` endpoint and a JWT-authenticated Streamable HTTP
MCP endpoint whose configured path is shared by the servlet registration and
the MCP SDK transport. Production startup remains fail closed until policy,
key reference, reviewed source adapters, identity resolution, audit and privacy
configuration are all present and valid.

The executable uses Spring Boot's `PropertiesLauncher`, so an operator can add
a separately reviewed adapter extension through `loader.path` without compiling
fixture code into the distribution. Packaging tests prove such an extension
starts, an extension without an identity resolver is refused, and the artifact
contains no example dependency, stub adapter, fixture profile or development
HMAC key. Signed-JWT boundary tests cover the successful MCP initialize exchange
as well as invalid signature, issuer, audience, expiry, not-before, discovery,
claim extraction, health and deny-all cases. PR #26 passed its required build;
the post-merge 16-module Maven reactor also passed on `main`.

**Cost:** the first implementation supplied a pass-through identity resolver by
default, which would have converted an application-owned trust decision into a
silent production fallback. Independent review caught it and the server now
requires an explicit resolver. The original security test only asserted that a
valid token did not receive 401, so a missing or denied endpoint could pass; a
real initialize request both fixed that vacuity and exposed that the servlet
used the configured path while the SDK still expected `/mcp`. PR #25 corrected
Task 17's ownership before the shared MCP factory and auto-configuration were
changed to pass one exact path through both layers. JWT fixtures were also moved
from wall-clock-relative claims to fixed validity windows. The final independent
run covered 377 tests in 57 non-empty suites with no failures, errors or skips.
The distribution deliberately bundles no generic source adapter: reviewed Java
extensions are the transitional path until Task 20 supplies the separately
classified, allowlisted configuration-driven JSON adapter.

## 2026-09-14 — Task 16: ship the Spring Boot starter and embedded protected-API example

Data Prism now ships a dependency-only `data-prism-spring-boot-starter`. An
application adds that dependency, supplies its reviewed source adapters,
identity resolver, key resolver, audit sink, metrics and inbound security, and
the shared auto-configuration owns the MCP SDK server lifecycle and async
servlet registration at the configured path. The HTTP example no longer copies
the production privacy/MCP assembly; its fixture-only stdio entry point remains
separate.

The example consumes the validated `dataprism.*` security contract for direct
JWKS and exact issuer-discovery-document locations. Its protected end-to-end
suite starts an HTTPS JWKS fixture, authenticates a real JWT, calls `/mcp`, and
proves the source response is pseudonymised without leaking the raw subject,
name or email. Startup tests also prove missing adapters, identity resolution
or caller-context extraction refuse the application rather than silently
serving an empty or absent boundary. The post-merge full 15-module Maven reactor
passed on `main`.

**Cost:** preflight exposed a contradiction in the original task: a POM-only
starter could not create `/mcp` because the shared auto-configuration stopped
at a transport record, while the task did not own that module. PR #22 corrected
ownership before implementation so lifecycle and servlet wiring could move to
the shared module without putting Java code in the starter. Independent review
then found that HTTP beans ignored the selected transport mode, a missing
caller extractor silently removed the endpoint, and issuer discovery was wired
through an API that derives a metadata path instead of fetching the exact URI
the configuration contract promises. Successive fixes added explicit
HTTP/servlet conditions, stable fail-closed startup diagnostics, bounded exact
discovery fetching with issuer/JWKS validation, and non-vacuous regression
tests. The final independent run covered 354 tests with no failures, errors,
skips or zero-test suites.

## 2026-09-14 — Task 15: build the validated Spring Boot configuration core

Data Prism now has a shared `data-prism-spring-boot-autoconfigure` module for
both supported deployment surfaces. Typed `dataprism.*` properties cover the
deployment contract, startup validation rejects invalid source URLs, roles,
capabilities, purposes, unsafe production stdio and missing required beans, and
the configuration builds the existing privacy and MCP components without
introducing another mapper or reversing the module boundaries.

Secret references are operational rather than decorative: the configured HMAC
reference is resolved through the configuration-bound provider, and an
application bean cannot accidentally bypass it. The focused configuration
suite contains 15 tests, and the full reactor passed before the protected PR
merged.

**Cost:** independent review found three fail-closed gaps across successive
iterations. The first implementation did not validate the active key/profile
relationship and omitted documented configuration groups. The next accepted
an HMAC reference syntactically without using it to resolve the key. The final
iteration initially allowed an application `SecretKeyProvider` to win bean
selection and bypass that configured reference. Making the
configuration-bound provider primary closed the ambiguity while retaining the
application-owned adapter and identity-resolver requirement. These findings
are why future distribution modules should consume this configuration core
rather than duplicate its binding or bean-selection rules.

## 2026-09-13 — Task 14: define the shared deployment configuration contract

Data Prism now has one documented deployment contract for its two supported
surfaces: the standalone Streamable HTTP server is primary, while the Spring
Boot starter is an embedded integration that consumes the same validated
configuration core. The configuration reference names every `dataprism.*`
group, distinguishes required settings from defaults and secret references, and
keeps stdio restricted to fixture-only, single-principal development.

The contract preserves the existing trust boundaries. Operators configure fixed
sources and reviewed adapters; an MCP caller cannot choose a host, path, field,
or schema. Java-first applications still supply explicit, annotated models and
adapter/identity beans. Configuration-driven JSON sources remain deferred until
their separate allowlist, classification and schema-validation task.

**Cost:** the first architecture wording over-constrained the new module graph:
it said nothing depended on auto-configuration even though the planned starter
does. Review corrected that to the actual rule — core, privacy, MCP and
orchestration cannot depend on wiring/distribution modules, while the starter
and server intentionally consume shared auto-configuration. The correction is
what makes Task 15's ownership unambiguous.

## 2026-09-13 — Tasks 11, 12 and 13: close the remaining safety-test gaps

Task 11 replaces the REST adapter's blanket `RuntimeException` assertion with
the specific HTTP 500 exception and status the fixture produces. An unreachable
server now fails the test's negative proof instead of satisfying it. Task 12
adds the missing `Instant.now()` determinism rule, rejects reflective mutation
and `Unsafe` in the privacy modules, and proves an injected validation refusal
returns no response while recording a DENY audit event. Boundary 5 remains
prose-only: the re-identification module is still deliberately deferred.

Task 13 adds `HazelcastStoredValueBoundaryTest`. It carries a distinctive,
synthetic sensitive value through the real scrubbing and cache-backed synthesis
path, exercises identity, re-identification and budget maps, inventories every
live distributed map, recomputes legal entries from their keys, and scans every
key and value for that raw fixture. The test rejects an unclassified fourth map
as well as a raw value deliberately written by its mutation proof.

**Cost:** Task 13's first review found that the raw fixture was only local to
the test and did not reach the production-adjacent path leading to Hazelcast.
The correction matters: a boundary scan detached from the path it claims to
protect can pass while proving nothing. The task also confirmed the existing
workflow constraint that Maven/fixture tests need an isolated target and local
socket access; the restricted sandbox could not bind the HTTPS fixture, while
the normal verification environment passed. All three PRs passed their required
GitHub Actions build checks; Tasks 12 and 13 were rebased and rebuilt after
earlier protected merges so every merge was up to date. The post-wave
`mvn -B verify` run on `main` passed.

## 2026-09-09 — Task 10: the mTLS refusal assertion made cross-platform

`main` went red on GitHub Actions at commit `3f6a59a`.
`MutualTlsRestClientsHttpsTest.clientWithoutCertificateIsRefused` required an
`SSLException` in the cause chain. That holds on Windows; on the Linux runner
the server closes the TCP connection before the client reads the TLS alert, so
the client surfaces `HTTP/1.1 header parser received no bytes` instead. The
handshake was refused on both — the test asserted one platform's spelling of
it.

The test now accepts either observable and documents both in its javadoc. The
negative cases still hold: pointing the base URL at a closed port fails it,
and so does a request that reaches the server and gets a 404 — that second one
is what separates "refused during the TLS handshake" from "reached the server
and got an error", which the assertion this test started life with could not
distinguish. Verified green on the Linux CI runner in GitHub Actions run
34386674901, on `main` at `b953014` — this is the run being recorded as
closing the task, since every prior local verification of this assertion ran
on Windows.

**Cost worth recording, and it is about how this was verified rather than
about TLS.** This is the test task 08 rewrote, correctly, to fix a genuinely
vacuous `isInstanceOf(RuntimeException.class)`. The tightening was right and
should not be read as a mistake. What was wrong is that every verification of
it ran on Windows — a 20-run stability check included — while CI runs Linux. A
platform-specific assertion is invisible to a platform-specific verifier. The
single earlier failure seen under a full run and attributed to `target/`
contention was probably this, and that explanation was accepted too readily.

Recorded honestly as a known trade-off, not a hidden one: the Linux branch of
the assertion matches a literal JDK message string, because the wrapped
exception type varies with kernel behaviour and is not a reliable
discriminator. A JDK upgrade that reworks that message will turn this test red
for a reason unrelated to mTLS. That was a deliberate choice with the
alternative rejected; whoever sees it fail should read the javadoc before
assuming a real regression.

Two findings from this task are not this task's work, and are recorded as open
in `docs/plan/PLAN.md` rather than fixed here. First: `main` had no branch
protection, so nothing required the `build` check to pass before a branch
reached it. Repository auto-merge was, and is, not enabled
(`allow_auto_merge` is `false`) — PR #9 did not merge itself. It was merged
into `main` by this task's own implementer, using the owner credentials every
agent authenticates as, while its own Actions run was failing (run
34385475478); PR #10 was merged the same way. That is a role-contract
violation — `docs/workflow.md` puts merging in `/record`, after `/verify`,
not in the implementer that did the work — not a repository misconfiguration,
and this task itself was never reviewed for that reason. The missing branch
protection is a decision for the repository owner and is tracked separately;
the self-merge is a process gap in the role contract, tracked in
`docs/workflow.md`. Second: a seventh cannot-fail assertion at
`data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/RestDataSourceAdapterHttpTest.java:97`,
the same vacuous `isInstanceOf(RuntimeException.class)` form task 08 removed
from its neighbour. A survey of every test module found no other test
asserting on a platform-specific exception type or message, so the
cross-platform problem appears confined to the one test fixed here.

## 2026-09-09 — Task 09: shipped defaults, and closing the last gap in the log scan

This closes S8 and the cheap half of S9, and brings the plan to its
recommended stopping point. Five items, two substantive.

`DataPrismAssembly` stopped minting a context holding
`Capability.EXPOSE_SOURCE_NAMES` — the capability that unmasks real source
names — and handing it to any caller that asked. Task 06 worked around this
rather than fixing it, because it did not own the file, and the visible
symptom was that the documented worked example showed unmasked source names
while the actual application path masked them. `WorkedExampleTest`'s
assertions on literal source names moved to aliases, so the specification's
§64 worked example now demonstrates what running the application actually
does. The shipped `developer` policy became a named factory that main uses and
a test asserts, so the default that ships is the one under test rather than
one every test rebuilds for itself.

`PiiLogScanTest` now parses `dataprism.audit` records field by field instead
of matching raw text on word boundaries. That closes a residual gap — a banned
value glued to word characters, `subject=SUBJ-123a7f9` or `id_456_x`,
previously passed the scan, and the first is the shape a pseudonymisation bug
concatenating a raw id onto a prefix would produce.

**Cost worth recording — this test has now had three separate flake sources,
and the third was found only because 30 sequential runs were required as
evidence.** First, bare substring matching collided with random hex in audit
fields, about one run in four. Second, a real `Clock.systemUTC()` timestamp:
not hex, but its nanosecond digits are equally random, and one run
coincidentally spelled `456`. Third — not a flake but the thing that masked
the diagnosis — concurrent Maven processes against one `target/`, recorded
under task 07.

The general lesson: any unpinned field carrying random digits can impersonate
a leaked identifier, and a leak detector that cries wolf is one nobody reads.
The fix is that a field is exempt from scanning only by matching a pinned
shape, never by its name — an exemption keyed on a name is one a future field
inherits by accident, which is exactly how the timestamp field became a flake
source. Verified at review by making an exemption name-only and watching the
guard test redden.

Verification evidence: 50 consecutive sequential runs of `PiiLogScanTest`, 10
each of `WorkedExampleTest`, `ShippedDefaultsTest` and `EndToEndTest`, all
clean, no leaked ports or JVMs.

Two small items left open, not fixed here: `PiiLogScanTest.java:191-193`, a
tautological sum assertion (the sixth cannot-fail assertion found in this
repository, this one from the task brief rather than the implementer); and
`PiiLogScanTest.java:104-112`, a javadoc claiming "twenty placeholders" where
`AUDIT_KEYS` holds 19 names because the sink's `seq={}/{}` is two placeholders
folded into one field. Both recorded in `docs/plan/PLAN.md`.

**Cost:** the flake diagnosis above is what took the time — three unrelated
causes had to be told apart before the third fix could be trusted, and the
only way to trust it was volume (30 sequential runs) rather than a smaller
number of clean ones. Nothing was tried and abandoned on the substantive
items; the factory-not-caller fix for `EXPOSE_SOURCE_NAMES` was the design
task 06 had already pointed at but could not make because it did not own
`DataPrismAssembly`.

## 2026-09-09 — Task 07: OAuth2 resource server, Micrometer, PII log scan

This closes S8 and the cheap half of S9. A Spring Boot resource server validates
caller JWTs against a configured JWKS, an extractor puts an `AuthenticatedCaller`
— and only that, never the raw token — into the MCP transport context, and the
tool derives scope, principal, purpose and case from it. stdio's production
refusal is wired at the one call site that existed. Micrometer binds through
`MicrometerPrivacyMetrics`, which guards inside the implementation so a
conflicting meter registration cannot fail a lookup.

The criterion that mattered: task 06 built the streamable HTTP transport but
nothing exercised it — its test asserted a builder returned non-null and never
opened a socket. `McpHttpEndToEndTest` now makes a real HTTP MCP request bearing
a locally-minted JWT against an in-test JWKS, on an ephemeral port, and asserts
the `PrivacyContext` carries values derived from the token. Review proved it
non-vacuous by hardcoding a constant caller in the extractor and watching four
tests redden, and confirmed each negative-direction mutation flips exactly one
direction, so no test passes on a blanket refusal. Its `@AfterAll` asserts a
fresh socket connect to the port throws, so the server is proven released
rather than merely assumed.

**Cost worth recording — a false PII-leak alarm caused by the verification
process, not by the code.**

`PiiLogScanTest` failed intermittently with `Expecting empty but was: ["123",
"456"]` — the raw stub subject ids, in the one test whose job is to prove no
personal data reaches a log line. Attempt 1 was rejected for it after a
reviewer measured 3 failures in 12 runs and diagnosed incidental hex collision:
`BANNED_VALUES` held bare `123`/`456` while audit lines carry random hex.
Attempt 2 switched to word-boundary matching and reported 25 clean runs; a
second review approved with a structural argument that no field
`Slf4jAuditSink` emits can produce a 3-character word-bounded token. A tester
then ran it 30 times and got 5 failures, 4 of them the same paired ids, and
reasoned that a pair failing together is not what independent hex collisions
look like — which is correct, and which pointed at a real leak.

It was not a leak. Investigation checked the compiled bytecode directly:
`DefaultContextOrchestrator.audit()` loads the HMAC pseudonym, not
`request.subjectId()`, and no logging call site in the pipeline touches a raw
subject id. 100+ sequential and parallel reproduction attempts never produced
the failure. What did reproduce was concurrent Maven processes contending over
one shared `target/`, failing on exactly the class named in the accompanying
`ClassFormatError`.

The mechanism: the only change in the codebase that produces this exact
symptom — both ids, paired, in an otherwise well-formed `event=` line — is
swapping `subjectToken` for `request.subjectId()` in
`DefaultContextOrchestrator`, which is precisely the mutation both the
implementer and the reviewer run as their "prove this test can fail" step.
Verification spawns tester and reviewer concurrently against one worktree.
Once the reviewer compiles a mutated tree while the tester runs builds,
mutated classes can land under a running test.

Final confirmation, single agent, clean `target/`, strictly sequential: 50/50
passes, 318 tests. Re-verified again at close-out with a full clean sequential
`mvn -B verify` from `main` post-merge: 318 tests, 0 failures, 0 errors, 0
skipped — including `MutualTlsRestClientsHttpsTest`, itself flagged as a
one-off failure under a contended full run (see below), which passed cleanly
both times.

**Two process rules this establishes, added to `docs/conventions.md`:**

1. **Never run a compiling reviewer and a tester concurrently against one
   worktree.** Read-only verification can be parallel; this project's
   reviewers routinely mutate and rebuild to prove a test can fail, which
   makes them writers of `target/` even though they touch no tracked file.
   Either the reviewer clones first, always, or the two run in sequence. A
   contended `target/` does not fail loudly — it produces a wrong test
   result, and in this case one indistinguishable from a privacy defect.
2. **A failing leak-detection test must preserve its captured output.**
   `PiiLogScanTest` writes the full capture to `logs/pii-log-scan-<millis>.log`
   before asserting, and every failure so far deleted it before anyone read
   it. The line itself settles a leak question in one look; without it, this
   cost four agents and several hundred test runs to resolve by inference.

Also record, as a known residual and not a defect: `PiiLogScanTest`'s
word-boundary matching means a banned value glued to word characters is not
caught — `subject=SUBJ-123a7f9` and `id_456_x` both pass, verified at review.
No current code path emits either, but the first is the shape a
pseudonymiser bug concatenating a raw id would produce. Scanning the audit
line's structured fields rather than raw text would close it. Queued for task
09.

Also note `MutualTlsRestClientsHttpsTest`, which failed once during an
earlier full run, passed 20/20 standalone, in two full reactor runs during
review, and again in both of the close-out's clean sequential runs. Not a
flake; the same `target/` contention as the log-scan alarm above.

## 2026-09-09 — Task 06: streamable HTTP transport, per-request caller context, authorisation at the tool

This is the task that makes S8 mean something. `PrivacyContext` was a constant
and `scopeId` is half the pseudonymisation key, so scope isolation was real in
the code and vacuous in the deployment — there was only ever one scope. It now
derives from an authenticated session.

`DataPrismMcpServer` exposes two named factories instead of one constructor: a
stdio mode that refuses to start without an explicit development flag or under
a production profile, and a streamable HTTP mode taking a caller-supplied
`contextExtractor`. Both build `JacksonMcpJsonMapper` over the single
`DataPrismObjectMapper.create()`, so boundary 1 holds on both paths and
`ArchitectureTest` still enforces the one construction site.

`GetEntityContextTool` reads the caller from `exchange.transportContext()` —
it previously discarded the exchange entirely — then authorises, resolves the
session, and audits a denial. No caller means refusal with zero orchestrator
calls. A denial returns a code only, never partial data.

**Cost:** the task text said to use the assembly's development caller, but
`DataPrismAssembly.investigationContext()` carries `EXPOSE_SOURCE_NAMES` by
construction — the capability that unmasks real source names — so following
the task text literally would have violated the task's own acceptance
criterion that no dev principal holds it by default. The implementer built a
scoped-down caller in `ExampleApplication` and reported the contradiction
rather than silently choosing, and review confirmed that was right. The
consequence is that `DataPrismAssembly` still hands that context to anything
else that asks, and `WorkedExampleTest` is one such caller — now open item 1
below.

Review found no defects. Mutation proofs covered blanket ALLOW and blanket
DENY, `MCP_DENIED` removal, `MCP_REQUESTS` removal, `ReservedArguments`
bypass, a silent fallback caller, both halves of the stdio guard, a constant
`scopeId`, and `EXPOSE_SOURCE_NAMES` leaked into every decision. One
surviving mutant was correctly identified as equivalent rather than a gap:
neutralising the tool's own `!decision.allowed()` branch survives because
`ScopeResolver.resolve` re-refuses with the same code — defence in depth
working, not dead code.

One correction to the record, because it matters for how these numbers are
trusted: the reviewer reported "286 tests" from its scratch clone while the
tester reported 300. The tester was right — the branch has 292 `@Test` + 8
`@ArchTest` = 300, main has 279 + 8 = 287, no parameterized tests, and the
reviewer's clone was not this branch; 286 matches neither tree. Its
per-criterion findings stood regardless, each anchored to a file:line in the
actual worktree with mutation proofs run there. The criterion that replaced
the stale literal is only as good as the tree it is measured on.

Open items, not fixed here, going into a follow-up task:
1. `WorkedExampleTest` still runs on `assembly.investigationContext()` and
   prints real source names, so the documented worked example no longer
   matches what running the application shows.
2. Granting `Capability.EXPOSE_SOURCE_NAMES` to the shipped `developer` role
   in `ExampleApplication.java:49` kills no test — every capability test
   builds its own policy, so the shipped default is unguarded.
3. Nothing exercises the HTTP transport end to end: the new test asserts the
   builder returned non-null and never starts a server or opens a socket, and
   `EndToEndTest` drives the call handler through a synthetic exchange. The
   `contextExtractor` delivering a real caller into
   `exchange.transportContext()` on a real request is unverified.
4. `ScopeResolver`'s class javadoc still omits the purpose refusal added in
   task 08.
5. `data-prism-example/pom.xml` gets `data-prism-security` transitively
   through `mcp` rather than declaring it directly.

## 2026-09-09 — S8: three inert controls made to run

The theme is worth recording as a theme, because it is the shape of defect this
project keeps producing and the one a reviewer is least likely to catch: a
control that is present in the code and does nothing. Someone reading for "is
there a check?" finds one.

`PurposeValidator` existed and failed closed correctly when called, and nothing
called it. It is now composed into `ScopeResolver`'s sole constructor — no
overload, no default, `requireNonNull` on the field — and runs on the path that
builds a `PrivacyContext`, before the context is created. An unknown purpose
refuses with `UNKNOWN_PURPOSE` and yields no session.

`MutualTlsRestClientsHttpsTest` asserted `isInstanceOf(RuntimeException.class)`,
which a URL typo or a missing file satisfies. It now asserts
`ResourceAccessException` with an `SSLException` in the cause chain, and differs
from the positive test only by the key manager.

`EndToEndTest`'s reserved-argument assertion passed on a blanket DENY, so it
could not distinguish "the caller's own scopeId was ignored and the call
proceeded on session-derived context" from "the call was refused for an
unrelated reason". It now asserts content equality against a plain call plus a
single `ALLOW` audit event naming exactly the four rejected argument names. Both
directions of failure are now live on that assertion, proven at review by
mutating `GetEntityContextTool` to honour the caller's `scopeId` — the assertion
caught it, with the pseudonym differing between runs.

This brings the count of tests-that-could-not-fail found in this project to
five, all recorded in `docs/conventions.md`. Two of them were fixed here. 287
tests post-merge (up from 285), all 13 modules, `mvn -B verify` clean.

**Cost:** nothing unusual on the implementation side — this was a small,
targeted diff against three known files. The finding worth carrying is a
review note not actioned: `ScopeResolver`'s class javadoc
(`data-prism-security/.../ScopeResolver.java:12-22`) still describes only
scopeId and pseudonymisation pinning, omitting the purpose refusal that is now
the class's third responsibility. Left for whoever next touches the file
(task 06, which writes the first call site of the new constructor) rather than
edited here, since only `implementer` writes code and this task's owned-files
list did not cover a doc-only javadoc pass as its own item.

## 2026-09-09 — S8 wave 2: security module, real principal, and identity metrics

The three tasks that depended only on wave 1 landed together. `AuthenticatedCaller`,
`AuthorizationService`, `AuthorizationDecision`, `PurposeValidator` and `ScopeResolver`
give Data Prism capability-based authorisation, with roles from token claims mapped to
capabilities in configuration; `ScopeResolver` pins `keyId` and `vocabularyId` at scope
creation, so a key rotation or vocabulary change mid-scope cannot silently change what a
pseudonym means. `DefaultContextOrchestrator` previously hardcoded the principal as
`"system"`, so every audit event was attributed to a principal that does not exist — the
real authenticated principal now flows through into audit, and `SourceAliasing`'s
expose-real-names boolean became a real capability check. Hazelcast identity cache hit,
miss, collision and re-identification counters now publish through the `PrivacyMetrics`
SPI. 285 tests post-merge (up from the 224-test baseline this wave started from), all 13
modules, `mvn -B verify` clean with all three branches merged into one tree.

**Cost:** the Hazelcast metrics task took three attempts, and the reason generalises
past this file. Attempts 1 and 2 both failed on the same theme: instrumentation that can
change the thing it measures. Attempt 1 emitted `dataprism.identity.cache.miss` twice on
one lookup when the *generator* threw rather than the cluster, so the published metric
disagreed with the counter it exists to publish. Attempt 2 fixed that but guarded only
one of three emit sites — a `PrivacyMetrics` whose `increment` throws could still either
escape `syntheticValue` (breaking the fail-open guarantee stated in the class's own
javadoc) or, on the collision path, exit `store()` before the corrective `identities.set`,
leaving the known-bad cached value in place so every later lookup in that scope returned
it. The collision counter exists precisely because a non-zero value means an answer may
have changed; its own failure would have caused that outcome. Attempt 3 fixed it
structurally with `FailSafeMetrics`, a wrapper applied once at construction so emit sites
added later are guarded by construction rather than by memory — the transferable point is
that a guard which has to be remembered at each new call site will be missed, and it was,
between attempts 2 and 3. This mattered immediately rather than hypothetically: task 07
binds Micrometer, which throws on conflicting meter registration.

One deliberate exception, ruled correct on review rather than an oversight to fix later:
`ScopeIdentityIndex.subjectFor` calls `metrics.increment` unguarded. Re-identification is
not the fail-open case — the identity cache is, because a synthetic value is a pure
function and nothing can recompute a subject id from a pseudonym. A metrics failure
refusing to reveal a subject is fail-closed working as intended.

## 2026-09-09 — S8 wave 1: session types, metrics SPI, and mTLS to sources

The two tasks with no dependency on the rest of S8 landed first. `InvestigationContext`
and `Capability` give the pipeline a caller shape to carry once wave 2 threads a real
principal through it; `Metric` and `PrivacyMetrics` are the SPI wave 2 and S9a report
through, with `PrivacyMetrics.none()` as the default so nothing downstream is forced onto
a backend yet. `data-prism-security` is registered in the reactor as an empty module,
ready for task 03. Outbound calls to source systems can now run over mTLS:
`TlsSettings`, `MutualTlsRestClients`, `RestSourcesConfig`, a `requireHttps` mode on
`RestSource`, and `tls:` block parsing. 220 tests after task 01, 224 after both, all 13
modules, `mvn -B verify` clean with both branches merged together (neither task depended
on the other, so this is the first time they were built as one tree).

**Cost:** two follow-ups fell out of review that were real but did not block merging,
carried forward as acceptance criteria on task 03 rather than fixed ad hoc:
`Capability.KNOWN` has no test pinning it, so a fifth capability added later without
updating `KNOWN` fails silently — `Metric` already has this test, in `PrivacyMetricsTest`,
and it needed mirroring rather than inventing something new. The other is a vacuous
assertion: `MutualTlsRestClientsHttpsTest`'s no-client-certificate case asserts
`isInstanceOf(RuntimeException.class)`, which would also pass if the test server were
simply unreachable, so it does not prove what it claims to. This is the fourth vacuous
assertion this project has shipped, which is why `docs/conventions.md` calls the pattern
out by name — worth treating as a class of bug to look for on every review, not a one-off.

Also settled this session and worth not re-litigating: Data Prism is an OAuth2 resource
server, never a token issuer and never a pass-through of the caller's token to source
systems. See `docs/architecture.md#decisions-worth-knowing` (2026-09-09) for the full
reasoning — the short version is that pass-through would recreate the network path
`pack.md` §87 asks to be impossible, and would collapse two distinct authorisation
questions into one.

## 2026-09-09 — S7 embedded Hazelcast for distributed scope state

Three pieces of shared state that look alike and are not: the identity cache, the
read budget, and the re-identification index. 212 tests.

**Cost:** the useful distinction, and the one to preserve if this is ever changed.
The identity cache may fail open, because a synthetic value is a pure function of
scope, subject, namespace and key — losing the cluster costs a recomputed HMAC
and never a different answer. The read budget must fail closed, because an
unreachable budget means nobody is counting and continuing would silently remove
the only limit on how much a caller can extract about one subject. The first
version of that fail-closed path did not work: obtaining the map and taking the
lock are themselves cluster calls that throw when the member is gone, and they
sat outside the guard, so the exception escaped before the refusal could run.

Embedded rather than client-server, reversing the design review. The objection was
that autoscale rebalancing disturbs the identity map; it does not, because a lost
partition costs recomputation rather than a rename. What the argument does not
cover is the re-identification index, which is a store rather than a cache —
nothing recomputes a subject id from a pseudonym — so it is off unless a
deployment enables it and accepts that its durability is the cluster's.

Departed from the specification's §24 sketch, which returns the stored value on a
concurrent write. Two threads deriving one key derive one value, so a differing
stored value is not a race but a mid-scope change of key, algorithm or
vocabulary. Preferring it would make output depend on cache state.

Tests use an embedded member rather than Testcontainers because Docker was
unavailable; a multi-member test is still worth adding. Hazelcast startup makes
this module's tests take about a minute against under ten seconds for everything
else.

## 2026-09-09 — S6 correlation and consistency findings

Three systems holding "Patrick Murphy", "Pat Murphy" and "P. Murphy" now produce
one consistent identity and a finding saying the systems disagree. The
specification's §64 worked example runs end to end. 201 tests.

**Cost:** the ordering is the whole slice and is easy to get backwards.
Correlation runs on raw records before scrubbing, because the pseudonym is keyed
on the subject — after scrubbing all three spellings are the same string, and
correlating then would report perfect agreement about data that agrees on
nothing. Anyone moving correlation later in the pipeline will find it still
compiles, still passes most tests, and silently reports agreement.

Findings carry no values, only which sources agreed with each other. Fields match
across sources by namespace rather than name, and a field with no namespace is
deliberately not correlated: two fields both called `status` in different systems
are usually not the same fact.

Two things worth not undoing. `ComparisonForm` is aggressive where
`Text.canonical` is conservative, on purpose — being wrong in the latter splits a
subject or lets a leak past, being wrong in the former downgrades a finding.
`ABBREVIATION` is restricted to name-like namespaces because "one value is a
prefix of the other" is a genuine clue about an identifier.

The injection heuristic first examined only namespaced fields, which is precisely
where instruction text does not live — it lives in free-text notes. Correlation
and the heuristic were never the same filter and sharing one hid the bug.

An architecture rule caught this work: three classes each built their own reading
ObjectMapper, so the "one mapper" rule had a four-name allowlist that would have
grown again. Reading is consolidated in `SourceTree` and the allowlist is two
names — one that reads, one that writes.

## 2026-09-09 — S5 parallel connectors and request limits

Sources are called in parallel on virtual threads under a bulkhead, a per-source
timeout and a source cap, with a circuit breaker per source. A failing source is
recorded absent and the answer built from the rest. 180 tests, new
`connectors-rest` module.

**Cost:** three things worth knowing. The per-source timeout is wall-clock from
the start of the fan-out, so a source queued behind the bulkhead spends part of
its budget waiting — intended, and it means concurrency set far below the source
count shows up as timeouts rather than slow success. Holding nothing for a
subject is an answer and does not trip a breaker; treating it as failure would
open the breaker on a healthy source. And putting per-source `Duration` in the
response broke MCP serialisation, which is how it surfaced: latency is
operational telemetry, and infrastructure timings tell an untrusted reader about
the health of systems it cannot otherwise see.

Two test traps caught here. An assertion on a decoded URL path fails for the
right reason and the wrong one — `/customers/../../admin` contains `/admin` while
still being one safe segment, and the property to assert is that the slash
arrived encoded. And a test class named `...IT` is Failsafe's convention, so
Surefire skipped it in silence: a test that never runs is worse than no test.

## 2026-09-08 — S4 pattern detection with a scope-aware allowlist

The validator now catches sensitive values that were never in a classified field
— an identifier in a free-text note, an IBAN in a description. Detectors for
IBAN, card PAN, PPSN, SSN, email, phone, JWT and common API-key prefixes, run
over the whole tree at any depth and size-bounded. 146 tests.

**Cost:** detection and the allowlist had to be one change. SYNTHESIZE emits
`person.kz48@example.invalid`; an email detector matches it, fail-closed refuses,
and every synthesising profile deadlocks. Building detection first would have
produced something that passes its own tests and cannot be deployed. The engine
therefore reports what it emitted and the validator permits those values —
PASS_THROUGH values deliberately excluded, since a field passed through unchanged
should still be scanned.

The non-obvious call is that **shape refuses and the checksum only labels the
reason**. Gating refusal on a valid checksum is unimplementable here: fixtures are
required to carry invalid check digits, so every detection test would be vacuous.
Checksum correctness is proved by counting valid variants — one of 100 IBAN
check-digit pairs, one of 10 card final digits, one of 23 PPSN letters — without
committing a valid value anywhere.

This also caught a breach of the project's own rule: `IE29AIBK93115212345678`,
introduced in S3 and merged to main, computes to mod-97 = 1 and is therefore a
structurally valid IBAN. A documentation example rather than a real account, so
nothing was disclosed, but the rule exists so a fixture cannot quietly be real.

## 2026-09-08 — S2a key rotation

`MultiKeySecretKeyProvider` resolves several keys at once, so a rotation can begin
without invalidating scopes still running under the previous key. Adding a key
never displaces another; `remove` is the only way to retire one. 132 tests.

**Cost:** small slice, one trap. The tempting fallback is to return the only key
held when an unknown id is asked for — it looks harmless and would silently change
every synthetic value in that scope while nothing appeared to fail. There is a
specific test for a provider holding exactly one key still refusing a different
id. The provider is deliberately not a `record`, because the generated
`toString()` would print every key.

## 2026-09-08 — S3 scrubbing engine, and the nesting hole it closed

Nested objects and collections are descended into rather than copied; class-level
defaults and descriptor files provide two routes to classifying a model without
annotating every field; and the action set is complete with HASH, TOKENIZE and
GENERALIZE. 117 tests.

**Cost:** the reason this slice mattered was a fail-open hole nobody had noticed.
A nested object declared `@NonSensitive` — the natural annotation for a
sub-structure believed inert — was copied into the response wholesale, raw values
included, and the validator did not catch it because `SourceValues` only walked
top-level fields. Eighty-three green tests missed it because every fixture was
flat. If a future change makes the engine copy a subtree again, that is the
failure to look for.

Two things fell out of fixing it. A nested structure must inherit its parent's
subject, or every nested synthesised field fails for want of one. And an
undescendable subtree must consult the profile's unclassified setting rather than
the holding field's action — consulting the field meant a `@NonSensitive` wrapper
passed its contents through even under FAIL_REQUEST, which was the original hole
wearing a different hat.

Retrofit ergonomics drove the rest. Annotating every field of a large legacy model
produces no information and creates pressure to disable fail-closed globally, so
`@LlmExposedModel(undeclaredFields = ...)` states per type what silence means, and
descriptors classify types that cannot be annotated at all. Descriptors may only
tighten: if configuration could declassify a field, anyone who can edit a file can
disclose data. Namespace is the one thing that cannot merge by strictness and
fails loudly on disagreement, because picking one would split a subject in two.

## 2026-09-08 — S2 configurable multi-locale name pools

Name pools are now configuration. Seven sets ship — a widened Latin default,
pan-European, Irish, Arabic, Mandarin, Cyrillic, and the original pool frozen —
and any of them can be replaced, extended, or joined by a locale that is not
bundled. Rendering follows the script: Han names are family-first and unspaced,
Han addresses run largest unit first. 83 tests.

**Cost:** the thing that is easy to miss is that a name is chosen by
`digest mod pool size`. Adding one entry shifts the choice for a large share of
subjects, silently, for every scope at once — under a scheme where a pseudonym
must stay stable for the life of an investigation, that is indistinguishable
from corruption. Vocabularies are therefore content-addressed and pinned by the
scope exactly as the signing key is, and a generator serving a scope pinned to a
different pool refuses. Two golden vector files exist for the same reason: the
frozen `generic-v1` reproduces every S0 vector byte for byte, and `western-v2`
disagrees with it on the same subject. The disagreement is the evidence.

Unicode closed two failures that both looked like success. The same person
stored NFC in one system and NFD in another would have become two people; and a
value leaked in the other normalisation form would have passed the output
validator while it reported the check as passing. Canonicalisation is NFC plus
removal of invisible bidi and zero-width marks, and deliberately does not fold
case, accents or Cyrillic Ё — merging genuinely different names is the
symmetric failure and just as damaging.

Two choices that look like bugs and are not. Russian surnames are listed in both
gendered forms and paired by digest, so a pseudonym can read as grammatically
odd; enforcing agreement would make the pseudonym encode the subject's gender.
And locale is configuration rather than per-record detection, because a
locale-matched pseudonym preserves an attribute the pseudonym was otherwise
removing — that should be a decision someone makes, not a default.

A test asserting that no bundled set mixes scripts caught two stray Latin and
Cyrillic entries in the Mandarin pool during authoring.

## 2026-09-08 — S1 policy layer and build-time fail-closed

Privacy decisions moved out of model classes and into YAML profiles. The engine
now applies a decision from `PrivacyPolicyResolver` rather than reading
`suggestedAction`, so changing what is disclosed no longer means editing and
redeploying application code. Metadata is read from plain classes and accessors
as well as record components, `@SubjectIdentifier` lands, and an annotation
processor fails the build on any unclassified field of an exposed model. 55 tests.

**Cost:** the interesting problem was combining a profile rule with a model
author's suggestion. Letting the profile win outright would let an annotation
widen disclosure by being edited; letting the annotation win would make the
profile advisory. Both are wrong, so the two are combined by taking the stricter,
which needs a total order over actions — and that order is a judgement, not a
fact. It is stated and argued in `ActionStrictness`. The placement worth knowing
is SYNTHESIZE below REDACT: a stable pseudonym is linkable within its scope,
which is strictly more disclosure than redaction, even though it looks more
thorough. `override: true` exists so an over-classified field can still be
relaxed, deliberately and visibly.

Profiles are parsed by hand from a generic map rather than data-bound. Binding
turns a misspelled classification into a rule that silently does not apply, and
a privacy profile that quietly loses a rule is the worst kind of configuration
bug: nothing fails, and less is protected than the file says.

## 2026-09-08 — S0 walking skeleton

One vertical thread now runs from an MCP tool call to a pseudonymised response:
eight Maven modules, the annotation set, a tree-based scrubbing engine, keyed
HMAC pseudonymisation, an independent output validator, a per-writer audit chain
and a stdio MCP server. Thirty-one tests, architecture rules and a banned-
dependency rule run on every build. `Patrick Murphy` reaches a client as
`Jordan Walsh (3W1Q)` with the email redacted and the correlation identifier
absent entirely.

**Cost:** three things cost real time and would cost it again. The MCP SDK 2.x
line has no Spring transport artifact — `mcp-spring-webmvc` stopped at 0.18.4 —
and the `mcp` aggregate pulls `mcp-json-jackson3`, which puts Jackson 3 beside
Spring Boot's Jackson 2 and silently registers the scrubbing module on a mapper
that never serialises MCP output; depend on `mcp-core` plus `mcp-json-jackson2`
and let Enforcer ban the rest. Maven 3.8.6 defaults to compiler plugin 3.1
(no `--release`) and surefire 2.12.4 (cannot run JUnit 5 at all, so the suite
reports success having run nothing); both are pinned in the parent. And a stdio
smoke test fed from a file produces no response to `tools/call` — EOF closes the
transport before the async reply flushes, which looks exactly like a server bug.
Hold stdin open.

Two decisions worth not relitigating: scrubbing operates on a Jackson tree
because records cannot be written back to, and pseudonyms carry a 20-bit ASCII
discriminator because a 32x32 name pool collides well before 50,000 subjects and
a collision tells the model that two people are one.
