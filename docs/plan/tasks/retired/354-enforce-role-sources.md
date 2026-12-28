# 354 — Deny a source that no role pattern grants, and refuse a policy without patterns at startup

**Repo:** .
**Release:** 0.9.0
**Depends on:** 351, 352, 353, 355
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/InvestigationContext.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/model/InvestigationContextTest.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/SecurityPolicy.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/AuthorizationDecision.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/SecurityPolicyTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/AuthorizationDecisionTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/AuthorizationServiceTest.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/ScopeResolverTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/SourceLabels.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/SourceSelection.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/catalog/SourceVisibility.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/LabelsAndTargetingTest.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/catalog/SourceCatalogTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/SourceGrantEnforcementTest.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolCalls.java *(the approval binding only)*
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolAdmissionEnforcementTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolRefusalTest.java *(the pinned bindings only)*
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/TargetSourcesToolTest.java *(a pinned binding only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/CatalogWiring.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/SecurityPolicyProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismPropertiesValidator.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/RoleSourcesConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/bean-inventory/**
- data-prism-architecture/src/test/resources/freeze/codes.txt
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt
- docs/configuration.md
- docs/plan/design/catalog.md
- docs/plan/design/contract-register.md

## Goal
350 to 353 carry a grant with every call and give every fixture one. Now apply it: a caller may use a source through a tool only if one role it holds grants both. A 0.8 policy taken over unchanged must refuse to start instead of answering empty. The surface freezes at 0.9.0, so this lands before it.

## Context
Line numbers are at 8427d32d.
- docs/plan/specs/2026-12-25-per-source-authorisation.md sections 3 to 7. Decided: OD-SA-1 (a), D-RM-11 (a), catalog OD-C4 (a), OD-C5.
- `SourceLabels.forRequest` (:95) is the only place that evaluates the predicate (:110). The context orchestrator, `follow` and the catalog queries all call it, so no tool class changes.
- `SourceSelection.unselected` (:80) returns an empty set when nothing serves the type; the call then ends as `NO_SOURCE_DATA`. A refusal with an audit reason already reaches the `catalog` key (`DefaultContextOrchestrator` :253).
- The validator's role checks are in `validatePolicy` (:841). Plain Java and an application `SecurityPolicy` bean pass only through the record's constructor.
- The rows that need the catalog belong in `CatalogWiring.dataPrismCatalogSignals`, which builds the catalog on a lazy start too and lets a refusal stop it. No bean is added.
- `CatalogWiring.refuseCompeting` refuses an application bean of a type. For `SourceVisibility` there is no bean of our own to except. Each such check adds a `dataPrismCompetitionCheck.<type>` line to the files in `bean-inventory/`.
- `RefusalGuideCoverageTest` wants a hint and an index row for each startup code.
- Left by 351 and 352 (their Outcomes): four test files still use the constructors that AC3 removes (`InvestigationContextTest`, `AuthorizationDecisionTest`, `AuthorizationServiceTest`, `ScopeResolverTest`), and three tests of `RoleSourcesConfigurationTest` assert that a role without patterns starts. All are in Owns (two joined on 2026-12-28).

## Contract: startup
| Condition | Result |
|---|---|
| a role with a capability other than `EXPOSE_SOURCE_NAMES` has no pattern, or an empty list | `MISSING_ROLE_SOURCES`; the text names the role and says that `"*"` keeps the 0.8 behaviour |
| `role-sources` names a role that `roles` lacks, or one with only `EXPOSE_SOURCE_NAMES` | `INVALID_SOURCE_ROLE` |
| a pattern outside the grammar | `INVALID_SOURCE_PATTERN` |
| a full name that is not registered (Spring only) | `UNKNOWN_SOURCE_PATTERN` |
| a prefix that matches no registered source (Spring only) | starts, one WARN |
| a registered source that no pattern matches (Spring only) | starts, one WARN that lists the names |

The first three are thrown by `SecurityPolicy` as `StartupRefusalException`, and before that by the validator, after its role checks, as `DataPrismConfigurationException`. The Spring-only rows read the effective `SecurityPolicy` bean.

## Contract: calls
| Case | Client | Audit |
|---|---|---|
| a targeted or described source not permitted | `SOURCE_NOT_AVAILABLE` | `catalog=REFUSED:CATALOG_SOURCE_NOT_PERMITTED` |
| `follow` to a source not permitted | `LINK_INVALID` | `link=REFUSED:LINK_TARGET_NOT_PERMITTED`, not counted by the limiter |
| `list_sources`, no permitted source | an empty list | `ALLOW` |
| untargeted, no permitted source serves the type | `SOURCE_NOT_AVAILABLE` | `catalog=REFUSED:CATALOG_NO_PERMITTED_SOURCE` |
| a permitted source serves the type and has no record | `NO_SOURCE_DATA` | unchanged |

## Amendment, 2026-12-28: an approval covers the sources it was asked for
OD-354-1, decided by the orchestrator after the code review (f-yenm); the owner may still change it. An approval is bound to the caller, scope, purpose, client, capabilities and arguments, and `ToolCalls.binding` says that every field of `InvestigationContext` is accounted for. The source grant is not. With this task the grant decides what an approved call reads, so an approval asked for under `public-*` could be used after the caller gained `hr-*`, by another role or by a wider policy. **The binding gains the sorted patterns of the grant**, in the one method that every tool uses. An approval that waits while the grant changes, in either direction, is no longer valid, and neither is one given before an upgrade to 0.9: it is asked for again. Rejected: a follow-up, because it would ship the gap with the feature that opens it.

## Acceptance
- [ ] AC1 The two-role case of section 3: role A holds `GET_ENTITY_CONTEXT` on `public-*`, role B `LIST_SOURCES` on `hr-*`. The caller cannot read an `hr-*` source, targeted or not, and `list_sources` shows no `public-*` source.
- [ ] AC2 `SourceLabels` needs the grant and `SourceVisibility.permitted`. A predicate that permits all widens no grant, and one that denies still narrows it. The empty grant permits no source.
- [ ] AC3 The constructors without a grant are gone from the three types.
- [ ] AC4 Each row of the startup table has a Spring test that asserts the exact code or the one WARN; the first three rows also have a plain Java one. The 0.8 policy unchanged is one of them. No text shows a pattern that is outside the grammar.
- [ ] AC5 Each row of the call table has a test for each tool it names: `get_entity_context` and `compare_entity_sources`, `describe_source`, `follow`, `list_sources`. The untargeted refusal is the same whether a hidden source serves the type or none does.
- [ ] AC6 For a caller whose roles grant different sources to `list_sources` and `get_entity_context`, each tool uses its own. A link to a source that `follow` may not use is refused.
- [ ] AC7 A `follow` link and a `list_sources` page link issued before a policy narrows are refused as `LINK_INVALID` after it.
- [ ] AC8 `EXPOSE_SOURCE_NAMES` from one role shows real names for the sources that another grants, and for no other source.
- [ ] AC9 An application `SourceVisibility` bean refuses startup with `FORBIDDEN_PRIVACY_OVERRIDE`.
- [ ] AC10 With the refusal in place `docker/smoke/java-runtime-smoke.sh` passes, and the quickstart built from source and the three-member soak overlay start and answer one call.
- [ ] AC11 `codes.txt` gains the four startup codes and `CATALOG_NO_PERMITTED_SOURCE`, and nothing else. `spi-signatures.txt` loses the two old constructors. The bean inventory gains only the check of AC9.
- [ ] AC12 `docs/configuration.md` has the hint rows, a section on the pattern forms (quotes for `"*"`; a later source is granted if a pattern matches it) and patterns in its worked example. `design/catalog.md` (:215, :534) says that the grant is the called tool's. The register has the new names, and row 1 of its section 6.5 is closed.
- [ ] AC13 In a scratch copy each mutation fails a named test: the grant ignored in `SourceLabels`; sources joined across roles; `NO_SOURCE_DATA` for the untargeted row; the check left out of `SecurityPolicy`.
- [ ] AC14 `./mvnw -B verify` passes.
- [ ] AC15 (2026-12-28) For every tool, an approval given under one grant is refused, and not consumed, when the same call comes with another grant and equal capabilities, wider or narrower; with the same patterns in another order it is accepted. In a scratch copy, a binding without the patterns fails a named test. The Javadoc of `binding` names the field. The Outcome has the migration line.
- [ ] AC16 (2026-12-28) `design/catalog.md` gives `SOURCE_NOT_AVAILABLE` its reason `CATALOG_NO_PERMITTED_SOURCE` in the table of audit reasons (:731), and rule 1 of the same section (:721) says that a count of zero is refused.

## Checks
The counts for existing classes start from their test methods at 8427d32d, or from the task that adds the class.
- `enforcement` test — AC1, AC5, AC6, AC7, AC8
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=SourceGrantEnforcementTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*SourceGrantEnforcementTest.xml`
  min-passing: 14  max-skipped: 0
- `labels` test — AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=LabelsAndTargetingTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*LabelsAndTargetingTest.xml`
  min-passing: 17  max-skipped: 0
- `policy` test — AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-security -am test -Dtest=SecurityPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*SecurityPolicyTest.xml`
  min-passing: 26  max-skipped: 0
- `startup` test — AC4, AC9
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=RoleSourcesConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*RoleSourcesConfigurationTest.xml`
  min-passing: 14  max-skipped: 0
- `smoke` command — AC10
  run: `docker/smoke/java-runtime-smoke.sh`
- `pages` read — AC10, AC11, AC12, AC13
  how: the Outcome gives the command and the first answer of the quickstart and the soak overlay, and the failing test of each mutation; the lists and pages hold what the criteria name.
- `verify` command — AC14
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- Containers: a project name and an image tag of your own (`docker compose -p`, `QUICKSTART_IMAGE_TAG`), and stop only what you started. The images build with `load-test/soak/build-images.sh` and `compose.build.yaml`.

## Out of scope
- `docs/tools.md`, the migration notes, the changelog and `server.json`: 358. The tools of 339 to 344.
- A fixture that 351 to 353 missed may get its pattern here, and nothing else; the Outcome names it.

## Outcome

Landed 2026-12-28, verified at `21aa692d911828a7ea412af983accd87526f706c`. A tool role now needs `dataprism.security-policy.role-sources`, and a caller uses a source through a tool only if one role it holds grants both. An approval is bound to the sorted patterns of the grant (OD-354-1). Two fix rounds: the first review found that an approval did not cover the source grant (AC15, AC16), the second that no test held the order of the patterns in the binding. The third review was clean and acceptance approved.

A whole `./mvnw -B verify` passed at `a95f7333` (6,924 tests, 0 failed, 42 skipped). Three test classes of `data-prism-mcp` changed after it, and all tests of that module passed at the verified commit.

What an adopter sees: a policy taken over from 0.8 unchanged refuses to start (`MISSING_ROLE_SOURCES`, and the text says that `"*"` keeps the 0.8 behaviour); the constructors without a grant are gone; an application `SourceVisibility` bean refuses startup; an approval given before the upgrade, or whose caller's grant changed since, is asked for again.

Mutations in a scratch copy, each failing a named test:

| Mutation | Failing tests |
|---|---|
| the grant ignored in `SourceLabels` | 13 of `SourceGrantEnforcementTest` (for example `targetedIsRefused`), 4 of `LabelsAndTargetingTest` (for example `predicateDoesNotWidenTheGrant`) |
| sources joined across roles | `AuthorizationServiceTest.roleWithoutTheCapabilityAddsNothing`, 6 of `SourceGrantEnforcementTest` (for example `untargetedDoesNotCombineRoles`) |
| the untargeted row left as `NO_SOURCE_DATA` | `LabelsAndTargetingTest.noPermittedSourceForTheType`, `SourceGrantEnforcementTest.untargetedWithNothingPermitted` |
| the check left out of `SecurityPolicy` | 6 of `SecurityPolicyTest` (for example `aPolicyOfVersion08IsRefused`) |
| the binding without the patterns | `ToolAdmissionEnforcementTest.approvalIsBoundToTheSourceGrant`, `EveryToolRefusalTest.bindingsAreUnchanged` |
| the binding without the sort | `EveryToolRefusalTest.grantPatternsAreBoundSorted`, in 5 of 5 separate JVM runs |

AC10. The smoke script (`bash docker/smoke/java-runtime-smoke.sh`, from a scratch copy in which only the cluster subnet of the multi-instance compose file was changed) passed, with both members in one cluster. The quickstart was built from source (`docker compose -f compose.yaml -f compose.build.yaml` with an own project name, image tag and ports, `up --build -d`, then `examples/quickstart-demo/run.sh`); its first answer was `get_entity_context` with `isError` false, subject `SUBJ-KNSYWNZ9`, one source `ANSWERED`, `customerName` pseudonymised and `email` `[REDACTED]`. `run.sh` itself exits 1 although the call is answered; no change of this task caused that. The soak overlay (four images built with `docker build`, then `docker compose -f docker/multi-instance/compose.yaml -f load-test/soak/compose.soak.yaml` with an own subnet and ports, `up -d --no-build`) formed three members, and `get_entity_context` through the load balancer gave the same first answer. No fixture or shipped configuration needed a change.

Limits: the container runs were made before the last two commits, with an own subnet and images built by hand. The shipped policy grants `"*"`, so no container run shows a denial or a startup refusal; only the unit and Spring tests do. The smoke script makes no call. The `role-sources` checks against registered sources are Spring only. The validator applies the three record rules to `dataprism.security-policy` properties, also when the application supplies its own `SecurityPolicy` bean.

Changelog line, for 281: Breaking: per-source authorisation is enforced. Every role with a capability other than `EXPOSE_SOURCE_NAMES` needs `dataprism.security-policy.role-sources`, or startup is refused (`MISSING_ROLE_SOURCES`; also `INVALID_SOURCE_ROLE`, `INVALID_SOURCE_PATTERN`, `UNKNOWN_SOURCE_PATTERN`). A source the called tool is not granted is denied; a call that names no source and has no permitted source is `SOURCE_NOT_AVAILABLE`, no longer `NO_SOURCE_DATA`. An application `SourceVisibility` bean is refused. The constructors of `SecurityPolicy`, `AuthorizationDecision` and `InvestigationContext` without sources are removed.

Migration line, for 358: add `role-sources` for every tool role; `"*"` keeps the 0.8 behaviour. Do not add it for a role that only holds `EXPOSE_SOURCE_NAMES`. Java callers pass the role sources map and a `SourceGrant` to the three constructors. An approval that was given before the upgrade, or whose caller's source grant changed since, is asked for again.
