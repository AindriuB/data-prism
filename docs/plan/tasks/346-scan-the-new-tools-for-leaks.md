# 346 — Prove over HTTP that the new tools leak nothing into the log, the audit file or a result

**Repo:** .
**Release:** 0.9.0
**Depends on:** 344, 345, 370
**Owns:**
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/PiiLogScanTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/AuditFilePiiScanTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/AgentLedToolsHttpTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/ManyRecordsSource.java

## Goal
The unit tests of 339 to 344 scan their own module. This task drives the finished tools together, through the auto-configured server over MCP HTTP, and scans everything that leaves the process. It changes no product code.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md section 7, boundary 4: the two scans "are extended to cover them".
- `PiiLogScanTest.LinkHttpRun` (:1410 onward) already starts the example over HTTP with links on, keeps every token a result carried, and is shared with `AuditFilePiiScanTest`. Extend its scenario. The JVM caches its TLS context, so there can be only one such run.
- That run ends by locking its first principal. Put the new calls before that point.
- The example's sources hold no list of objects (`DeliveryDto` has a list of strings), so nothing there can be cut. Register one more source for the run, from the test sources: a record with a list of records, one sensitive field in each, and a small `dataprism.limits.max-records-per-source`. Its values join the banned set.
- The three link scans run under loggers at TRACE in a Surefire execution of their own. `theLinkScansRunWithTheDataPrismLoggersAtTrace` fails under a `-Dtest` filter, which is not a regression.
- `docs/plan/known-flakes.md` has a row for `linkSurfaceLeaksNothingIntoTheLog`. A repeat is reported and not rerun until green. 322 owns that fix.

## Acceptance
- [ ] AC1 The shared run also makes: `describe_entity_model`; `get_entity_contexts` with one `DONE`, one `REFUSED` and one truncated item; a page `follow` to the last page; `follow_bulk` with a valid, a forged and an expired-or-foreign link; and one call each refused with `BATCH_TOO_LARGE` and `BULK_TOO_LARGE`.
- [ ] AC2 The log scan and the audit-file scan find no fixture value, real key, link, page link, drill-in link or description text of that run. The scans' sets of banned values include every token the new results carried, shown by an assertion on the count.
- [ ] AC3 Each new surface has a companion that proves its scan can fail: a planted token and a planted fixture value are found.
- [ ] AC4 No result of the run holds a raw fixture value or a real key, in its structured or its text form.
- [ ] AC5 In the audit file of the run, the events of one batch and of one bulk call share one correlation id, and there is one event per item or link plus one envelope. The offline verifier accepts the chain.
- [ ] AC6 A second principal cannot use a page link or a drill-in link of the first, in `follow` or in `follow_bulk`.
- [ ] AC7 A failing scan writes what it captured to `logs/`, and the existing scans keep their assertions.
- [ ] AC8 `./mvnw -B verify` passes.

## Checks
The counts for existing classes start from their test methods at 8427d32d, or from the task that adds the class.
- `http` test — AC1, AC4, AC5, AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests,data-prism-processor -am test -Dtest=AgentLedToolsHttpTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*AgentLedToolsHttpTest.xml`
  min-passing: 6  max-skipped: 0
- `audit-scan` test — AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests,data-prism-processor -am test -Dtest=AuditFilePiiScanTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*AuditFilePiiScanTest.xml`
  min-passing: 16  max-skipped: 0
- `scans` read — AC2, AC3, AC7
  how: the diff of `PiiLogScanTest` adds calls and companions and removes or loosens no assertion.
- `verify` command — AC8
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Any product change. A leak found here is reported with its capture and goes back to the task that owns the code.
- The stdio launcher and its captured examples: 306.
- Load and scale runs (section 8 item 28): the roadmap's "Load and soak" item.
