# 384 — Refuse a second bean that would replace the oversight checks

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/PrivacyExtensionPoints.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/OversightWiring.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/PrivacyExtensionPointsTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/OversightConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/bean-inventory/**
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/AutoConfiguredBeanInventoryTest.java *(the number of bean methods only: AC3 adds one)*
- docs/extending.md

## Goal
`ToolAdmission` applies the pause, the approvals and the rate limit. An application bean of that type marked `@Primary` replaces it, and nothing says so: `ToolAdmission.none()` would switch all three off. Refuse it at startup, as for the other privacy-critical beans. After the freeze a new refusal would be a breaking change.

## Context
Line numbers are at 1ca392c2. This is archive:794 of the untasked security follow-ups.
- `PrivacyExtensionPoints.java:146` lists `dataPrismToolAdmission` as `REPLACEABLE` with no guard. `refuseCompetingBeans` (:200) is the shared check and raises `FORBIDDEN_PRIVACY_OVERRIDE`. `CatalogWiring.java:60-69` shows its use.
- `refuseCompetingBeans` asks one bean factory and does not look at a parent. `AuditWiring` shows a check that includes ancestors.
- The check needs a preflight bean, so `PrivacyExtensionPoints` gains a row for it.
- `OversightWiring` builds `OversightPolicy` and `ToolAdmission` without a condition, so a second bean without `@Primary` already fails the start, with Spring's own error.
- `OversightState`, `ApprovalStore`, `CallerRateLimiter` and `ParameterFingerprinter` are meant to be replaced, and stay so.
- Found no main code or test in the repository that declares either type as a Spring bean. `ApprovalDecisionAuditTest` in the server builds a `ToolAdmission` by hand, which this does not touch.

## OD-384-1 (decided, coordinator, 2026-12-27): whether the two beans may be replaced
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- **Chosen:** refuse a competing `ToolAdmission` or `OversightPolicy`.
- Rejected: leaving them replaceable without a word, as today.

## Acceptance
- [ ] AC1 An application bean of type `ToolAdmission` or `OversightPolicy`, or of a subtype, refuses startup with `FORBIDDEN_PRIVACY_OVERRIDE`, with and without `@Primary`, in this context and in a parent.
- [ ] AC2 An application `OversightState`, `ApprovalStore`, `CallerRateLimiter` and `ParameterFingerprinter` still replace ours.
- [ ] AC3 Both beans are `PRIVACY_CRITICAL` with `COMPETING_BEAN_REFUSAL`. The bean inventory gains only the lines of the preflight bean and of the two checks, and `bean-methods.txt` changes the classification of the two beans. Nothing else in it changes.
- [ ] AC4 `docs/extending.md` says which oversight parts an application may replace and which it may not.
- [ ] AC5 In a scratch copy, removing either check fails a named test.
- [ ] AC6 `codes.txt` is not in the diff, and `./mvnw -B verify` passes.

## Checks
- `guard` test — AC1, AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest='OversightConfigurationTest,PrivacyExtensionPointsTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*OversightConfigurationTest.xml`
  min-passing: six more than on `main` when the task starts  max-skipped: 0
- `read` read — AC3, AC4, AC5
  how: the diff and the Outcome.
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The `FORBIDDEN_PRIVACY_OVERRIDE` hint in `RefusalGuide.java` and its row in `docs/configuration.md` list the guarded types, and `RefusalGuideCoverageTest` keeps the two equal. 281 adds the two names to both: give them in the Outcome. 381 owns both files in this wave.
- Plain-Java embedders, who build the server themselves.

## Outcome

Landed 2026-12-28, verified at `db7dd59fdbc7f4a7ee953b6ff512fc03f46f68d9`. An application `ToolAdmission` or `OversightPolicy` bean refuses startup with `FORBIDDEN_PRIVACY_OVERRIDE`, with or without `@Primary`, in the context or in a parent. `OversightState`, `ApprovalStore`, `CallerRateLimiter` and `ParameterFingerprinter` stay replaceable, and `docs/extending.md` has the section "Oversight: what you may replace". The bean count in `AutoConfiguredBeanInventoryTest` went up by one, for the preflight bean.

A whole `./mvnw -B verify` passed at `8043d8da` (6942 tests, 0 failed, 42 skipped). One test and one page changed after it, and every test of `data-prism-spring-boot-autoconfigure` passed at the head. Three code reviews ran at high effort: the first round found three missing tests and four gaps on the page, the second one missing test, the third nothing. Acceptance was approved.

Two things changed beyond the two types. The parent-context check is in the shared `refuseCompetingBeans`, so every type it guards is now refused in a parent too, `SourceVisibility` included, which closes a finding of the second review of 354. A parent bean is exempt only if a class of the framework's package declares it under the framework's name. A test that mocks `ToolAdmission` with `@MockitoBean` is now refused; mock `OversightState`, `ApprovalStore` or `CallerRateLimiter` instead.

Mutations in a scratch copy, each failing a named test:

| Mutation | Failing tests |
|---|---|
| without the `ToolAdmission` check | 8, among them `refuses_an_application_tool_admission_with_and_without_primary` |
| without the `OversightPolicy` check | 5, among them `refuses_an_application_oversight_policy_with_and_without_primary` |
| without the parent check | `refuses_a_bean_in_a_parent_context`, `a_guarded_bean_in_a_parent_context_is_refused` |
| without the hand-registered check | `refuses_an_instance_registered_by_hand_under_the_frameworks_name` |
| without the `PostCheck` parent check | `refuses_a_lazy_factory_in_a_parent_whose_declaration_does_not_name_its_type` |
| only the first parent walked | `refuses_a_bean_in_a_grandparent_context` |
| without both later `declaredBy` checks | `refuses_a_definition_that_takes_the_frameworks_name_after_the_preflight` |

Removing only one of the two later `declaredBy` checks fails no test, because the other still refuses that input.

Limits, as `docs/extending.md` states them: code that reaches into the bean factory (a resolvable dependency, an instance supplier on the framework's definition, a post-processor that replaces the bean under its own name) is inside the trust boundary and is not detected. An application that builds its own `HttpTransport` brings its own `ToolAdmission`, and `ToolAdmission.none()` there switches the pause, the approvals and the rate limit off without a refusal. An instance registered by hand after startup is not covered, and the check of the framework's own name reads `@Bean` method metadata, so it assumes no Spring AOT.

For 281: add `ToolAdmission` and `OversightPolicy` to the types the `FORBIDDEN_PRIVACY_OVERRIDE` hint names, in `RefusalGuide.java` and in `docs/configuration.md`. Changelog line: An application `ToolAdmission` or `OversightPolicy` bean now refuses startup, and a guarded bean in a parent context does too. A test that mocks `ToolAdmission` with `@MockitoBean` is refused: mock `OversightState`, `ApprovalStore` or `CallerRateLimiter` instead.
