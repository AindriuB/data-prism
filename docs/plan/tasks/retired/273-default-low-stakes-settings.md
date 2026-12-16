# 273 — Default the low-stakes settings and derive the JWT and writer id from Spring

**Repo:** `.`
**Release:** 0.9.0 (changes the starter's public contract; must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once every 0.8 brief has merged
**Depends on:** 260 (creates `freeze/codes.txt`, which this task may edit), 203 (`SecurityWiring.BypassCheck`, the guard pattern to copy), 246 and 247 (the last 0.8 editors of `DefaultContextOrchestrator.java`), 210 (case authorisation stays required; 210 also owns `validatePolicy`), 211, 254, 255, 284 and 286 (PR #164; 284 and 286 replace the deferred 230; these are the last 0.8 editors of `DataPrismPropertiesValidator.java`, `frozen-property-names.txt`, `additional-spring-configuration-metadata.json`, the bean inventories and `docs/configuration.md`)
**Wave:** 15 (0.9 starter onboarding; filed 2026-10-23 from `docs/plan/specs/2026-10-23-starter-onboarding.md`)
**Decisions:** OD-273-1 (`PT8H`) and OD-273-2 (a) were decided by the owner on 2026-12-15 (below). OD-273-3 was decided (a) by the owner on 2026-10-24 (below). The settings to default and derive, and the ones that stay required, are owner decisions already made in the spec, section 1. Amendment 1 (owner, 2026-12-16, below): the starter provides the JWT decoder, and Owns is wider. Amendments 2 to 5 (owner, 2026-12-16) are below; amendment 5 is the guard's current rule.
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/PrivacyProperties.java *(the `profile` and `scope-lifetime` defaults only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/IdentityProperties.java *(the `resolver` default only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/HazelcastProperties.java *(the `topology` default only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/SecurityProperties.java *(the `Jwt` group only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/AuditProperties.java *(the `writer-id` derivation only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/IdentityResolverSelection.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/Preflights.java *(`dataPrismIdentityResolverPreflight`'s Javadoc only; its checks do not change)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/DefaultedPassThroughIdentityResolver.java *(new, package-private: the default; since amendment 3 nothing decides by its type)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/IdentityResolverGuard.java *(new; name may differ: the startup guard)*
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java *(insertions only: a public `final` `sourceCount()` accessor, `@since 0.9`, returning a `private final` field set in the constructor; the class stays `final`)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestratorSourceCountTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/IdentityResolverGuardTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/IdentityResolverGuardLifecycleTest.java *(deleted by amendment 1; `IdentityResolverGuardStartupTest` in `data-prism-server` replaces it)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/PrivacyExtensionPointsTest.java *(insertions only: the guard's case and the decoder's)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/jwt/JwtDecoderSupport.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/EffectiveSettingsReport.java *(new; name may differ: the startup log block that lists every defaulted or derived value)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/DataPrismAutoConfiguration.java *(insertions only: the report if it is a bean, the `@Import` entries and `beforeName`, and the import order and line wrapping of finding f-adkb; by amendment 4 also the class's auto-configuration order, with `beforeName` and the decoder import removed)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/ScopeBudgetWiring.java *(Javadoc only; amendment 1)*
- data-prism-spring-boot-autoconfigure/pom.xml *(only the comment at about :30-34 that says the decoder classes are not auto-configured beans; amendment 1)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/PrivacyExtensionPoints.java *(insertions only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismPropertiesValidator.java *(the privacy, identity, security-JWT, operator-audience (:487), audit `writer-id` and hazelcast `topology` checks, including the `CLUSTER_SETTINGS_IGNORED` checks at about :229-233 and :655-662 and the re-identification topology check at about :463, only)*
- data-prism-spring-boot-autoconfigure/src/main/resources/META-INF/additional-spring-configuration-metadata.json
- data-prism-spring-boot-autoconfigure/src/test/resources/io/github/aindriub/dataprism/spring/boot/frozen-property-names.txt *(only as OD-273-2 decides)*
- data-prism-spring-boot-autoconfigure/src/test/resources/configuration-metadata-gaps.txt
- data-prism-spring-boot-autoconfigure/src/test/resources/bean-inventory/*.txt *(regenerated; only lines for beans this task adds)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/DefaultedSettingsConfigurationTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/SpringDerivedSettingsTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/*.java *(existing tests: the property sets that start a context, the bean count in `AutoConfiguredBeanInventoryTest`, and the repairs of findings f-5zxx and f-r7wg only; by amendment 4 also the second root in the bean sweeps of `AutoConfiguredBeanInventoryTest` and `AutoConfiguredBeanClassificationTest`, and runners that must load the decoder's own auto-configuration)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/descriptors/ScrubberDescriptorWiringTest.java *(configuration arguments only; amendment 1)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/JwtDecoderSupportTest.java *(whole file, not only configuration)*
- data-prism-server/src/main/java/io/github/aindriub/dataprism/server/ServerSecurityConfiguration.java *(the JWT view copy at :140-160 only)*
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/** *(existing files: configuration arguments only, and the rendering coverage of finding f-5zxx; one new file, `IdentityResolverGuardStartupTest.java`, by amendment 1)*
- data-prism-integration-tests/src/main/resources/application.yaml
- data-prism-integration-tests/src/main/java/io/github/aindriub/dataprism/example/http/SecurityConfig.java *(the Javadoc's property names only)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/*.java *(existing files: configuration only)*
- data-prism-quickstart-extension/src/test/java/io/github/aindriub/dataprism/quickstart/extension/QuickstartSmokeIT.java *(configuration only)*
- data-prism-quickstart-issuer/src/main/java/io/github/aindriub/dataprism/quickstart/issuer/JwksController.java *(comments and printed property names only)*
- data-prism-quickstart-issuer/src/main/java/io/github/aindriub/dataprism/quickstart/issuer/IssuerProperties.java *(comments and printed property names only)*
- load-test/src/main/java/io/github/aindriub/dataprism/loadtest/ServerProcess.java *(configuration arguments only)*
- docker/server/application.yaml *(the JWT settings only, and only under OD-273-2 (a))*
- compose.yaml *(the JWT settings only, and only under OD-273-2 (a))*
- docker/multi-instance/compose.yaml *(the JWT settings only, and only under OD-273-2 (a))*
- docker/multi-instance/kubernetes.yaml *(the JWT settings only, and only under OD-273-2 (a))*
- .env.example *(the JWT setting names only; the owner edits this file, and no agent reads or changes it)*
- docker/distribution/Dockerfile *(the JWT setting names only; added 2026-12-15, both use the old keys)*
- server.json *(the JWT environment-variable names; and by amendment 3 the description and `isRequired` of each setting this task defaults or derives)*
- data-prism-spring-boot-autoconfigure/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports *(one entry for the decoder; amendment 4)*
- docs/developer-guide/custom-identity-resolver.md *(amendment 4: the passages on when a resolver is required, at about :208-224 and :256-261, and the load-order rule)*
- docs/developer-guide/write-an-adapter.md *(amendment 4: the resolver passage at about :73-77)*
- docs/developer-guide/index.md *(amendment 4: the resolver passage at about :51-57, and the diagram's alt text at :63, amendment 5)*
- docs-site/diagrams/extension-points.mmd *(amendment 5: the node that says a missing resolver always refuses)*
- docs-site/diagrams/README.md *(amendment 5: that diagram's rows for the same node and for `PassThroughProperty`)*
- docs/assets/diagrams/extension-points.svg *(amendment 5: rendered by `render.sh`, never edited by hand)*
- README.md *(only the list of what `DataPrismProperties.validate()` demands, at about :133; amendment 3)*
- examples/agent-config/remote-http/claude-code-add-remote.sh *(the JWT property names only, and only under OD-273-2 (a))*
- docs/agents/remote-http.md *(the JWT property names only, and only under OD-273-2 (a))*
- docs/reidentification.md *(the JWT property names only, and only under OD-273-2 (a))*
- docs/protect-your-own-api.md *(the JWT property names; and by amendment 3 the identity-resolver passages at about :258-292 and the proof-table row at :592)*
- docs/configuration.md *(the rows and group-table cells for the keys this task defaults or derives, every mention of `dataprism.security.jwt.*` (for example :58, :705 and :802) as OD-273-2 decides, and a new "Defaults and derived settings" section)*
- docs/multiple-instances.md *(the one sentence already changed, amendment 1; the `CLUSTER_SETTINGS_IGNORED` row at about :207, amendment 4)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(only the codes this task adds or removes, and one `not-a-code` row for `KUBERNETES_SERVICE_HOST`)*
- docs/plan/design/contract-register.md *(rows for codes this task adds or retires; the four `dataprism.security.jwt` property rows, marked `removed`; the defaults of `hazelcast.topology`, `privacy.profile` and `privacy.scope-lifetime`)*

## Goal
A Spring Boot developer should set only what is a security decision. Default the six low-stakes settings, take the JWT settings and the audit writer id from the Spring properties the developer already has, and print every defaulted or derived value at startup so that nothing is silent. The security decisions stay required with no default: the HMAC key reference, the caller-claim mappings, the security policy, the audit sink and case authorisation (210).

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, section 1: the binding list of what is defaulted, derived and still required.
- Defaults to set (each visible in `spring-configuration-metadata.json` so that `ConfigurationMetadataDocumentedTest` compares it with `docs/configuration.md`):
  - `dataprism.privacy.profile`: `DEFAULT`.
  - `dataprism.privacy.scope-lifetime`: OD-273-1.
  - `dataprism.identity.resolver`: `pass-through`, but only when exactly one source is configured (OD-273-3, decided (a) 2026-10-24). `IdentityResolverSelection.java` (its `@ConditionalOnProperty(prefix = "dataprism.identity", name = "resolver", havingValue = "pass-through")`), and a startup guard that reads the sources the orchestrator actually serves (OD-273-3 below).
  - `dataprism.hazelcast.topology`: `single-node`. Coordinator decision of 2026-10-24, after the second external review of PR #162: the default removes `MISSING_CLUSTER_TOPOLOGY` (`DataPrismPropertiesValidator.java:627`), so a deployment that meant to cluster must not silently run alone.
    - Any `dataprism.hazelcast` member, join, cluster-name, security (cluster key, name key, rotation), trusted-network (284's `trusted-network` and `member.trusted-ranges`), approval-quorum, lock-timeout or approval-sweep-interval setting without an explicit `topology: embedded` refuses with the existing `CLUSTER_SETTINGS_IGNORED`. That covers both the defaulted and the explicit `single-node` topology. The message names the first such property set and says to set `dataprism.hazelcast.topology: embedded` or remove it. Today's checks (about :229-233 and :655-662) already refuse explicit `single-node` with these settings; extend them to every setting in that list, and to the defaulted case.
    - `dataprism.reidentification.enabled: true` without an explicit `embedded` topology still refuses as today (about :463).
    - `MISSING_CLUSTER_TOPOLOGY` is retired. It is removed from the validator, the contract register and `freeze/codes.txt`, and the Outcome gives 281 a migration line and a CHANGELOG entry (Removed: the code; Changed: the default).
    - The effective topology is always in the startup report, once at INFO, whether it was defaulted or set. The defaulted line says that each replica runs alone, so budgets and limits are per replica (third external review of PR #162).
    - When the topology is defaulted (not set) to `single-node` and `KUBERNETES_SERVICE_HOST` is set to a non-blank value, read through Spring's `Environment.getProperty("KUBERNETES_SERVICE_HOST")` and never `System.getenv` (the system environment is a property source, so the real variable works, and tests can set it through the runner's properties), startup logs one WARN. It says that replicas will not share state and names `dataprism.hazelcast.topology: embedded`. Startup is not refused: the owner chose single-node as the default. An explicit `single-node` gives no WARN.
  - `dataprism.transport.mode`: already `http` (`TransportProperties.java:7`); list it in the report only.
  - `dataprism.metrics.sink` is **not** this task's; 276 defaults it with the Micrometer bean.
- Derivations:
  - JWT: `spring.security.oauth2.resourceserver.jwt.issuer-uri`, `jwk-set-uri` and `audiences`. Today the issuer, audience and exactly one of `jwk-set-uri` or `issuer-discovery-uri` come from `dataprism.security.jwt.*` (`DataPrismPropertiesValidator.java:514-530`, `JwtDecoderSupport.java:57`). Mapping: Spring's `issuer-uri` is the trusted issuer; `jwk-set-uri` set means keys are fetched from it with no discovery; `jwk-set-uri` unset means issuer discovery through `issuer-uri`. Every existing check on these values (HTTPS except local fixtures, `INVALID_JWT_LOCATION`, the audience validator) keeps applying to the derived values.
  - Audience (decided at filing, low stakes): Spring's `audiences` is a list; a token must carry at least one listed audience, as Spring does. An empty list refuses with the existing `MISSING_JWT_AUDIENCE`. `OPERATOR_AUDIENCE_SHARED` (`DataPrismPropertiesValidator.java:487`) refuses when the operator audience is any entry of the list.
  - `dataprism.audit.writer-id` defaults to `spring.application.name` when that is set. Both unset still refuses `MISSING_AUDIT_WRITER`. The existing writer-id rules (no `/`, `INVALID_AUDIT_WRITER`) apply to the derived value.
- The JWT decoder must be ours, not Spring Boot's resource-server auto-configuration's, because ours adds the audience and location checks. The starter provides it as a bean (amendment 1, AC6).
- `ServerSecurityConfiguration.java:140-160` copies the JWT settings into the operator surface's view; it must read the same derived values.
- "Every default is visible": one INFO block at startup naming each defaulted or derived property, its effective value and its origin (`default`, `derived from spring.application.name`, and so on). It never prints a secret or a key reference's resolved value. The HMAC key reference, audit sink and the other required settings are not listed, because they are never defaulted.
- `docs/configuration.md:150-225` (the property reference table, with its `Default` column) and `:119-148` (the group table). 281 later splits the Required column; this task only corrects the cells for the keys above.
- docs/conventions.md: tests use the `ApplicationContextRunner` shapes already in `DataPrismAutoConfigurationTest`.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.
- From the 2026-10-27 re-plan of 210 (owner decision 2; the client-allowlist part reverses the 2026-10-24 decision): from 0.8 a context with the starter refuses to start unless case authorisation and the client allowlist are each decided. That means a `CaseAuthorizer` bean or `dataprism.security-policy.case-authorisation: token-trusted` (else `MISSING_CASE_AUTHORIZER`), and a `ClientAllowlist` bean, `dataprism.security-policy.allowed-clients`, or `dataprism.security-policy.client-allowlist: unrestricted` (else `MISSING_CLIENT_ALLOWLIST`). Neither is a low-stakes setting: do not default either. Every context this task's tests start decides both.

## OD-273-1: decided `PT8H` by the owner, 2026-12-15: the default `scope-lifetime`
- **Decided: `PT8H`.** It is one working session, and it is the value every shipped configuration already uses (`docker/server/application.yaml:32`, `docs/configuration.md:254`, `data-prism-integration-tests/src/main/resources/application.yaml:42`, `docs/protect-your-own-api.md:348`).
- Note: `ScopeResolver` extends a scope on each request (PLAN.md, 263's follow-ups), so this is an idle limit in practice. The caller's token expiry also caps it (`ScopeResolver.java:92-95`). The docs must say both.
- Corrected 2026-12-15: the lifetime does not rotate pseudonyms. The scope id is the case id (`ScopeResolver.java:127`) and the pseudonym is derived from it (`HmacSyntheticGenerator.java:72`), with no expiry in either. The lifetime caps how long cached identities, re-identification entries and scope-length links are kept. The docs must not claim rotation.
- Rejected: `PT1H`, which keeps identity data for less time but makes a later re-identification more likely to find no entry; and keeping it required.

## OD-273-3: decided (a) by the owner, 2026-10-24: when the identity resolver defaults to pass-through
A pass-through resolver uses the requested subject id as every source's key. With one source that is harmless. With two or more, a default would silently join records from sources that key the same person differently, which today's `MISSING_IDENTITY_RESOLVER` refusal stops. Found in the external review of PR #162.
- **Decided (a):** default to pass-through only when exactly one source is configured. With two or more sources and no resolver configured, startup refuses as today. This was the coordinator's recommendation.
- **Mechanism (rewritten 2026-10-26, coordinator, on the owner's instruction for a robust fix rather than a patched heuristic).** An earlier version counted adapter bean definitions in a `BeanFactoryPostProcessor`. The internal review of 95f7dd98 showed that a definition-time count cannot be made reliable.
  - It misses adapters: `FactoryBean<Object>`, a `@Bean` returning `Object`, a wrong `OBJECT_TYPE_ATTRIBUTE`, late singletons, parent contexts, and generated adapters registered after the preflight.
  - It also refuses wrongly: one source plus any untyped `FactoryBean`, and possibly a scoped proxy counted twice.
  - That approach is removed entirely. There is no definition-time count, no factory-bean walk and no union. `dataPrismIdentityResolverPreflight` keeps exactly its existing checks (`UNSUPPORTED_IDENTITY_RESOLVER`, and `MISSING_IDENTITY_RESOLVER` when no `IdentityResolver` bean is defined at all).
- **The default bean, marked.**
  - `IdentityResolverSelection`'s bean method keeps its name (`dataPrismPassThroughIdentityResolver`) and `@ConditionalOnMissingBean(IdentityResolver.class)`, so an application resolver always wins. Its condition gains `matchIfMissing = true`.
  - It reads the `Environment`. With `dataprism.identity.resolver` unset, it returns a `DefaultedPassThroughIdentityResolver`: a package-private final class that implements `IdentityResolver` by delegating to `PassThroughIdentityResolver`, and whose type is the mark.
  - With `dataprism.identity.resolver: pass-through` set explicitly, it returns a plain `PassThroughIdentityResolver`. That is an opt-in and is not marked.
- **The startup guard.**
  - `IdentityResolverGuard` implements `SmartInitializingSingleton`, and its `@Bean` method is `static` and `@Lazy(false)`. This is the pattern of 203's `SecurityWiring.BypassCheck` (`dataPrismSecurityBypassCheck`, on `wave/0.8-wave4` and on `main` once wave 4 merges), including its proxy unwrapping. It is classified `PRIVACY_CRITICAL` with `COMPETING_BEAN_REFUSAL`, as `BypassCheck` is, and has no `@ConditionalOnMissingBean`.
  - In `afterSingletonsInstantiated`, after every singleton exists, it obtains every `ContextOrchestrator` bean with `getBeansOfType(ContextOrchestrator.class, true, true)`. That also creates them under global lazy initialisation. It unwraps AOP proxies on each, nested ones included (amended 2026-10-26 after the internal review of 513f75c5, B2). The framework's orchestrator is either `dataPrismContextOrchestrator` (`OrchestrationWiring.java:62-73`) or, with configured JSON sources, `configuredJsonSourcesContextOrchestrator` (`ConfiguredJsonSourcesAutoConfiguration.java:166-185`).
  - Both bean methods build a `DefaultContextOrchestrator` from an injected `List<DataSourceAdapter<?>>`. That is the same resolution `DataPrismContractValidator.java:30` checks against the configured sources (`adapters.orderedStream().toList()`), and the list 254's `dataPrismSourceCatalog` is built from.
  - **`sourceCount()` cannot be under-reported (G3, 2026-10-26).** `DefaultContextOrchestrator` is already `public final class` (`DefaultContextOrchestrator.java:72` on `main`). `sourceCount()` is declared `final` as well, and returns a `private final int` assigned once in each constructor from the adapter list. So no subclass or later override can report fewer sources than the orchestrator serves, even if the class's `final` is ever removed. A guard in another package cannot read a package-private field, which is why this is a final method rather than a field read.
  - For a `DefaultContextOrchestrator`, the source count is its new `sourceCount()` (`@since 0.9`): the number of adapters it serves, computed from the list it was built with, calling no adapter method. That is exactly what that orchestrator serves.
  - It takes the `IdentityResolver` bean and unwraps AOP proxies on it (nested ones too). The checks below apply only when the bean is the starter's default, decided by its origin and not by its type (amendment 3). An application resolver, or an explicit `pass-through`, passes all of them.
  - **No orchestrator.** If there are zero `ContextOrchestrator` beans, it refuses `MISSING_IDENTITY_RESOLVER` with the message "no ContextOrchestrator found (usually: no data source is configured)". The message goes on to name the three ways to configure a source (`dataprism.sources`, a `json-sources:` file through `dataprism.json-sources.config-location`, and `@DataPrismSource`), and the resolver alternatives (`dataprism.identity.resolver`, an `IdentityResolver` bean, or an explicit `pass-through`). This fails closed; on the base commit such a context cannot serve MCP calls either.
  - **A custom orchestrator** (B1, coordinator decision 2026-10-26). If any orchestrator is not a `DefaultContextOrchestrator` after unwrapping, it refuses `MISSING_IDENTITY_RESOLVER`. The message says that a custom orchestrator requires `dataprism.identity.resolver` or an `IdentityResolver` bean, or an explicit `pass-through`. The framework cannot see what a custom orchestrator serves, and no list stands in for it. The earlier fallback to the validator's adapter list is removed.
  - **Several framework orchestrators.** If every orchestrator is a `DefaultContextOrchestrator`, the source count is the maximum `sourceCount()` across them. When the maximum is two or more sources, it refuses `MISSING_IDENTITY_RESOLVER`. The message gives the source count and the fix: configure `dataprism.identity.resolver` or an `IdentityResolver` bean, or set `dataprism.identity.resolver: pass-through` explicitly. It contains no source name, value or configured value.
- **What counts as a source.** A source is whatever a framework orchestrator serves, however it was registered: a bean definition, a factory bean, a `registerSingleton` (configured JSON), a late or ancestor-context bean, or a scoped proxy. A scoped proxy is one entry, because its `scopedTarget.` definition is not an autowire candidate. A `FactoryBean` whose product type is still `null` after construction is not served by the orchestrator, because Spring's collection injection does not match it. So it is not counted, and the guard and the orchestrator cannot disagree.
- **Parent and child contexts.** A `DefaultContextOrchestrator`'s injected list includes adapters from ancestor contexts, so they are counted. `getBeansOfType` reads the guard's own context, which is the context whose orchestrator the guard checks. An adapter in a sibling or child context that the orchestrator does not see is not.
- An explicit `dataprism.identity.resolver: pass-through` is still accepted with any number of sources, because the operator has stated it.
- The startup report lists the defaulted resolver with the origin "default: one source served".
- **Rejected:** (b) default to pass-through regardless of the source count, as the spec's list reads; this removes a refusal that prevents silent joins. (c) no default; the resolver stays required.

## OD-273-2: decided (a) by the owner, 2026-12-15: what happens to `dataprism.security.jwt.*`
- **(a), decided: Spring's keys become the only source.** If any `dataprism.security.jwt.*` key is set, startup refuses with a new code, `JWT_SETTINGS_MOVED`, naming the Spring key to use instead. Why: one name for a security setting before the freeze, and 0.9 is the last window for breaking changes. Cost: breaking for every standalone-server operator. The sweep covers the docker and compose files, `server.json` (the MCP registry's environment-variable names), the quickstart, the load test and four doc pages, all listed under Owns with "only under OD-273-2 (a)".
- **(b):** both are accepted. Startup refuses with a new code, `JWT_SETTINGS_CONFLICT`, when both are set and differ. There is no sweep and no break, but two names for one setting are frozen into 1.x.
- **(c):** keep `dataprism.security.jwt.*` as deprecated aliases until 1.0. Not recommended: a deprecation that outlives the freeze is still frozen surface.

## Amendment 1 (owner, 2026-12-16): the starter provides the decoder, and wider Owns
Found in code review at `4f1aebd1`.

**The decoder bean (f-3w7z).** With Spring's JWT keys set and no application decoder, Boot's `OAuth2ResourceServerAutoConfiguration` creates its own, which skips our bounded discovery and our check of the discovered JWKS location. So this task provides the bean, not 276, which builds on it.
- **Where.** `dataPrismJwtDecoder`, in a configuration class nested in `JwtDecoderSupport` (public, because it is in another package; its Javadoc says it is internal), returns `buildJwtDecoder(properties)`. `DataPrismAutoConfiguration` imports it. Nesting it leaves `ArchitectureTest`'s by-name exemption unchanged. Correct the `JwtDecoderSupport` Javadoc and the `pom.xml` comment that say it is not an auto-configured bean.
- **Ordering.** `DataPrismAutoConfiguration` gains `beforeName` with `org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration`. Today ours would also sort first alphabetically; the order must not rest on that.

| Case | Result |
|---|---|
| Servlet application, HTTP transport, `jwk-set-uri` set or unset | our decoder only |
| The application defines a `JwtDecoder` (the standalone server and the integration tests do) | `@ConditionalOnMissingBean`: ours and Boot's are both absent |
| `JwtDecoder` not on the classpath (the dependency is `provided` here) | `@ConditionalOnClass` on the nested class: no decoder, and the context still loads |
| Non-web application, or `dataprism.transport.mode: stdio` | none of ours, by the same two conditions as `dataPrismHttpTransport`; both still refuse startup as today (non-web over HTTP: `MCP_TRANSPORT_UNAVAILABLE`) |
| Missing or invalid JWT settings | `@DependsOn("dataPrismPropertiesValidated")`: the existing codes, before any discovery request |
| Discovery fails | startup refuses `JWT_DISCOVERY_FAILED`, as the server does; Boot's decoder would have waited for the first token |

- **Inventory.** `PrivacyExtensionPoints` gains a `REPLACEABLE`, `Guard.NONE` row. `bean-methods.txt` gains one line and the count in `AutoConfiguredBeanInventoryTest` goes up by one. Each runtime list gains `dataPrismJwtDecoder` if its scenario has no decoder of its own.

**The guard's start-up test (f-bq0p, f-rv9k).** `IdentityResolverGuardLifecycleTest` has no web server, assumes the wrong phase (the real one is 2147481599, `WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE`) and records its event from a bean that is not the guard. A guard moved to phase 2147482000 passed it, yet the real server opened its port before refusing. A real-port test in `data-prism-server` replaces it (AC4).

**Wider Owns.**
- The register (f-ne7k) still showed the retired keys as shipped and three old defaults.
- `KUBERNETES_SERVICE_HOST` (f-whse) is a plain literal with a `not-a-code` row, as `SPRING_PROFILES_ACTIVE` has. Splitting the name hid it from grep.
- The `ScopeBudgetWiring` Javadoc (f-d409) must say that `matchIfMissing` gives every deployment with a defaulted topology its budget, protected ones included.
- `docs/multiple-instances.md` and `ScrubberDescriptorWiringTest` were already changed and are now listed.
- `.env.example` is edited by the owner. No agent reads it, and an agent's AC8 grep excludes it.

## Amendment 2 (owner, 2026-12-16): one architecture exemption, and the non-web row
Found while building amendment 1.
- **`ServerArchitectureTest` (AC12).** `springSecurityRemainsAtTheDistributionEdge` exempts classes by exact name, so the nested decoder configuration fails it. Add one exemption, `io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport$Configuration`, by exact fully qualified name. No pattern, package or prefix, and no other change to the rule.
- **Non-web (AC6).** Amendment 1 said a non-web context starts with no decoder. It cannot start: the defaulted HTTP transport refuses it. The decoder configuration is tested on its own instead.

## Amendment 3 (owner, 2026-12-16): the guard decides by origin, two Spring keys refuse, and three more docs
Found in code review at `1bad2ad5`.
- **The guard (f-pkav).** The instance type was the mark, so a plain decorator added by a `BeanPostProcessor` hid it: two sources started on the defaulted pass-through, the silent join OD-273-3 refuses. The guard now decides by origin. The resolver is the default when the `IdentityResolver` bean that injection selects is the one defined by `IdentityResolverSelection`'s bean method, and `dataprism.identity.resolver` is unset.
  - Check the bean definition's origin, not only the bean name, because an application may define its own resolver under the same name. If the origin cannot be determined, treat the bean as defaulted (fail closed).
  - `EffectiveSettingsReport` uses the same decision, in one shared place. `DefaultedPassThroughIdentityResolver` may stay as the bean's type, but nothing decides by it.
  - Accepted consequence: an application that swaps in its own resolver through a wrapper must declare an `IdentityResolver` bean or set `pass-through` explicitly.
- **Spring keys our decoder does not read (f-52v6).** `spring.security.oauth2.resourceserver.jwt.jws-algorithms` and `.public-key-location` had no effect and nothing said so. `JwtDecoderSupport.buildJwtDecoder` refuses `JWT_SETTINGS_UNSUPPORTED` when either is set, before any discovery request. So it holds for the starter's bean and the standalone server, and not for an application's own decoder. Every copy of the JWT view (`ServerSecurityConfiguration.java:140-160`) carries what the check needs. Supporting the keys is not part of this task.
  - Rejected: supporting them now (security-sensitive scope), and only documenting them.
- **Docs (f-vq1c).** `docs/protect-your-own-api.md`, `server.json` and `README.md` still described the old defaults. They change with the behaviour, in this task. The "PROOF: omitting the property refuses startup" block is no longer true for one source. Replace or remove it; write no transcript that was not really produced.

## Amendment 4 (owner, 2026-12-16): defaults are chosen last, and a supplied cluster needs `embedded`
Found in code review at `4b650c2d` (f-efr5, f-7yd9, f-1d7r) and by the design pass that followed. Two invariants: a default never displaces or ignores something the application supplied, and a default that is wrong for what is present refuses.
- **Load order.** `DataPrismAutoConfiguration` sorted before most extensions, so an extension's `@ConditionalOnMissingBean` resolver, decoder, `ScopeBudget`, `OversightState` and the like were silently dropped.
  - `DataPrismAutoConfiguration` gets `@AutoConfigureOrder(Ordered.LOWEST_PRECEDENCE)` and loses its `beforeName` and the decoder import. `afterName` stays.
  - `JwtDecoderSupport.Configuration` becomes an auto-configuration of its own, listed in `AutoConfiguration.imports`, with the lowest order and the `beforeName` for Boot's `OAuth2ResourceServerAutoConfiguration`. Its name, conditions and `@DependsOn` stay. This replaces the "Ordering" bullet and the import in amendment 1: `beforeName` on the main class pulls the whole class up to Boot's slot.
  - If the nested class does not work as an entry in the imports file, stop and report. Do not rename or move it without a decision.
- **Second-resolver check.** When the resolver is defaulted, the guard also refuses `MISSING_IDENTITY_RESOLVER` if any other `IdentityResolver` bean exists once the singletons are created. Ignore `scopedTarget.` definitions and the default itself.
- **Supplied cluster.** In `validateCluster`, before the early return for `single-node`, a supplied `PrivacyCluster` refuses `CLUSTER_SETTINGS_IGNORED`. The message says the bean has no effect with `single-node`, which is the default, and to set `dataprism.hazelcast.topology: embedded` or remove the bean. Accepted consequence: an application that keeps the bean but sets `single-node`, for example in a development profile, is refused. Rejected: refusing only when the topology is unset.
- **Documented limits, not defects.** An extension that declares `after = DataPrismAutoConfiguration`, or the same lowest order and a later name, can still lose its bean. A decoder sorting after Boot's class loses as it does in plain Boot. A lazy bean typed `Object` is not seen until it is created. A cluster bean in a parent context is not seen.
- **Docs.** Three developer-guide pages still said a resolver is always required.
- **Rejected:** finding dropped beans through the condition report (it is keyed by class or method name, so the type has to be guessed), and documenting an ordering rule only (a wrong identity stays silent).

## Amendment 5 (owner, 2026-12-16): the starter's default is the only resolver, or startup refuses
Found in code review at `5f785b5e` (f-1yrm, f-vtda).
- **The guard.** It asked which resolver injection selects once every singleton exists. That is not always the one the orchestrator was given: a hidden `@Primary` resolver (a bean typed `Object`) created after the orchestrator made the guard stand down, and two sources were joined on the default. The rule is now about presence, and replaces the selection step of amendments 3 and 4:
  - **When it applies:** the property is unset and the bean defined by `IdentityResolverSelection`'s bean method is in the context. Origin is read as amendment 3 says, and an origin that cannot be read counts as ours. The guard never asks which resolver would be selected.
  - **What it then requires:** no other `IdentityResolver` bean exists (`scopedTarget.` definitions ignored), and the existing orchestrator and source-count checks pass. Otherwise it refuses `MISSING_IDENTITY_RESOLVER`.
  - `EffectiveSettingsReport` keeps sharing the one decision.
  - Accepted consequence: a context where the hidden resolver really was the one in use is refused as well. The message says how to fix it.
  - This removes the lookup that f-rth6 is about. Mark that note fixed if so.
- **The diagram.** `extension-points` still said a missing resolver always refuses. Its source, SVG, alt text and README change with the rule. Render with `docs-site/diagrams/render.sh`; a change it makes to any other SVG is not committed.

## Acceptance
- [ ] AC1 Tests are written first and fail on the base commit; the Outcome names them.
- [ ] AC2 `DefaultedSettingsConfigurationTest`: a context with one source, none of the six defaulted keys set, and every still-required key set, starts. The effective values are `DEFAULT`, the OD-273-1 value, `pass-through`, `single-node` and `http`. Setting each key explicitly overrides its default.
- [ ] AC3 For each still-required setting, removing it alone still refuses with its existing code. One parameterised test, one row each:
  - the HMAC key reference;
  - the caller-claim mappings;
  - the security policy;
  - the audit sink;
  - case authorisation (210);
  - the JWT issuer (Spring's `issuer-uri`, `MISSING_JWT_ISSUER`);
  - the JWT audience (Spring's `audiences`, `MISSING_JWT_AUDIENCE`);
  - the writer id, with both `dataprism.audit.writer-id` and `spring.application.name` unset (`MISSING_AUDIT_WRITER`).
  281 maps its mandatory rows to these.
- [ ] AC4 OD-273-3 (a), in `IdentityResolverGuardTest` unless noted. Every row that starts fails on the base commit, where a missing resolver always refuses. Every refusal row is pinned by a mutant below. Each refusal row asserts the message gives the source count and no source name or value.
  - **Refuse with a defaulted resolver, two sources, one row per registration style:**
    - two configured JSON sources, and one configured JSON source plus one Java `@Bean` adapter: in `IdentityResolverGuardStartupTest` (B4 below), with real JSON sources;
    - two adapters registered as 278 will register them, in both styles: a `RootBeanDefinition` with a `DataSourceAdapter<Record>` target type and an instance supplier, and a `FactoryBean` with `OBJECT_TYPE_ATTRIBUTE` (278 repeats this with the real annotation);
    - a `FactoryBean<Object>` whose `getObjectType()` returns the adapter class once constructed, plus one `@Bean` adapter;
    - a `@Bean` method declared to return `Object` that returns an adapter, plus one `@Bean` adapter;
    - a bean registered with an instance supplier and no target type, plus one `@Bean` adapter;
    - a singleton registered with `registerSingleton` from a `BeanFactoryPostProcessor`, after the configuration classes are processed, plus one `@Bean` adapter.
  - **Unrelated factory beans:** one adapter plus three unrelated untyped `FactoryBean`s (stand-ins for Spring Data repositories or Feign clients, whose `getObjectType()` returns a non-adapter type) starts with pass-through.
  - **Scoped proxies:** a scoped-proxy adapter (`ScopedProxyMode.TARGET_CLASS`, in a scope active at startup such as Spring's `SimpleThreadScope`) plus one other adapter refuses, and the message gives the count as 2, not 3. One scoped-proxy adapter alone starts.
  - **Explicit opt-in:** two sources with `dataprism.identity.resolver: pass-through` start, and the resolver is a plain `PassThroughIdentityResolver`.
  - **Lazy initialisation:** `spring.main.lazy-initialization=true` with two sources and a defaulted resolver still refuses.
  - **Application resolver:** an application `IdentityResolver` bean with two sources starts, and it is the only resolver. The same holds when that bean is an AOP proxy (`ProxyFactory`).
  - **Proxied default:** a defaulted resolver wrapped in an AOP proxy by a `BeanPostProcessor`, with two sources, still refuses.
  - **Decorated default (amendment 3):** a `BeanPostProcessor` that wraps every `IdentityResolver` in a plain decorator (no Spring proxy), with two sources and the property unset, refuses. With one source it starts, and the startup report still lists the defaulted resolver. With two sources and an explicit `pass-through`, or with two sources and an application resolver, the same decorator starts.
  - **Extension loaded late (amendment 4):** an extension auto-configuration that declares an `IdentityResolver` with `@ConditionalOnMissingBean` and no ordering, in classes named so that they sort as `org.acme...` and `uk.co...`, with Boot's real `OAuth2ResourceServerAutoConfiguration` loaded. With one source and the property unset, the extension's resolver is the only one, and the orchestrator uses it. The order comes from the real sorter, not from argument order.
  - **Invisible resolver (amendment 4):** one source, the property unset, and an application `@Bean` method declared to return `Object` that returns an `IdentityResolver`, refuses `MISSING_IDENTITY_RESOLVER`. The message says a second resolver exists beside the default and how to fix it.
  - **Hidden primary resolver (amendment 5):** two sources, the property unset, a bean that injects `ContextOrchestrator` declared first, then an `@Bean @Primary` method declared to return `Object` that returns an `IdentityResolver`, refuses `MISSING_IDENTITY_RESOLVER`. The same with one source refuses too, and so does the case where the hidden bean is created first and really is the one used.
  - **One source:** one source with no resolver set starts, using the defaulted pass-through. This holds for one Java adapter alone, and for one configured JSON source alone (in `IdentityResolverGuardStartupTest`).
  - **Parent and child:** a parent context holding one adapter and a child context holding one adapter plus the auto-configuration refuses, because the child's orchestrator serves both. The same child with no adapter in the parent starts.
  - **Custom orchestrator (B1):** an application `ContextOrchestrator` that is not a `DefaultContextOrchestrator`, with a defaulted resolver and one source, refuses. The message names the custom-orchestrator condition, not a count. The same with `dataprism.identity.resolver: pass-through` set explicitly starts. The same with an application `IdentityResolver` starts. A custom orchestrator wrapped in an AOP proxy still refuses with a defaulted resolver.
  - **Orchestrator count (B2):**
    - zero `ContextOrchestrator` beans (the auto-configured one excluded and none supplied), with a defaulted resolver, refuses;
    - two `DefaultContextOrchestrator` beans (the framework's, and one more the application builds with three adapters), with a defaulted resolver and one adapter in the framework's, refuses, because the maximum is 3;
    - a `@Primary` `DefaultContextOrchestrator` serving one adapter plus another `DefaultContextOrchestrator` serving one adapter starts;
    - a `@Primary` `DefaultContextOrchestrator` serving one adapter plus a custom orchestrator refuses, by B1.
  - **Before the web server starts (B4, amendment 1):** `IdentityResolverGuardStartupTest` in `data-prism-server` starts the real server on a real port with a defaulted resolver. Its JSON sources are registered by the real `ConfiguredJsonSourcesInitializer`.
    - One JSON source starts, and the port accepts a connection.
    - Two JSON sources refuse `MISSING_IDENTITY_RESOLVER`, and so does one JSON source plus one adapter bean. The message gives the count 2.
    - In each refusing row no `ServletWebServerInitializedEvent` is recorded. The test also holds the configured port open itself, and the failure is still `MISSING_IDENTITY_RESOLVER`, not a port in use.
    - Mutants killed, each recorded in the Outcome: the guard's check moved to a `SmartLifecycle` at phase 2147482000, and to an `ApplicationReadyEvent` listener.
  - **Agreement:** across every row in `IdentityResolverGuardTest`, the guard's count equals the number of adapters the orchestrator serves. `DefaultContextOrchestratorSourceCountTest` pins `sourceCount()`, and the guard test compares it with each framework orchestrator from `getBeansOfType(ContextOrchestrator.class, true, true)`.
  - **Mutants killed:**
    - removing `matchIfMissing`;
    - treating an explicit `pass-through` as defaulted (the opt-in row);
    - removing `@Lazy(false)` (the lazy row);
    - counting `>= 1` instead of `>= 2`;
    - counting bean definitions instead of what the orchestrator serves (the `@Bean`-returning-`Object` and late-singleton rows);
    - counting `scopedTarget.` definitions (the scoped row);
    - deciding by the resolver's instance type instead of the bean's origin (the decorated-default row, amendment 3);
    - counting a custom orchestrator through any list instead of refusing (the B1 rows);
    - removing `final` from `sourceCount()` or from `DefaultContextOrchestrator`, or computing the count lazily from a mutable list: `DefaultContextOrchestratorSourceCountTest` asserts by reflection that the class, the method and the backing field are `final`, and that the count does not change after the caller mutates the list it passed in;
    - using `getBean` (a single orchestrator) instead of `getBeansOfType`, or the first count instead of the maximum (the B2 rows);
    - treating zero orchestrators as zero sources (the B2 zero row);
    - removing the lowest order from `DataPrismAutoConfiguration`, and putting `beforeName` back on it (the extension rows);
    - removing the guard's second-resolver check (the invisible-resolver row);
    - deciding by the resolver that injection selects instead of by whether the default is defined (the hidden-primary row).
- [ ] AC5 Topology (coordinator decision 2026-10-24):
  - With no `dataprism.hazelcast` setting, the context starts single-node, and the startup report shows `dataprism.hazelcast.topology=single-node (default)` once.
  - One row per setting family, each with the topology unset and again with an explicit `single-node`, refuses `CLUSTER_SETTINGS_IGNORED` naming that property: `join.mode`, `join.members`, `member.interface`, `cluster-name`, the cluster key, the name key, `trusted-network` (284), `approval-minimum-members`, `lock-timeout` and `approval-sweep-interval`.
  - `dataprism.reidentification.enabled: true` with the topology unset refuses as today.
  - Each of those settings with an explicit `embedded` topology passes this check.
  - Supplied cluster (amendment 4): an application `PrivacyCluster` bean refuses `CLUSTER_SETTINGS_IGNORED` with the topology unset, with an explicit `single-node`, and when the bean has the framework's default bean name. With `embedded` it starts as today. Mutants killed: removing the check; limiting it to one of the two topology cases; deciding ownership by bean name.
  - Shared state (amendment 4): with the topology unset, a late extension's conditional `ScopeBudget` and `OversightState` are the only ones. Mutant killed: removing the lowest order.
  - The WARN: logged once with the topology unset and `KUBERNETES_SERVICE_HOST=10.0.0.1` in the environment (set through the context runner's properties); absent with an explicit `single-node`; absent with `KUBERNETES_SERVICE_HOST` set explicitly to an empty value through the runner's properties, which overrides any real value, so CI running inside a pod cannot break the row; absent with a blank value (`" "`). A captured-log test pins every row. Mutant killed: firing on any non-null value instead of a non-blank one. Mutant killed: reading the variable with `System.getenv`, which the runner-property row catches, because the test process has no such variable.
  - `git grep -n MISSING_CLUSTER_TOPOLOGY` outside `docs/plan/`, `CHANGELOG.md` and `docs/migration-*.md` returns nothing.
- [ ] AC6 `SpringDerivedSettingsTest` (amendment 1), in a servlet context that loads Boot's real `OAuth2ResourceServerAutoConfiguration` with ours. Except in the back-off case, the test supplies no decoder bean, and it sets the JWT values only through Spring's `issuer-uri`, `jwk-set-uri` and `audiences`.
  - With `jwk-set-uri` set, and again with it unset (issuer discovery), the context has one `JwtDecoder`, named `dataPrismJwtDecoder`. It accepts a token signed by the fixture key with a listed audience, and rejects one with an unlisted audience and one from another issuer.
  - If startup refuses plain HTTP on localhost, the fixture issuer is a local HTTPS server. Its certificate is generated when the test runs, and the JVM's default TLS trust is restored afterwards. No key or certificate is committed, and no check is relaxed.
  - In discovery mode, a metadata document whose `jwks_uri` is plain HTTP refuses `JWT_DISCOVERY_FAILED`. This shows whose decoder it is.
  - Back-off: with an application `JwtDecoder` bean, that bean is the only decoder. The same holds for an unordered `org.acme...` extension auto-configuration that declares one with `@ConditionalOnMissingBean` (amendment 4). Mutant killed: removing the decoder's lowest order.
  - With `JwtDecoder` hidden by a `FilteredClassLoader`, there is no `dataPrismJwtDecoder` and the context starts.
  - Non-web (amendment 2): `JwtDecoderSupport.Configuration` loaded on its own in a non-web context, with valid JWT settings, starts and creates no `dataPrismJwtDecoder`. The same class on its own in a servlet context creates it, so the row cannot pass for another reason. The full auto-configuration still refuses `MCP_TRANSPORT_UNAVAILABLE` there, as `DataPrismAutoConfigurationTest` pins.
  - A missing `issuer-uri` and missing `audiences` refuse with their existing codes. A plain-HTTP non-local `issuer-uri` refuses `INVALID_JWT_LOCATION`.
  - Unsupported Spring keys (amendment 3): `jws-algorithms` set, and separately `public-key-location` set, each refuse `JWT_SETTINGS_UNSUPPORTED`. The message names the Spring key and no configured value, and no discovery request is made first. One row uses the indexed form (`jws-algorithms[0]`). With an application `JwtDecoder` that does not come from `JwtDecoderSupport`, the same keys start. A test in `data-prism-server` shows that the standalone server refuses too.
  - The `beforeName` on the decoder's own auto-configuration (amendment 4) equals Boot's class name, read from the class. This is asserted directly, because the alphabetical order hides its removal.
- [ ] AC7 `spring.application.name: library-loans` with no `dataprism.audit.writer-id` gives writer id `library-loans`. An explicit `writer-id` wins. Neither set refuses `MISSING_AUDIT_WRITER`. `spring.application.name: a/b` refuses `INVALID_AUDIT_WRITER`.
- [ ] AC8 OD-273-2 is implemented as decided. Under (a): any `dataprism.security.jwt.*` key refuses `JWT_SETTINGS_MOVED`, and the message names the Spring key and no configured value; `frozen-property-names.txt` loses the removed names; the register (its four property rows marked `removed`) and `freeze/codes.txt` change with the code; `git grep -n 'dataprism.security.jwt\|DATAPRISM_SECURITY_JWT'` outside `docs/plan/`, `CHANGELOG.md` and `.env.example` (the owner checks that one) returns only the refusal check itself, its tests and the sentence in `docs/configuration.md` that documents the refusal (corrected 2026-12-15: the check has to name the keys it refuses).
- [ ] AC9 The startup report is logged once, at INFO, and lists every defaulted and derived property with its origin. A test captures it. A test with a sentinel value in the HMAC key environment variable shows that the sentinel never appears in the log.
- [ ] AC10 `docs/configuration.md` gives each defaulted key its default in the `Default` column and states each derivation, in a new section "Defaults and derived settings" that lists exactly what the startup report lists. `ConfigurationMetadataDocumentedTest` passes.
  Amendment 3: `docs/protect-your-own-api.md`, `server.json` and `README.md` agree with `docs/configuration.md` on every setting this task defaults or derives, and no passage says a defaulted setting is required or that one source without a resolver refuses. `JWT_SETTINGS_UNSUPPORTED` is in the code table of `docs/configuration.md`, the contract register and `freeze/codes.txt`. Amendment 4: the three developer-guide pages agree too, the extension-points diagram, its alt text and its README included (amendment 5), and the load-order rule with its limits is in `custom-identity-resolver.md` and `docs/configuration.md`.
- [ ] AC11 The standalone server's no-configuration refusal still names a `MISSING_*` code, so `.github/workflows/publish-image.yml:167-190` needs no change. Shown by `ServerStartupTest` or `ConfigurationRefusalMessageIT`.
- [ ] AC12 Every existing test passes, with only configuration arguments changed in the owned test files. The exceptions are `JwtDecoderSupportTest`, `PrivacyExtensionPointsTest`, the bean count in `AutoConfiguredBeanInventoryTest`, the replaced `IdentityResolverGuardLifecycleTest`, the repairs of findings f-5zxx and f-r7wg, one by-name exemption in `ServerArchitectureTest` (amendment 2), and the second root and extra auto-configuration class that amendment 4 needs in the bean sweeps and runners. No existing coverage is lost.
- [ ] AC13 `./mvnw -B -pl data-prism-spring-boot-autoconfigure,data-prism-server,data-prism-integration-tests -am verify` passes, then `./mvnw -B verify`.
- [ ] AC14 The Outcome lists, for 281's migration notes and CHANGELOG, each new default, each derivation, OD-273-2's outcome, the retired `MISSING_CLUSTER_TOPOLOGY` code, the new topology rule, the custom-orchestrator rule of OD-273-3 (B1), the auto-configured decoder with its back-off and its startup refusal when discovery fails (amendment 1), the new code `JWT_SETTINGS_UNSUPPORTED` and what it refuses (amendment 3), the starter's new load order and its limits and the refusal of a supplied `PrivacyCluster` without `embedded` (amendment 4, breaking), and the new public API `DefaultContextOrchestrator.sourceCount()` (`@since 0.9`).
- [ ] AC15 The Outcome notes, under "Public API added in 0.9", that `sourceCount()` is `final` on a `final` class, backed by a `private final` field, and why (G3: a subclass must not be able to under-report the sources the guard counts).
- [ ] AC16 API freeze note (B3). No 0.9 brief owns a freeze list. 260 (0.8) owns `data-prism-architecture/src/test/resources/freeze/**`, and its `spi-signatures.txt` pins `core.spi`, `validation`, `security` and the `audit` contract, not `orchestration`. So `sourceCount()` is recorded in this Outcome under "Public API added in 0.9", carried by 281 into the CHANGELOG and the migration page, and is part of the 0.9.0 freeze review. It stays on `DefaultContextOrchestrator` only. `ContextOrchestrator` gains no method, because B1 refuses custom orchestrators instead of asking them for a count.

## Out of scope
- `dataprism.metrics.sink` and the `PrivacyMetrics` bean, and the `SecurityFilterChain` (276).
- The failure analyser's rendering, the example value and the doc link (279).
- Splitting the Required column of `docs/configuration.md` (281).
- Any default for the HMAC key, caller claims, security policy, audit sink or case authorisation. The spec forbids one.
- A local or development mode. The owner rejected one.

## Outcome

Landed 2026-12-16 as PR #288 (merge `7ed0984d`), verified at `b1c8dad7`. A starter user now sets only the security decisions: the six low-stakes settings default, the JWT settings and the audit writer id come from Spring's own keys, and every defaulted or derived value is printed once at startup. The record of what each round added is in rig notes n-02dr, n-fcws, n-3a8c, n-b8vs, n-8f8n, n-b45k, n-m8r7 and n-8qcm; the authoritative round-1 Outcome is n-02dr.

Defaults: `dataprism.privacy.profile=DEFAULT`; `privacy.scope-lifetime=PT8H`; `identity.resolver` unset gives pass-through while exactly one source is served; `hazelcast.topology=single-node`; `transport.mode=http` (reported only). Derivations: `spring.security.oauth2.resourceserver.jwt.issuer-uri`, `jwk-set-uri` and `audiences` give the trusted issuer, key source and audiences; `dataprism.audit.writer-id` comes from `spring.application.name`.

Breaking: any `dataprism.security.jwt.*` key (environment forms included) refuses `JWT_SETTINGS_MOVED`, naming the Spring key and no value. `MISSING_CLUSTER_TOPOLOGY` is retired. `JWT_SETTINGS_UNSUPPORTED` refuses `jws-algorithms` and `public-key-location`. Any cluster-only setting without `embedded` refuses `CLUSTER_SETTINGS_IGNORED`, and so does a supplied `PrivacyCluster`. With the resolver defaulted, two or more sources, or another `IdentityResolver` bean, or a custom orchestrator, refuse `MISSING_IDENTITY_RESOLVER`. The starter's auto-configuration now loads last, so an extension's `@ConditionalOnMissingBean` bean wins; the JWT decoder is its own auto-configuration, ordered before Boot's.

Public API added in 0.9: `DefaultContextOrchestrator.sourceCount()` (`@since 0.9`), a `final` method on a `final` class backed by a `private final int`, so no subclass can under-report the sources the guard counts (G3). Carry into 281's CHANGELOG, migration page and the 0.9.0 freeze review.

Five amendments were made in the task. The round cap was passed three times with the owner's approval. Open follow-ups are in `PLAN.md` under "273 follow-ups".
