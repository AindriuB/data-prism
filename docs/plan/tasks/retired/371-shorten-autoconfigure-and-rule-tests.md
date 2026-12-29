# 371 — Shorten the auto-configuration tests and import the class graph once

**Repo:** .
**Release:** 0.9.0
**Depends on:** 352, 354, 360, 379 (379: decided, orchestrator, 2026-12-28; the owner may still change it. They share files, and only the wave order kept them apart)
**Owns:**
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ClusterConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ClusterLockTimeoutConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/TrustedNetworkConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ClusterKeyConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/McpSdkLogPinTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ModuleGraph.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ArchitectureCoverageTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/SourceCallArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/CatalogArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/DeclaredSourcesArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/KeyResolverArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/LinkArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/LinkBuilderArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ServingInstanceArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/SourceTreeReadersArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/freeze/EnumVocabularyFreezeTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/freeze/MainSources.java

## Goal
Eight auto-configuration tests wait a second each for a Hazelcast member that does not exist, one test leaves the whole JVM at DEBUG, and the architecture tests read the same class files eleven times. Remove the waits and share the import.

## Context
Line numbers are at 8427d32d.
- A member that lists an absent peer waits a fixed 1 s: `ClusterLockTimeoutConfigurationTest` :243, :268, :315, :362, :374, and `TrustedNetworkConfigurationTest` :150, :180, :224. `ClusterKeyConfigurationTest` :490 lists only its own port and takes 0.17 s.
- `ClusterConfigurationTest` :323 starts an auto-detecting member and takes about 5 s. `PrivacyClusterMembershipTest` :286 in the hazelcast module covers the same refusal. :371-381 asserts two members with no wait, and failed in CI once.
- `ClusterConfigurationTest.claimPorts` (:58-131) is a copy of the port loop that 364 fixes.
- `ClusterLockTimeoutConfigurationTest` :126 allows 700 ms for a 200 ms timeout. The point is to tell it from the 2 s default.
- `McpSdkLogPinTest` :31 and :46 set the root logger to DEBUG and nothing puts it back: 101,113 DEBUG lines in one module. The key-leak check at `ClusterKeyConfigurationTest` :307-321 is strict only because it happens to run later. That check also repeats 70 context starts that :295 and :301 already do.
- `importPaths` is called in eleven architecture classes. `JavaClasses` is read-only.

## Acceptance
- [ ] AC1 None of the eight tests lists a member that is not running, and each still proves its setting. One test keeps a starter-built map with a majority setting.
- [ ] AC2 The auto-detecting case is still refused with its code, without waiting for discovery.
- [ ] AC3 The two-context cluster test waits for a settled membership before it asserts.
- [ ] AC4 `McpSdkLogPinTest` restores the logging system. The key-leak check sets DEBUG for itself and covers every row, inside the parameterised tests. Both are in the same commit.
- [ ] AC5 In a scratch copy, a DEBUG line that logs a cluster key fails the key-leak check when that class runs alone.
- [ ] AC6 The whole module graph is imported once per JVM, and `ArchitectureCoverageTest` checks that same object, so a missing module still fails.
- [ ] AC7 No rule, row or test is removed. The Outcome gives the times before and after.
- [ ] AC8 `./mvnw -B verify` passes.

## Checks
- `cluster` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=ClusterConfigurationTest,ClusterLockTimeoutConfigurationTest,TrustedNetworkConfigurationTest,ClusterKeyConfigurationTest,McpSdkLogPinTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*.xml`
  min-passing: 245  max-skipped: 0
- `rules` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-architecture -am test '-Dtest=io/github/aindriub/dataprism/architecture/*Test,io/github/aindriub/dataprism/architecture/**/*Test' -Dsurefire.failIfNoSpecifiedTests=false`
  min-passing: 129  max-skipped: 0
- `evidence` read — AC5, AC7
  how: the Outcome has the failing test, the counts and the times.
- `verify` command — AC8
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- A unit test class for `DataPrismPropertiesValidator` in place of about 585 context starts. It is the largest effort here for about 10 s of CI; 345, 354 and 357 change that validator first.
- Parallel JVMs for this module.

## Outcome

Landed 2026-12-29, verified at `07560362`. No fix round; acceptance is approved. The whole verify ran 7,128 tests with 0 failed and 42 skipped at the verified SHA. 370 and 371 share no file and merge without a conflict; they were not run together before their merge, which CI does on the record pull request. There are no changelog or migration lines: tests only.

The eight auto-configuration tests no longer wait for a member that is not running, `McpSdkLogPinTest` restores the logging system, and the module graph is imported once per JVM.

Times, surefire class seconds, one host shared and loaded: the five auto-configuration classes 44.9 before, 25.6 and 39.2 after in two runs; architecture 38.8 before, 20.2 after. Each of the eight tests took about 1.2 s before and 0.00 to 0.17 s after; the auto-detection refusal went from 5.2 to 0.11 s. Test counts are unchanged (245 and 141).

Mutations, each in a scratch copy:

| Mutation | What failed |
|---|---|
| a DEBUG line that logs the cluster key, `ClusterKeyConfigurationTest` alone (AC5) | 31 of 131 tests |
| `data-prism-server` left out of the shared import (AC6) | `ArchitectureCoverageTest.everyModuleWithMainCode` |
| the quorum wiring in `ClusterBackedState` altered | `tcp_ip_defaults_to_a_majority`, `an_explicit_minimum_reaches`, `hostnames_need_no_quorum` |
| the auto-detection check removed | `an_application_cluster_with_auto_detection_is_refused` |

`mcpDoesNotReachSources` allows an empty set, so it passes when `data-prism-mcp` drops out of the import; `ArchitectureCoverageTest` is what fails then (run in the review).

Limits:

- The majority and explicit-minimum tests list three spellings of the one running member, which the code counts as three (f-dwd5).
- The `TrustedNetwork` tests outside the eight that use `10.0.*.*` still start no member on a host without such an address.
- With no logback configuration the JVM's default root level is DEBUG, so restoring levels leaves other tests at DEBUG.
- The two-context test waits up to 30 s for membership; the earlier CI failure was not reproduced.
