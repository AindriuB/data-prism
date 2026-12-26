# 365 — Fix the integration-test flakes: stdio input, the log scan and the unexplained 404

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/StdioCatalogToolsTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/StdioProductionProfileTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/PiiLogScanTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/HttpParseErrorLeakTest.java
- .github/workflows/build.yml

## Goal
Three test problems in one module. Two tests leave a thread holding the JVM's real standard input, which cost 30 seconds in 47 of 80 sampled green CI jobs. The link log scan can mistake a start-up time for a person's id. And a 404 that nobody has explained prints nothing that would explain it. This takes the `System.in`, `PiiLogScanTest`, 404 and import rows from 322.

## Context
Line numbers are at 8427d32d.
- **Standard input.** `DataPrismMcpServer.java:168` gives `System.in` to `StdioInboundGuard`, whose thread blocks in `read` (:93). Surefire's own thread reads the same stream to learn that it may exit. The tests are `StdioCatalogToolsTest` :16 and `StdioProductionProfileTest` :44 and :55. `FactoryEntityTypesDeliveryTest` :121-137 in the mcp module shows how to swap the stream and put it back.
- **Log scan.** `linkSurfaceLeaksNothingIntoTheLog` failed in CI runs 42982720473 (`123`) and 43219848625 (`456`), and once locally. The stub subjects are `123` and `456`, and Spring logs start-up times with three decimals. Neither run kept the captured text, so a leak is unlikely but not ruled out for `123`.
- The scan's clients close asynchronously (:1494-1498), so a stop can wait 30 s for an open stream. `closeGracefully()` waits for the close.
- **404.** The first `initialize` answered 404 in two or three local full builds, at `refused` :152 and in `validJsonNotJsonRpc` :274. Embedded Tomcat answers 404 to everything when its context failed to start, and the test never checks that it started. A second listener on `::1` is the other idea (322).

## Acceptance
- [ ] AC1 No test in the module leaves a thread that reads the real `System.in`. The two classes assert that their guard thread has ended. The stream is restored even if the test fails.
- [ ] AC2 Five runs in a row of the module log no `exit has elapsed 30 seconds` line.
- [ ] AC3 The link scan uses a subject id that no time, port or count can contain, and the banned set is built from that id. No log line is exempted from the scan.
- [ ] AC4 When the scan fails, the captured log is written to `logs/` at the repository root, as `docs/conventions.md` says for every leak test, and the message names the logger and the shape of the line without printing the value.
- [ ] AC5 A test proves that the scan still reports the new subject id when it is appended to a Spring start-up line.
- [ ] AC6 `HttpParseErrorLeakTest` fails at set-up, with the cause, if Tomcat's context did not start. Each status assertion prints the response body, which holds only test data. The Outcome says whether a second listener on `::1` is possible with this Tomcat's bind address.
- [ ] AC7 The `java.net`, `java.io` and `Locale` names written out in `HttpParseErrorLeakTest` are imports.
- [ ] AC8 In a scratch copy, a `log.info` of the raw subject in the follow path fails the link scan.
- [ ] AC9 No main source file is in the diff, and `./mvnw -B verify` passes.
- [ ] AC10 When the build job of `build.yml` fails, it uploads `logs/*.log` as an artifact, one per Java version. A green build uploads none, and a missing folder is not an error.

## Amendment (owner, 2026-12-26)
AC4 said `target/`, which contradicts `docs/conventions.md`, and CI kept neither folder, so a CI failure would have lost the captured text again. The owner chose `logs/` with an upload on failure (AC10, and `build.yml` in Owns). The uploaded log is public; it holds only invented test data.

## Checks
- `stdio` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=StdioCatalogToolsTest,StdioProductionProfileTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*.xml`
  min-passing: 5  max-skipped: 0
- `scan` command — AC3, AC4, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=PiiLogScanTest -Dsurefire.failIfNoSpecifiedTests=false`
  note: `theLinkScansRunWithTheDataPrismLoggersAtTrace` fails under a `-Dtest` filter, because the TRACE loggers belong to an execution of their own. Judge it from the full verify.
- `parse-errors` test — AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=HttpParseErrorLeakTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*.xml`
  min-passing: 12  max-skipped: 0
- `evidence` read — AC2, AC8, AC10
  how: the Outcome has the five run logs' counts and the failing test of the mutation.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## For the record of this task
Corrections to `known-flakes.md`, found in CI history:
- `PiiLogScanTest.linkSurfaceLeaksNothingIntoTheLog` also failed in runs 42982720473 (`123`) and 43219848625 (`456`), so it was neither once nor local only.
- `McpHttpEndToEndTest` was seen on `main`: run 50284798963, both legs, 2026-12-18.
- `ToolInputStdioTest:253` and `FollowToolRefusalTest:97` and `:161` have no row. They failed on 2026-11-06; MCP SDK 2.0.1 dropped a stdio reply, and 2.1.0 changed that code. The cause is inferred, not reproduced.
- The Surefire exit stall is not local: 47 of 80 sampled green CI jobs.

## Out of scope
- The mcp module's tests that build a stdio server: they end before the clash, and none has stalled since 2026-11-06.
- Running the link scans in one JVM: 370.
- A fix for the 404. This task makes the next one explain itself; the row stays `open`.

## Outcome

Landed on 2026-12-26 as merge `feac141d`, verified at `378c4ede`. The two stdio tests pipe `System.in` and assert that the guard thread ends, the link log scan uses letter-only subject ids, a Tomcat context that did not start fails set-up with its cause, and a failed build job uploads `logs/*.log`. No main source file changed.

**Verification.** A full `verify` at `378c4ede` in four parts: 6,599 tests, 0 failed, 3 skipped. There was one fix round: the first review found that AC4 (`target/`) contradicted `docs/conventions.md` and that CI kept neither folder. The owner chose `logs/` with an upload on failure (AC10). The second review was clean.

**Evidence.** Five runs of the module in a row had no `exit has elapsed 30 seconds` line; before the fix the stdio run logged it. In a scratch copy, a `LOG.info` of the subject key in the follow path failed `PiiLogScanTest.linkSurfaceLeaksNothingIntoTheLog`. A second listener on `::1` is not possible while Tomcat holds its port (Linux, `bindv6only=0`), so that idea does not explain the 404.

**Limits.**

- The upload step has not been seen working: it needs a failing CI run.
- The 404 is not fixed and its `known-flakes.md` row stays `open`.
- The note f-e196 says the size check on `run.tokens` proves no less than on `main`; no action.
