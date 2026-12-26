# 370 — Shorten the server, embedded and packaged-jar tests

**Repo:** .
**Release:** 0.9.0
**Depends on:** 352, 353, 362, 364, 365
**Owns:**
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/embedded/EmbeddedHarness.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/SecurityConfigTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/PiiLogScanTest.java
- data-prism-integration-tests/pom.xml
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/operator/OperatorHarness.java
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ServerPackagingIT.java
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ConfiguredJsonSourcesPackagingIT.java
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ConfigurationRefusalMessageIT.java
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/cluster/ClusterConfigurationRefusalIT.java
- examples/starter-record/src/test/java/io/github/aindriub/dataprism/example/starterrecord/RecordExampleTest.java
- examples/starter-http-interface/src/test/java/io/github/aindriub/dataprism/example/starterhttp/HttpInterfaceExampleTest.java

## Goal
The embedded and server tests spend more time making certificates than starting Spring, three JVMs repeat one identical run, and the packaged-jar tests start more servers than their question needs. Two of those packaged tests also have a start limit that a loaded machine can miss. Fix these in the tests only. This takes the packaging row from 322.

## Context
Line numbers are at 8427d32d.
- `EmbeddedHarness` :250-262 starts five `keytool` processes for each of 19 harnesses, 31 to 40 s in CI. No test depends on a certificate of its own. `OperatorHarness` :135-143 starts three per directory.
- `data-prism-integration-tests/pom.xml:129-130` gives each of the three link-scan classes its own JVM, so `LinkHttpRun.shared()`, written to run once, runs three times. The reason, a JVM-wide trust store, went away with 324. The TRACE level comes from the execution's properties and also holds in one shared JVM.
- `ClusterConfigurationRefusalIT` starts three packaged servers for codes that `ClusterConfigurationTest` :188-197 asserts in process.
- The packaged server gets 20 s to start at `ConfiguredJsonSourcesPackagingIT` :128, which failed once at a load above 100, and at `ServerPackagingIT` :244.
- `waitFor` runs before the child's output is read in all four ITs (for example `ConfigurationRefusalMessageIT` :229-233), so a child that fills the pipe hangs and is reported as "did not exit". `FailedStartExitsTest` writes the output to a file.
- The hmac refusal start is the same in all three starter examples.
- `OperatorHarness.freePort` (:478) is a copy of the port loop that 364 fixes.
- `SecurityConfigTest` asserts only a bean method's return type. `McpHttpEndToEndTest` and `JwtDecoderSupportTest` cover the decoder.

## Acceptance
- [ ] AC1 Each JVM makes its test certificates once, at run time. No key, store or password beyond the existing test-only literal is committed, and `KeyMaterialNotCommittedTest` passes.
- [ ] AC2 The three link-scan classes share one JVM with the TRACE loggers on. `theLinkScansRunWithTheDataPrismLoggersAtTrace` passes, and the HTTP run happens once.
- [ ] AC3 One packaged cluster refusal is left, as a case of `ConfigurationRefusalMessageIT`, and `ClusterConfigurationRefusalIT` is deleted. The Outcome names the in-process test of each code that no longer has a packaged one.
- [ ] AC4 Both start limits are 60 s, and the wait still ends as soon as the server is up. Every IT writes its child's output to a file, and prints the end of it when it fails.
- [ ] AC5 The hmac refusal start stays in `YamlExampleTest` only.
- [ ] AC6 `OperatorHarness.freePort` has the same limit as `FreePorts` after 364.
- [ ] AC7 `SecurityConfigTest` is deleted. Nothing else is removed.
- [ ] AC8 The Outcome gives the times of the modules before and after, and `./mvnw -B verify` passes.

## Checks
- `embedded` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=Embedded*Test -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*.xml`
  min-passing: 16  max-skipped: 0
- `packaged` command — AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-server -am verify -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false`
- `coverage` read — AC2, AC3, AC5, AC6, AC7
  how: the Outcome maps each removed case to the test that still covers it.
- `verify` command — AC8
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Closing clients gracefully in `OperatorHarness`: 362 removes the stall in the product, and hiding it here would hide a regression.
- Sharing one cluster between the tests of `MultiMemberOperatorTest`.
- A shared test artifact for the `keytool` helper.
