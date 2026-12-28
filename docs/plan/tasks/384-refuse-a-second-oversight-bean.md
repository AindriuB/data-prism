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
