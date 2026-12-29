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

## Outcome

Landed 2026-12-29, verified at `b78ad18a`. One fix round, for one comment line; acceptance is approved. The whole verify ran 7,123 tests with 0 failed and 42 skipped at `0d69cd5f`. After it only a comment was rewrapped, and a narrow run passed at the head. 370 and 371 share no file and merge without a conflict; they were not run together before their merge, which CI does on the record pull request. There are no changelog or migration lines: tests and the test pom only.

Test certificates are made once per JVM, the three link-scan classes share one fork, one packaged cluster refusal is left, both start limits are 60 s with the child's output in a file, the duplicate starter refusals are gone, and `SecurityConfigTest` and `ClusterConfigurationRefusalIT` are deleted.

Times (AC8), Maven reactor module times, one run each before (`a433e6fe`) and after, on a shared host at a load of about 8, in scratch copies with tests skipped in every other module:

| Module | Before | After |
|---|---|---|
| server | 2:41 | 2:12 |
| integration tests | 2:25 | 1:05 |
| record starter example | 17.3 s | 11.9 s |
| HTTP interface starter example | 13.7 s | 11.7 s |
| whole run | 6:04 | 4:19 |

Test counts, before then after: server unit 156 and 156; server integration 16 and 14 (three cluster cases gone, one added); integration default 204 and 203 (`SecurityConfigTest`); link scans 48 and 48; each starter 2 and 1.

Coverage: the packaged cluster case left is `ConfigurationRefusalMessageIT.packagedServerRefusesAnEmbeddedClusterWithNoName`. The other two codes are held in process by `ClusterConfigurationTest.refuses_the_reserved_cluster_name` and `refuses_a_missing_join_mode`. The HMAC key refusal is left in `YamlExampleTest.startupIsRefusedWithoutTheHmacKeyReference`. A probe in a scratch copy showed one set of keytool files per JVM and one link HTTP run.

Mutations, each failing with the end of the child output printed:

| Mutation | Failing test |
|---|---|
| the cluster case given a cluster name | `packagedServerRefusesAnEmbeddedClusterWithNoName` |
| a start line that never matches | `executableLoadsAReviewedAdapterExtensionFromLoaderPath`, after 60.10 s |
| health expected as 201 | `packagedServerStartsWithAConfiguredJsonSourceExtensionOnTheLoaderPath` |

Limits:

- Other test classes still run keytool themselves (`ConfiguredJsonNestedHttpTest`, `ConfiguredSourceCatalogWiringTest`, `ConfiguredSourceDescribeTest`, `JwksTestServer`, `ServerSecurityBoundaryTest`). The acceptance check read AC1 as the two harnesses the task owns.
- AC6 (the limit of `OperatorHarness.freePort`) was checked by reading; no test file is in Owns.
- The refusal wait in `ConfigurationRefusalMessageIT` went from 20 s to 30 s so that the moved cluster case keeps the 30 s it had. The refusal waits of the other two packaged test classes stay 20 s (f-awev).
- With `SecurityConfigTest` gone, no test runs `SecurityConfig.jwtDecoder` of the unpublished example (f-7pyp). The brief and the implementer's note name `McpHttpEndToEndTest` as covering the decoder, but that test backs the bean off.
