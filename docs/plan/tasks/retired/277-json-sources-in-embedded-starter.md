# 277 — Make configured JSON sources work in an application that embeds the starter

**Repo:** `.`
**Release:** 0.9.0 (changes the starter's published dependencies; must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 273 has merged
**Depends on:** 273 (whose configuration sweep owns the existing `data-prism-integration-tests` files, and whose JWT and default changes this task's new tests must use), 249, 246 and 247 (0.8: the last editors of `ConfiguredJsonSourcesAutoConfiguration` and `ConfiguredJsonSourcesInitializer`), 271 (PR #161: 249 depends on it). If the owner chooses to merge modules or make the starter pom-only (PLAN.md, "merge small modules"), and that brief lands in 0.8, this task depends on it too: both edit `data-prism-spring-boot-starter/pom.xml`.
**Wave:** 16 (0.9 starter onboarding; filed 2026-10-23 from `docs/plan/specs/2026-10-23-starter-onboarding.md`)
**Decisions:** OD-277-1 was decided (a) by the owner, 2026-12-15 (below). "The configured JSON source mode must work inside the embedded starter as well as in the standalone server" is an owner decision already made in the spec, section 2. Four more owner decisions, of 2026-12-17, are below: the location works from `application.yaml`, OD-277-1 (a) overrides two documents, a known residual that 323 closes, and Java-first sources keep the application's own engine.
**Owns:**
- data-prism-spring-boot-starter/pom.xml *(as OD-277-1 decides)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesAutoConfiguration.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesInitializer.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesConfig.java
- data-prism-connectors-rest/src/main/resources/META-INF/spring.factories
- data-prism-connectors-rest/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesAutoConfigurationTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonJavaFirstEngineTest.java *(only as the f-zmek decision requires)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/embedded/** *(new)*
- data-prism-integration-tests/src/test/resources/embedded/** *(new)*
- data-prism-integration-tests/pom.xml *(the `data-prism-connectors-rest` dependency's scope only, if OD-277-1 makes it redundant)*
- data-prism-connectors-rest/pom.xml *(the published `<description>` only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/DataPrismProperties.java *(the `json-sources` field, getter and setter only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/JsonSourcesProperties.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/JsonSourcesPropertiesTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/resources/io/github/aindriub/dataprism/spring/boot/frozen-property-names.txt *(insertions only: the `dataprism.json-sources` lines)*
- data-prism-spring-boot-autoconfigure/src/test/resources/configuration-metadata-gaps.txt *(remove the `dataprism.json-sources.config-location` line only)*
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/JsonSourcesYamlLocationTest.java *(new)*

## Goal
A developer who embeds the starter should be able to describe an API in a `json-sources:` YAML file and have it served, with the same result as in the standalone server, both alone and alongside Java-first adapters. Prove both cases through the real MCP HTTP transport, fix the wiring where they fail, and decide whether the starter brings the connector with it.

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, section 2, first bullet; section 5 (no new published artifacts).
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesAutoConfiguration.java:50-90 (class Javadoc): adapters are registered by `ConfiguredJsonSourcesInitializer`, an `ApplicationContextInitializer`, so that `@ConditionalOnBean(DataSourceAdapter.class)` sees them. This auto-configuration replaces the base `ContextOrchestrator` through `@AutoConfigureBefore` and `@ConditionalOnMissingBean`. Check that both hold in an embedded application with its own `@SpringBootApplication`, its own beans and a Java adapter.
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/ConfiguredJsonNestedHttpTest.java: the existing proof over the real transport (system-property `config-location`, in-process JWT key, an explicit `SSLContext` for the MCP client). Copy its harness shape. Do not edit it; 273 and 275 own it.
- docs/configuration.md:709-722 says the JSON mode is "never part of the base standalone server distribution" and is opted into with `-Dloader.path`. That stays true for the server under every option below. 281 rewrites the section for the starter case from this task's Outcome.
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ConfiguredJsonSourcesPackagingIT.java: the server's `-Dloader.path` opt-in, which must keep working unchanged.
- Fixture values are invented. Repository rule 3.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.
- From the 2026-10-27 re-plan of 210 (owner decision 2; the client-allowlist part reverses the 2026-10-24 decision): from 0.8 a context with the starter refuses to start unless case authorisation and the client allowlist are each decided. That means a `CaseAuthorizer` bean or `dataprism.security-policy.case-authorisation: token-trusted` (else `MISSING_CASE_AUTHORIZER`), and a `ClientAllowlist` bean, `dataprism.security-policy.allowed-clients`, or `dataprism.security-policy.client-allowlist: unrestricted` (else `MISSING_CLIENT_ALLOWLIST`). Every context this task starts, test or example, decides both, with a comment that a real deployment supplies the beans or a list of clients.

## OD-277-1: decided (a) by the owner, 2026-12-15: does the starter bring `data-prism-connectors-rest`?
- **(a), decided:** `data-prism-spring-boot-starter` depends on `data-prism-connectors-rest`. The connector stays inert unless `dataprism.json-sources.config-location` is set, as it is today. One dependency gives both the YAML route and 278's `@DataPrismSource`, which also lives in the connector. No new artifact is published. The standalone server keeps its `-Dloader.path` opt-in.
  - Cost: every starter user gets the connector jar on the classpath, and its auto-configuration is evaluated.
  - This is compatible with every module-merge option at PLAN.md:62, including a pom-only starter.
- **(b):** the developer adds `data-prism-connectors-rest` explicitly. The starter stays as it is, the getting-started guide carries a second dependency, and 278's annotation needs the same second dependency.

## Owner decision, 2026-12-17 (finding f-gyww): the location works from `application.yaml`
`dataprism.json-sources.config-location` works from the application's own `application.yaml`, as one value and as a list, in an embedded application and in the standalone server. Today `DataPrismProperties` (:11) binds with `ignoreUnknownFields = false` and has no `json-sources` field, so the documented YAML form (`docs/configuration.md:1129-1150`) refuses startup. Spring's strict check skips system properties and environment variables, which is why the system-property tests pass.
- Declare the property: a new `JsonSourcesProperties` with one `List<String>` `configLocation`, empty by default, as a nested property of `DataPrismProperties`. Do not relax `ignoreUnknownFields`. An unknown key under `dataprism.json-sources` still refuses.
- A single value is never split at commas. Spring splits a string bound to a `List` unless the field carries `@Delimiter(Delimiter.NONE)`, so annotate the field. `ConfiguredJsonSourcesInitializer.locations` already binds that way and stays the only code that loads the files, because it runs before `DataPrismProperties` is bound. The connector and the auto-configuration module still do not depend on each other.
- `PropertyNamesFrozenTest` pins the new names. `ConfigurationMetadataDocumentedTest` needs field Javadoc as the description, and fails on the gaps line once the key is in the metadata. Neither test changes, and neither does `docs/configuration.md`, which already documents the key.
- Behaviour change to state in the Outcome: a `config-location` that nothing serves used to refuse as an unknown key. Now it binds. See the residual below.

## Owner decision, 2026-12-17 (finding f-at8w): known residual, closed by 323
Accepted in this task: `dataprism.json-sources.config-location` can be set and its sources silently not served, when another source lets the application start. It happens in two cases:
- the connector is not on the classpath, so nothing reads the property;
- the property enters the environment after `ConfiguredJsonSourcesInitializer` has run, for example through `@PropertySource`, so no adapter is registered.

Task 323 (`323-refuse-unserved-json-sources.md`) adds one startup refusal for both, and must land before the 0.9.0 freeze. Do not add a refusal here. The Outcome states the residual and names 323.

## Owner decision, 2026-12-17 (finding f-zmek): Java-first sources keep the application's own engine
Setting `config-location` must not change how a Java-first source is scrubbed. Today `ConfiguredJsonSourcesAutoConfiguration.javaFirst` builds a new `JsonTreeScrubbingEngine` from the injected resolver, so an application's own engine bean is dropped, and a record that engine refuses is answered verbatim.
- When the context has a `JsonTreeScrubbingEngine` bean, Java-first records go through that bean itself, not a copy rebuilt from its resolver, with or without `dataprism.privacy.descriptor-file`.
- Two engine beans with no primary refuse startup. Without the file Spring's own ambiguity failure is enough: add no new code. With the file, `MODEL_DESCRIPTOR_RESOLVER_REPLACED` stays as today.
- With no engine bean (the connector without the starter) the engine is built from the injected resolver, as today; with the file set that still refuses.
- This overrides task 249's rule for the case without the file, which `ConfiguredJsonJavaFirstEngineTest.blankIsUnset` pins. That test changes to the new rule; the other tests in the class pass unchanged unless they assert a rebuilt instance, and the Outcome lists any that do.
- The same rule covers finding f-4t94 (orchestrator, applying this decision, 2026-12-17): `configuredJsonSourcesContextOrchestrator` uses the context's `ParameterFingerprinter` bean when there is one, and builds one from the `SecretKeyProvider` only without it (the connector without the starter). Otherwise setting `config-location` changes the key behind the audit record's parameter fingerprints.

## Owner decision, 2026-12-17 (finding f-qzvt): OD-277-1 (a) overrides two documents
OD-277-1 (a) overrides `docs/architecture.md:30-50` (the starter may depend only on `spring-boot-autoconfigure`) and `docs/design-review.md:205` (nothing depends on `connectors-rest`). This task corrects the published description in `data-prism-connectors-rest/pom.xml`. The scribe changes the two documents, with the text below.

## For the scribe at record time
This task edits none of these files. Apply the changes when it is recorded.
- `docs/architecture.md:50`, replace the row with:
  `| `spring-boot-starter` | `spring-boot-autoconfigure`, `connectors-rest` | Dependency-only embedded integration entry point. It brings `connectors-rest` so that one dependency also serves configured JSON sources (OD-277-1 (a)); the connector is inert until `dataprism.json-sources.config-location` is set |`
- `docs/architecture.md:107-109`, replace "the separately published `connectors-rest` artefact, opted into via `-Dloader.path`, no Java required" with "the separately published `connectors-rest` artefact, which the starter brings and the standalone server opts into via `-Dloader.path`, no Java required". 275 changes the grammar text later in the same paragraph.
- `docs/design-review.md:205`, replace "(implements DataSourceAdapter; nothing depends on it)" with "(implements DataSourceAdapter; only spring-boot-starter depends on it, OD-277-1 (a))".
- `docs/design-review.md:208`, replace "(dependency-only embedded entry point)" with "(dependency-only embedded entry point; brings connectors-rest)".
- `docs/plan/DECISIONS.md`, row OD-277-1: add "Overrides `docs/architecture.md:30-50` and `docs/design-review.md:205` (owner, 2026-12-17)."
- `docs/plan/design/contract-register.md` (275 owns it while both tasks run, so 277 must not edit it):
  - The `dataprism.json-sources.config-location` row (:949): Source becomes `FZ:93`, or the key's actual line in `frozen-property-names.txt`; Type becomes `List<String>`; Default becomes `[]`.
  - The introduction to 6.1 (:851): drop "plus the one key bound outside it", and recount the leaf keys from the file.
  - The `FZ:` line cites after the new lines move by two. Many were already out of date before this task.

## Acceptance
- [ ] Tests are written first and fail on the base commit where the wiring is broken; the Outcome names them, and says which cases already passed before any change.
- [ ] YAML only: an application under `example/embedded/` with the starter (and, under OD-277-1 (b), the connector), one `json-sources:` source, `dataprism.json-sources.config-location` set and no Java adapter starts. It answers `get_entity_context` over the real MCP HTTP transport with the configured source's scrubbed values. No raw fixture value appears in the response or the captured log.
- [ ] YAML single value: the embedded application starts with `dataprism.json-sources.config-location: <location>` in its own YAML configuration file and no system property for it, and answers `get_entity_context` from the configured source over the real MCP HTTP transport.
- [ ] YAML list: with two locations listed in that file, the embedded application serves the sources of both files.
- [ ] Standalone server: `DataPrismServerApplication`, with the connector on the classpath and the property in a YAML configuration file, starts with the configured sources registered, for a single value and for a list.
- [ ] Comma: a single YAML value whose path contains a comma loads as one location, shown by the source it declares being served. The bound `DataPrismProperties` value also holds exactly one entry, equal to the configured text.
- [ ] Unknown sibling: an unknown key under `dataprism.json-sources` in a YAML file refuses startup and the failure names the key, both alone and beside a valid `config-location`. `DataPrismProperties` keeps `ignoreUnknownFields = false`.
- [ ] System property: the same location given as a system property still starts the embedded application and the server.
- [ ] `frozen-property-names.txt` gains only the `dataprism.json-sources` group and `config-location` lines, `configuration-metadata-gaps.txt` loses only its `config-location` line, and `PropertyNamesFrozenTest` and `ConfigurationMetadataDocumentedTest` pass unmodified.
- [ ] The `<description>` in `data-prism-connectors-rest/pom.xml` says that the starter brings the connector, that it is inert until `dataprism.json-sources.config-location` is set, and that the standalone server opts in with `-Dloader.path`. Nothing else in that pom changes.
- [ ] Mixed: the same application plus one Java-first adapter answers from both sources, with per-source statuses, and neither source's result is merged into the other's.
- [ ] Own engine: in an embedded application with a Java-first adapter and its own `JsonTreeScrubbingEngine` bean that refuses the record, the call over the real MCP HTTP transport gives the same refusal with `config-location` set as with it unset. The test fails on the code before this decision. A configured JSON source in the same application is still scrubbed by its catalogue.
- [ ] Own engine, what is asserted (f-8t5w): the test asserts the refusal itself, `MODEL_NOT_EXPOSED` with `config-location` unset and status `REFUSED` for the Java-first source with it set, so an adapter that merely fails does not satisfy it.
- [ ] Own fingerprinter: in an embedded application with a Java-first adapter and its own `ParameterFingerprinter` bean over a separate key, the same call writes the same parameter fingerprint to the audit record with `config-location` set as with it unset. The test fails on the code before this change.
- [ ] Inert: with the connector on the classpath and `config-location` unset, no bean of a `connectors.rest` type exists apart from auto-configuration classes, and the context's other bean names equal those of the same application without the connector. Compared in a test.
- [ ] Under OD-277-1 (a): the starter's published pom gains exactly one dependency, `data-prism-connectors-rest`, and `./mvnw -B -Prelease -DskipTests -Dgpg.skip package` stages no new artifact. The Outcome shows the staged list before and after.
- [ ] The standalone server's `ConfiguredJsonSourcesPackagingIT` and `ConfiguredJsonReidentificationEndToEndTest` pass unmodified.
- [ ] Every existing test in `data-prism-connectors-rest` passes. `ConfiguredJsonSourcesAutoConfigurationTest` changes only by added cases.
- [ ] `./mvnw -B -pl data-prism-spring-boot-autoconfigure,data-prism-connectors-rest,data-prism-spring-boot-starter,data-prism-integration-tests,data-prism-server -am verify` passes, then `./mvnw -B verify`.
- [ ] The Outcome lists, for 281: the embedded-mode text for `docs/configuration.md:709-722`, and the CHANGELOG entries for the starter's new dependency (OD-277-1 (a)) and for `config-location` working from `application.yaml`.

## Out of scope
- The `json-sources:` grammar (275) and `@DataPrismSource` (278).
- `docs/configuration.md`, the getting-started guide and the examples (281, 282, 280).
- The server's packaging and `-Dloader.path` opt-in.
- `docs/architecture.md`, `docs/design-review.md`, `docs/plan/DECISIONS.md` and the contract register (the scribe, as listed above).
- The refusal when `config-location` is set but its sources are not served (323).
- Merging modules or making the starter pom-only. That is the separate pending owner decision at PLAN.md:62.

## Outcome

Landed 2026-12-17 as PR #292 (merge `3344603213539a09abac4a2d2f4d74453dc61439`), verified at `064476dd319d0914caf726f00f1e4e81cda870ea`. rig records at that sha: code-review clean, acceptance pass, test pass (e-k9xt; the first test run e-tzd8 failed and is superseded, see the flake entry in `known-flakes.md`), and a pr-review `changes` for f-6fdq, which the owner settled (n-1eff). Notes: n-j715, n-jkgy, n-97hc, n-yjmc, n-psy2, n-ndmz, n-mpv2, and the red-on-base runs in n-n7d1 and n-gar1.

`data-prism-spring-boot-starter` now depends on `data-prism-connectors-rest` (OD-277-1 (a)); the connector is inert until `dataprism.json-sources.config-location` is set. The property binds from `application.yaml`, as one value or a list, through a new `JsonSourcesProperties` under `DataPrismProperties`; a single value is never split at commas, and an unknown key under `dataprism.json-sources` still refuses. In an embedded application, YAML-only and mixed (beside Java-first adapters) cases are served over the real MCP HTTP transport. The connector's `RestClient` and string set are not autowire candidates, so they no longer collide with the application's own beans. Java-first sources keep the application's own `JsonTreeScrubbingEngine` bean when `config-location` is set (f-zmek), and the audit record keeps the context's own `ParameterFingerprinter` bean (f-4t94, applied by the orchestrator). The staged `-Prelease` jar list is identical before and after: 45 jars, no new artifact (n-n7d1, run offline, so no SBOM was produced in either run).

Red on base `50d4b221`: 15 tests, 10 fail and 5 pass (n-gar1, which corrects n-n7d1). The failing ones are `EmbeddedJsonSourcesHttpTest` 7 of 11 and `JsonSourcesYamlLocationTest` 3 of 3. The five that already passed are `yamlOnlyServesTheConfiguredSource`, `mixedServesBothSources`, `unknownSiblingAloneRefuses`, `unknownSiblingRefuses` and `EmbeddedConnectorInertTest.unsetLocationLeavesTheContextUnchanged`.

Residual f-at8w, accepted by the owner on 2026-12-17 (n-4hw7) and confirmed again at the PR #292 review as f-6fdq (n-1eff): `config-location` can be set and its sources silently not served, when the connector is absent or when the property enters the environment after `ConfiguredJsonSourcesInitializer` has run (for example through `@PropertySource`), and another source lets the application start. Task 323 (`docs/plan/tasks/323-refuse-unserved-json-sources.md`) closes it with one startup refusal and must land before the 0.9.0 freeze. Behaviour change in the meantime: with the connector absent, a YAML `config-location` now binds and nothing reads it, where it used to refuse as an unknown key.

Text for 281: n-tsyc (the `docs/configuration.md` paragraph and three CHANGELOG entries), with the wording fix in n-q8fw (part (1): "Until the property is set the module is inert: it registers no source, HTTP client or orchestrator"). The `@PropertySource` sentence in n-tsyc changes to a refusal once 323 lands.

Open follow-ups: f-6hef, f-d5ch, f-13sk, f-q3nz. Also the stdio test hang noted in n-8v7d (see `known-flakes.md`).
