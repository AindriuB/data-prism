# 350 — Read role source patterns, and carry the grant of the called tool to the orchestrator

**Repo:** .
**Release:** 0.9.0
**Depends on:** 373, 374, 375
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/InvestigationContext.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/SourceGrant.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/model/InvestigationContextTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/model/SourceGrantTest.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/SecurityPolicy.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/AuthorizationDecision.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/AuthorizationService.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/ScopeResolver.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/SecurityPolicyTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/AuthorizationDecisionTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/AuthorizationServiceTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/ScopeResolverTest.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/SecurityPolicyProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/SecurityWiring.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/RoleSourcesConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/io/github/aindriub/dataprism/spring/boot/frozen-property-names.txt
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt
- docs/configuration.md
- docs/plan/design/contract-register.md

## Goal
From 0.9 a role names the sources it may use. The predicate that decides visibility sees only the union of the caller's capabilities, so the grant has to be computed when a call is authorised and carried with it. Add the setting, the grant and its way into the context. Nothing reads the grant yet: 354 enforces it, once every fixture has one.

## Context
Line numbers are at 8427d32d.
- docs/plan/specs/2026-12-25-per-source-authorisation.md sections 2 to 4. Decided: OD-SA-1 (a), D-RM-11 (a).
- `AuthorizationService.authorize` (:41) knows the required capability. `ScopeResolver.resolve` builds the context at :105. Nothing else in main code builds either type.
- `SecurityPolicy.fromYaml` allows only the keys of `TOP_LEVEL_KEYS` (:26). `roles(Object)` (:77) is the shape to follow for the new key, errors included.
- `SecurityWiring.dataPrismSecurityPolicy` (:248) copies the bound maps.
- The source-name grammar is in `SourceNames`, in orchestration, which core may not depend on. `SourceGrant` holds its own copy.
- `spi-signatures.txt` pins the `security` package but not `core.model`, so `InvestigationContext` and `SourceGrant` have no lines in it.
- `ConfigurationMetadataDocumentedTest` wants a row for the new key in `docs/configuration.md` in this commit.
- 351, 352 and 353 change about 90 fixtures to the new constructors. Until then the old ones stay, each giving a grant of nothing.

## Contract
| Name | Rule |
|---|---|
| `SourceGrant` | immutable set of patterns: `of(Collection<String>)`, `none()`, `patterns()`, `permits(String)` |
| pattern: a source name | `[a-z][a-z0-9-]{0,63}`; matches that name |
| pattern: a prefix | the same grammar plus one trailing `*`; matches every name that starts with it |
| pattern: `*` | matches every name |
| `SecurityPolicy.roleSources` | third component, role to patterns; `role-sources` in `fromYaml` |
| `AuthorizationDecision.sources`, `InvestigationContext.sources` | a `SourceGrant`, never null |
| `dataprism.security-policy.role-sources` | map of role to list, default empty |

A pattern outside the grammar throws a plain `IllegalArgumentException` that states the rule. The startup codes come in 354.

## Acceptance
- [ ] AC1 `crm*` matches `crm` and `crm-eu`; `crm-*` matches `crm-eu` and not `crm`; `crm` matches only `crm`; `*` matches all. Matching is case-sensitive and trims nothing. `none()` matches nothing.
- [ ] AC2 Each of these is refused as a pattern: null, empty, a space around a name, `*crm`, `a*b`, `**`, an upper-case letter, a name of 65 characters.
- [ ] AC3 `fromYaml` reads `role-sources`. A value that is not a mapping, or an entry that is not a list of texts, is refused as it is for `roles`. Without the key the map is empty and the policy still loads.
- [ ] AC4 `authorize` puts on an allowed decision the patterns of exactly those held roles that grant the required capability. A held role without that capability adds nothing. A denied decision holds the empty grant, and one built with a grant is refused by the constructor.
- [ ] AC5 `ScopeResolver` copies the grant into the context. `capabilities` is still the union of every held role.
- [ ] AC6 Binding (the spec's test): a YAML list, an empty list, a comma-separated environment value and a `"*"` each bind to what was written. `DATAPRISM_SECURITYPOLICY_ROLESOURCES_<ROLE>` and `DATAPRISM_SECURITYPOLICY_ROLES_<ROLE>` for one role do not mix.
- [ ] AC7 Nothing is enforced: a 0.8 configuration starts and answers as before, and no test class outside Owns is in the diff.
- [ ] AC8 The property list gains one line. `spi-signatures.txt` changes only in its `SecurityPolicy` and `AuthorizationDecision` lines, and keeps their old constructors. `codes.txt` is not in the diff. The register has the key, the type and the new components, and the finding kind that 378 adds (OD-378-1).
- [ ] AC9 In a scratch copy each mutation fails a named test: patterns of every held role joined whatever it grants; a prefix matched anywhere in the name; a pattern trimmed.
- [ ] AC10 `./mvnw -B verify` passes.

## Checks
The counts for existing classes start from their test methods at 8427d32d.
- `grant` test — AC1, AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=SourceGrantTest`
  report: `data-prism-core/target/surefire-reports/TEST-*SourceGrantTest.xml`
  min-passing: 10  max-skipped: 0
- `policy` test — AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-security -am test -Dtest=SecurityPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*SecurityPolicyTest.xml`
  min-passing: 21  max-skipped: 0
- `authorise` test — AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-security -am test -Dtest=AuthorizationServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*AuthorizationServiceTest.xml`
  min-passing: 11  max-skipped: 0
- `scope` test — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-security -am test -Dtest=ScopeResolverTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*ScopeResolverTest.xml`
  min-passing: 16  max-skipped: 0
- `binding` test — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=RoleSourcesConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*RoleSourcesConfigurationTest.xml`
  min-passing: 5  max-skipped: 0
- `lists` read — AC7, AC8, AC9
  how: the diff holds only the additions named; the Outcome names the failing test of each mutation.
- `verify` command — AC10
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Reading the grant, every startup check and the removal of the old constructors: 354.
- Fixtures outside Owns: 351, 352, 353. Prose pages: 358.

## Outcome

Landed on 2026-12-26 as merge `d8b9e9da`, verified at `1544e345`. `dataprism.security-policy.role-sources` (`role-sources` in `fromYaml`) is read, a pattern outside the grammar is refused at startup, and `InvestigationContext.sources` carries the `SourceGrant` of the called tool. Nothing reads the grant yet, so no source is denied by `role-sources` until 354.

**Verification.** One code review, clean, with no fix round; acceptance approved. A full `verify` in parts: 6,767 tests, 0 failed, 42 skipped (39 of them the Hazelcast spikes that run on an upgrade only). 336 and 350 were not verified together. The `grant` check names `-pl data-prism-core` without `-am`; offline it needs `-am -Dsurefire.failIfNoSpecifiedTests=false`.

**Mutations**, each in a scratch copy:

| Mutation | Failed tests |
|---|---|
| join the patterns of every held role | `AuthorizationServiceTest.roleWithoutTheCapabilityAddsNothing` |
| match a prefix anywhere in the name | `SourceGrantTest.prefixMatchesStartOfName` |
| trim a pattern | `SourceGrantTest.outsideGrammarRefused` and `SecurityPolicyTest.patternOutsideGrammarRefused` |

**For 281.** Changelog: new key `dataprism.security-policy.role-sources` (role to source patterns, default empty), not enforced yet; new type `SourceGrant`; `SecurityPolicy` gains `roleSources`; `AuthorizationDecision` and `InvestigationContext` gain `sources`, and the old constructors stay, each giving a grant of nothing, until 354. No migration until 354 enforces the grant.

**For 351 to 354.** The old constructors give a grant of nothing.

**Limits.**

- The register lists `PARTIAL_OVERLAP`, the finding kind that 378 adds, before the enum exists.
- f-7k3n (P3): the `dataprism.security-policy` group row in `docs/configuration.md` did not mention `role-sources`; this record added it.
