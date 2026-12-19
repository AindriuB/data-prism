# 323 — Refuse startup when configured JSON sources are set but not served

**Repo:** `.`
**Release:** 0.9.0 (closes the residual accepted in 277; must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 275, 276, 277 and 278 have merged
**Depends on:** 275 (both edit `freeze/codes.txt` and the contract register), 277 (declares the property and owns `ConfiguredJsonSourcesInitializer` and the embedded test harness), 276 (both edit `PrivacyExtensionPoints.java`, the bean inventories, `freeze/codes.txt`, the register and `docs/configuration.md`), 278 (both edit `freeze/codes.txt` and the register)
**Wave:** 18b (0.9 starter onboarding; after 278 and before 279, so no later wave is renumbered; filed 2026-12-17)
**Decisions:** that startup refuses in both cases is an owner decision, 2026-12-17 (finding f-at8w on 277). The code's name and the place of the check are the planner's, below.
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/Preflights.java *(the new preflight only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/PrivacyExtensionPoints.java *(insertions only: the new bean's row)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/JsonSourcesProperties.java *(the Javadoc sentence about the connector only)*
- data-prism-spring-boot-autoconfigure/src/test/resources/bean-inventory/*.txt *(regenerated; only lines for the new bean)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/JsonSourcesServedPreflightTest.java *(new)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesInitializer.java *(publishing the served locations only)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesAutoConfigurationTest.java *(added cases only)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/embedded/** *(a new test class; harness additions only)*
- data-prism-integration-tests/src/test/resources/embedded/** *(additions only)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(the new code only)*
- docs/configuration.md *(one row in the startup refusal index, "Sources and the catalog")*
- docs/plan/design/contract-register.md *(insertions only: the new code's row)*

## Goal
When `dataprism.json-sources.config-location` is set but its sources are not all served, startup refuses with the stable code `JSON_SOURCES_NOT_SERVED`. Today an application with another source starts and silently leaves them out, either because the connector is not on the classpath or because the property entered the environment after the connector had read it.

## Context
- `ConfiguredJsonSourcesInitializer.initialize` registers the adapters before the context refreshes. Nothing else does, and it does nothing if the property is unset at that moment.
- `@PropertySource` adds its values later, while configuration classes are parsed. `LocationConfigured` in `ConfiguredJsonSourcesAutoConfiguration` then matches, so `dataPrismConfiguredJsonSourceNames` lists sources that have no adapter. That bean is not evidence of serving.
- `Preflights.java` holds refusals that run as a `BeanFactoryPostProcessor`, after configuration classes are parsed and before any singleton exists. `dataPrismReidentificationModulePreflight` is the same kind (a setting whose module is missing). Read the `Environment`, not the `DataPrismProperties` bean; `dataPrismSharedBudgetPreflight`'s Javadoc says why.
- The auto-configuration module does not depend on the connector. They share bean names as literals and JDK types only, as `dataPrismConfiguredJsonSourceNames` does.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## Design: one check, one comparison
- After it has registered every adapter, the initializer publishes the list of locations it served, as a `List<String>` bean under a fixed name. It is not an autowire candidate, so it cannot compete with an application's own `List<String>`.
- A new preflight reads the property from the environment by the same rules as `ConfiguredJsonSourcesInitializer.locations` (no comma splitting, blank entries ignored, entries trimmed). Binding to `JsonSourcesProperties` gives the first rule.

| Property at refresh | Published list | Startup |
|---|---|---|
| unset, or only blank entries | any | continues |
| set | equal | continues |
| set | absent (no connector, or set too late) | refuses |
| set | different (changed after the connector read it) | refuses |

- The comparison is on locations, not source names: a Java adapter with a catalogue source's name must not hide the gap.
- The message names the property and both remedies: put `data-prism-connectors-rest` on the classpath, and set the property where Spring Boot reads it before the context starts (`application.yaml`, a system property, an environment variable), not through `@PropertySource`. It never prints a location, whole or shortened, because a location can carry a token.

## Acceptance
- [ ] AC1 With the connector absent, the property set and a Java-first source present, startup refuses `JSON_SOURCES_NOT_SERVED`. The same holds with no other source. Both tests fail on the base commit.
- [ ] AC2 In an embedded application with the connector and a Java-first source, a `config-location` supplied only by `@PropertySource` refuses startup with `JSON_SOURCES_NOT_SERVED`. The same holds when the Java-first source has the name of the catalogue's source. The first test fails on the base commit.
- [ ] AC3 A published list that differs from the property at refresh refuses with the same code.
- [ ] AC4 An unset or blank property, a single value, a list, and a single value that holds a comma all start as before when the connector serves them.
- [ ] AC5 With a sentinel token in the location's user-info, path and query, no refusal above shows the sentinel in the exception, its causes, the failure analyser's output or the log.
- [ ] AC6 An application with its own `List<String>` bean, injected by type, still receives its own bean while the connector serves sources.
- [ ] AC7 `freeze/codes.txt` gains only `startup JSON_SOURCES_NOT_SERVED`, the contract register has its row, and the refusal index in `docs/configuration.md` has its row under "Sources and the catalog" with both causes.
- [ ] AC8 The bean inventories gain only the new preflight's lines, and `PrivacyExtensionPoints` classifies it.
- [ ] AC9 Every existing test that sets the property passes unmodified, and `./mvnw -B verify` passes.

## Checks
- `preflight` test — AC1, AC3, AC4, AC5
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=JsonSourcesServedPreflightTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*JsonSourcesServedPreflightTest.xml`
  min-passing: 6  max-skipped: 0
- `embedded` test — AC2, AC4, AC5, AC6
  run: `./mvnw -B -pl data-prism-integration-tests -am test -Dtest='EmbeddedJsonSources*Test' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*EmbeddedJsonSources*.xml`
  min-passing: 12  max-skipped: 0
- `inventory` test — AC8
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest='AutoConfiguredBean*Test' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*AutoConfiguredBean*.xml`
  min-passing: 2  max-skipped: 0
- `full-build` command — AC7, AC9
  run: `./mvnw -B verify`
- `rows-and-insertions` read — AC7, AC8, AC9
  how: the register, `docs/configuration.md`, `freeze/codes.txt` and inventory diffs hold only the rows named above, and no existing test that sets the property is changed.

## Out of scope
- A plain Spring application that uses the connector without the starter's auto-configuration: it has no preflight.
- Serving a location that arrives through `@PropertySource`. It refuses; it is not loaded late.
- The exception type, the hint and the doc anchor (279, which must cover this code in its `RefusalGuide`).
- The `config-location` section of `docs/configuration.md` and `CHANGELOG.md` (281).

## Outcome (2026-12-19)
Landed as merge `95e1d16d`, verified at `d6fa15d5`, after one review round. `ConfiguredJsonSourcesInitializer` publishes the served locations as a non-autowire `List<String>` bean named `dataPrismConfiguredJsonSourceLocations`, and `Preflights.dataPrismJsonSourcesServedPreflight` refuses `JSON_SOURCES_NOT_SERVED` when the property differs from it or the list is absent. Red before the preflight existed: the 4 refusal tests in `JsonSourcesServedPreflightTest` and 3 embedded refusal tests. The bean-method count in `AutoConfiguredBeanInventoryTest` changed from 86 to 87, an edit outside Owns the orchestrator accepted (n-2j7y).

Residuals: f-31jr (P2, accepted by the owner on 2026-12-19, note n-45e5): a `config-location` supplied only by a `PropertySourcesPlaceholderConfigurer` bean is not refused; recorded in `docs/plan/DECISIONS.md`. f-m5fd (NOTE): an application bean with the published name can satisfy the check. For 279: `JSON_SOURCES_NOT_SERVED` needs a hint in `RefusalGuide`. For 281: the `config-location` section of `docs/configuration.md` and the `CHANGELOG.md` line.
