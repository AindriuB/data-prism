# 352 — Give the auto-configuration and server tests their role sources

**Repo:** .
**Release:** 0.9.0
**Depends on:** 350, 362
**Owns:**
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/*ConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ConfiguredIdentityResolverTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/DataPrismConfigurationFailureAnalyzerTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/FactoryBeanPreflightTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/FixtureDevelopmentRefusalTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/HashChainedAuditSinkTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/LazyInitialisationRefusalTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/McpStreamShutdownTest.java *(added 2026-12-27: 362 wrote it, and it fails under AC3)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/PatternValidatorWiringTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/UnreadSettingsRefusalTest.java *(added 2026-12-27: 375 wrote it, and it has a tool role with no pattern)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/PrivacyExtensionPointsTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/SecurityWiringTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/SharedReadBudgetTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/descriptors/ScrubberDescriptorWiringTest.java
- data-prism-server/src/test/java/**

## Goal
354 refuses to start with a role that has a tool capability and no source pattern. More than 30 test classes here configure such a role with properties, which no compiler checks. Give each its `role-sources` first, so that the enforcement diff holds enforcement alone.

## Context
Line numbers are at 8427d32d.
- 350 binds `dataprism.security-policy.role-sources`. A fixture sets `dataprism.security-policy.roles.investigator[0]`; the new line beside it is `dataprism.security-policy.role-sources.investigator[0]=*`.
- `LinksConfigurationTest` and `PatternValidatorWiringTest` also build an `InvestigationContext` by hand.
- `CaseAuthorisationConfigurationTest` and `ClientAllowlistConfigurationTest` take their base from another class's `valid()`.
- Tests that replace one property of a base configuration must still fail for the reason they name: 354 checks the sources after the existing role checks.

## Acceptance
- [ ] AC1 Every configuration in Owns that gives a role a tool capability gives the same role a pattern, `*` unless the test is about sources. The Outcome lists each file with `security-policy.roles` and the line that adds its pattern.
- [ ] AC2 In a scratch copy without the old constructors, the test sources of both modules compile.
- [ ] AC3 In a scratch copy where `SecurityPolicy` refuses a role that has a tool capability and no pattern, the tests of both modules pass. This finds what neither a compiler nor a search does.
- [ ] AC4 No assertion, test name or number of tests changes, and no main class is in the diff.
- [ ] AC5 `./mvnw -B verify` passes.

## Checks
- `scratch` read — AC1, AC2, AC3
  how: the Outcome gives the list, the two scratch-copy commands and their results.
- `diff` read — AC4
  how: every changed line adds a pattern or builds a context.
- `verify` command — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- The cluster tests start Hazelcast members: run no other Hazelcast build at the same time.

## Out of scope
- The refusal itself, its codes and their tests: 354. `RoleSourcesConfigurationTest` belongs to 350 and 354.
- The other modules: 351 and 353.

## Outcome
Landed 2026-12-28, verified at `b3931a93`. The whole verify ran 6,858 tests with 0 failed and 42 skipped. One clean code review, no fix round, and acceptance approved. Every configuration in the two modules' tests that gives a role a tool capability now gives it the pattern `"*"`, and hand-built contexts and policies use the constructors with a source grant. Test sources only, and no assertion, test name or test count changed. Nothing refuses a role without a pattern yet; 354 turns that on. No changelog line.

`McpStreamShutdownTest` (362) and `UnreadSettingsRefusalTest` (375) were written after this brief and joined Owns on 2026-12-27.

Pattern line added after each `security-policy.roles` (file:line): `AuditRetentionConfigurationTest:309`, `CatalogConfigurationTest:326`, `ClusterConfigurationRefusalIT:77`, `ConfigurationRefusalMessageIT:112`, `ConfiguredIdentityResolverTest:108`, `ConfiguredJsonSourcesPackagingIT:281`, `DataPrismAutoConfigurationTest:315`, `DataPrismConfigurationFailureAnalyzerTest:267`, `DefaultedSettingsConfigurationTest:76`, `FactoryBeanPreflightTest:194`, `FailedStartExitsTest:155`, `FixtureDevelopmentRefusalTest:152`, `HashChainedAuditSinkTest:132`, `IdentityResolverGuardStartupTest:179`, `JsonSourcesYamlLocationTest:80`, `LazyInitialisationRefusalTest:96`, `LimitsConfigurationTest:229`, `LinkKeyConfigurationTest:216`, `McpSecurityAutoConfigurationTest:183`, `MicrometerMetricsAutoConfigurationTest:71`, `ModelDescriptorsConfigurationTest:209`, `OperatorHarness:231`, `OversightConfigurationTest:71`, `PagingConfigurationTest:191`, `PatternValidatorWiringTest:66`, `PrivacyExtensionPointsTest:165`, `ScrubberDescriptorWiringTest:481`, `SecurityWiringTest:762`, `ServerPackagingIT:525`, `ServerSecurityBoundaryTest:426`, `ServerStartupTest:367`, `SharedReadBudgetTest:125,188`, `StopWithConnectedClientTest:197`, and one line each in `McpStreamShutdownTest` and `UnreadSettingsRefusalTest`. `LinksConfigurationTest` and `PatternValidatorWiringTest` pass `SourceGrant` `"*"` in contexts built by hand, and the two empty-role policies of `SecurityWiringTest` use the three-argument constructor.

AC2: in a scratch copy without the old constructors, the test sources of both modules compiled.

AC3: in a scratch copy where `SecurityPolicy` refused a tool role with no pattern, autoconfigure ran 1,554 tests and server 155 tests and 16 ITs. The server passed. The only failures left that are not fixed are three tests of `RoleSourcesConfigurationTest`, which assert that a role without patterns starts. 354 changes that behaviour and needs them:

- `a_configuration_without_role_sources_starts_with_none`
- `an_empty_yaml_list_binds_as_an_empty_list`
- `the_environment_names_of_roles_and_role_sources_for_one_role_do_not_mix`

The other three failures of that run were in `McpStreamShutdownTest`, which passes 3 of 3 with its pattern line. After that line, only the two added classes were rerun under the refusal (20 tests passed); the full AC3 run was not repeated. `UnreadSettingsRefusalTest` never builds a `SecurityPolicy`, so this scratch refusal does not reach it; the validator check of 354 would.
