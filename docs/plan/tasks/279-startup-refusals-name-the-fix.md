# 279 — Make every startup refusal name the property to set, an example value and the doc anchor

**Repo:** `.`
**Release:** 0.9.0 (changes the operator-facing refusal text; must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 330 has merged
**Depends on:** 330 (adds conditions to the `INVALID_DECLARED_SOURCE` register row and `docs/extending.md`), 329 (adds the connector codes and the core exception type this task renders; both edit `codes.txt` and the register), 328 (both edit the register). Already merged: 260, 261, 273, 275, 276, 277, 278, 323, 325, 327
**Wave:** 19 (0.9 starter onboarding; filed 2026-10-23; refreshed 2026-12-22 against `main` at 3a92f502 and 328 at a79f3fd1)
**Decisions:** what a refusal must say, and that it never echoes a secret, are owner decisions made in the spec, section 3. D1, D4, D6 and D7 below are decided (2026-12-22). D2, D3, D5 and D8 concern only the connector and are in 329.
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/DataPrismConfigurationException.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/DataPrismConfigurationFailureAnalyzer.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/StartupRefusalFailureAnalyzer.java *(new; renders the core type)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java *(new; code to place, example and anchor)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/PropertiesValidation.java *(the `UNKNOWN_PRIVACY_PROFILE` throw at :110 only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismPropertiesValidator.java *(the missing `base-url` in `validateSources`, :870, only: D7)*
- data-prism-spring-boot-autoconfigure/src/main/resources/META-INF/spring.factories *(insertions only: the second analyser)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/DataPrismConfigurationFailureAnalyzerTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/RefusalGuideCoverageTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/DataPrismAutoConfigurationTest.java *(insertions only: D7's test)*
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ConfigurationRefusalMessageIT.java
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ConfiguredJsonSourcesPackagingIT.java *(the invalid-catalogue assertion at :104 only: it reads the raw message, which is no longer printed)*
- docs/configuration.md *(the "Startup refusal index" section, :1294-1370, only)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(insertions only: the `startup` lines of AC11)*
- docs/plan/design/contract-register.md *(insertions only, in section 3.5)*

## Goal
Today a refused startup prints the code and "see docs/configuration.md" (`DataPrismConfigurationFailureAnalyzer.java`). A developer of any level should instead read which property to set, an example value, and a link to the exact doc section, for every startup refusal of the server and the starter, with no secret ever echoed. The connector's refusals, which 329 gives a code and a core type, reach an analyser that renders them the same way.

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, section 3 (binding).
- **Count.** After 329, `freeze/codes.txt` has 225 `startup` lines (220 + 5). This task adds 4, so the guide covers 229. The 225 are:
  - 179 that reach the analyser as `DataPrismConfigurationException` (178 today, and `LEGACY_OVERSIGHT_STATE` from 329).
  - 33 from the connector (28 and the 5 new ones) as `core.refusal.StartupRefusalException` (329), which has `code()`, `where` and no cause. No analyser handles it yet.
  - 9 from core's `StrictYaml`. Eight reach startup through a `json-sources:` file, as the same core type; `LEADING_ZERO_CONFIG_NUMBER` does not.
  - 4 that only an application's own code can raise (D6): `SPECIAL_CATEGORY_EXPOSED` (`PrivacyProfiles.java:95`), `CLUSTER_SETTINGS_MISMATCH`, `UNSAFE_HAZELCAST_DISCOVERY` and `UNSAFE_HAZELCAST_SERIALIZATION`.
- **Freeze gap.** `SourceModels.require` runs at startup (`DataPrismContractValidator.java:50-54`) and can raise `SOURCE_MODEL_NOT_A_RECORD`, `SOURCE_MODEL_GENERIC`, `SOURCE_MODEL_MAP_OF_RECORD` and `SOURCE_MODEL_NESTED_COLLECTION_OF_RECORD`, which `codes.txt` lists only as `call`.
- **What is printed today.** The analyser block shows only `code()`, because `detail` can hold a configured value: `UNKNOWN_AUDIT_SINK` (`DataPrismPropertiesValidator.java:687`), `UNKNOWN_METRICS_SINK` (:755), `UNKNOWN_CAPABILITY` (:858) and `UNKNOWN_PRIVACY_PROFILE` (`PropertiesValidation.java:110`). Spring's own WARN line "cancelling refresh attempt" also prints the message of a refusal thrown by a `@Bean` method, so today a wrong profile name is in the log. The validator runs in `@PostConstruct` (`DataPrismProperties.java:214`), so its details are not. A JSON source is read before the context refresh, so once its refusal is analysed only the block remains.
- `ConfigurationMetadataDocumentedTest` parses `docs/configuration.md`: a backticked `dataprism.*` token must be a real property, and a table whose first header is `Property` is read as a property table. Keep `Code` first in the index tables.
- The index lists 57 codes and says that codes with a table elsewhere are not repeated; that rule must go. 35 codes are nowhere on the page.
- The guide is a shared exhaustiveness guard: a later task that adds a startup code must own `RefusalGuide.java` (insertions only).
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## Decisions (all decided 2026-12-22)
D1 and D4 by the owner; D6 and D7 by the orchestrator under the owner's delegation.

| | Decided | Why, and what was rejected |
|---|---|---|
| D1 | Split. 329 gives the connector's refusals their codes and type; this task is the guide, the rendered text and the docs. | 329 changes behaviour at about 60 sites; this task is 229 rows of text. Splitting by code family was rejected: every part would edit the same guide and doc section. |
| D4 | The block prints the core type's `where` (source name and key, cut to 64 characters; or the file's location, 329 D8). | A file can hold many sources, and the raw message that names the source today is no longer printed. Printing the message was rejected: some messages could carry a value. |
| D6 | The 4 codes only an application's own code can raise get a hint and an anchor, but no change of type: they still print a stack trace. | A third analyser for `PrivacyClusterRefusal` is more code for a caller who already holds the exception. |
| D7 | `dataprism.sources.<name>` with no `base-url` refuses with the existing `INVALID_SOURCE_URL`. Today it ends in a `NullPointerException` (`DataPrismPropertiesValidator.java:870`, read, not run). | One line and one test. As a follow-up, the likeliest first mistake would keep printing a stack trace in 0.9.0. |

**Decided here (low stakes):**
- Links use `site_url` (`mkdocs.yml:7`) plus `configuration/#<anchor>`. The site is not versioned; the Outcome says so. The anchor is `<a id="…">` in the code's index row, the code in lower case (a scratch mkdocs build accepts it).
- A hint's place has a kind: property, `json-sources:` key, `spring.*` key, bean, dependency, source code, or cluster action. Not every code has a property.
- A code that several properties can raise lists them all, so no throw site changes for it. A 273-derived setting names the Spring key. For a secret-bearing property the example is the reference form, never a literal secret.
- The literal `DataPrismConfigurationException: <CODE>` stays, so `publish-image.yml` is unchanged and left Owns. A code without a hint prints today's text.

## Acceptance
- [ ] AC1 Tests are written first and fail on the base commit; the Outcome names them. In a scratch copy each mutation fails a named test. M1: a made-up `startup` line in `codes.txt` (AC2). M2: one anchor removed from the docs (AC2). M3: the block prints `detail` (AC4).
- [ ] AC2 `RefusalGuideCoverageTest`: every `startup` code in `codes.txt` has a hint with a place, an example and an anchor, and no hint names another code. Each `dataprism.*` property is in the configuration metadata, or in `configuration-metadata-gaps.txt`.
- [ ] AC3 For every startup code the analyser output contains the code, the place, the example and the full URL. The whole text is asserted for `MISSING_HMAC_KEY_REFERENCE`, `MISSING_AUDIT_SINK`, `MISSING_JWT_ISSUER` (273) and `JSON_PATH_RECURSIVE_DESCENT` (275).
- [ ] AC4 Never echo. For every startup code, a sentinel in `detail` is absent from the analyser output. For the four value-carrying codes in Context, a start with a sentinel as the value leaves it out of the analyser output and out of the captured log.
- [ ] AC5 `ConfigurationRefusalMessageIT` shows a missing `timeout` in a `json-sources:` file rendered by the server like any other refusal, with no stack trace.
- [ ] AC6 The startup refusal index in `docs/configuration.md` has exactly one anchor per startup code, and its row holds the hint's place and example.
- [ ] AC7 `publish-image.yml` is unchanged, and `ConfigurationRefusalMessageIT` still finds `DataPrismConfigurationException: MISSING_JWT_ISSUER` with no configuration.
- [ ] AC8 `./mvnw -B -pl data-prism-spring-boot-autoconfigure,data-prism-server,data-prism-integration-tests,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.
- [ ] AC9 The Outcome gives, for 281's CHANGELOG, the new refusal format and D7's refusal. It repeats 329's new codes and exception-type change, because 281 reads the Outcomes of 273 to 279 only.
- [ ] AC11 `codes.txt` gains 4 `startup` lines, the `SOURCE_MODEL_*` codes of the freeze gap. Section 3.5 of the register has a row for each and states the rendered format.
- [ ] AC13 `dataprism.sources.<name>` with a `timeout` and no `base-url` refuses startup with `INVALID_SOURCE_URL`.

AC10 and AC12 moved to 329 (its AC2 and AC4); the numbers are not reused.

## Checks
- `guide-coverage` test — AC2, AC6
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=RefusalGuideCoverageTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*RefusalGuideCoverageTest.xml`
  min-passing: 230  max-skipped: 0
  (One row per startup code, for AC2 and AC6 together, 229 = 220 + 5 from 329 + 4 here; no hint for another code 1; 229 + 1 = 230.)
- `analyser-output` test — AC3, AC4
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=DataPrismConfigurationFailureAnalyzerTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*DataPrismConfigurationFailureAnalyzerTest.xml`
  min-passing: 242  max-skipped: 0
  (Existing 3; one row per startup code, for AC3 and AC4 together, 229; AC3 whole texts 4, a code without a hint 1, the core type with `where` 1; AC4 starts 4, which call the analyser on the failure as `JsonSourcesServedPreflightTest.java:130` does; 3 + 229 + 4 + 1 + 1 + 4 = 242.)
- `missing-source-url` test — AC13
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=DataPrismAutoConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*DataPrismAutoConfigurationTest.xml`
  min-passing: 30  max-skipped: 0
  (Existing 29; the missing `base-url` 1.)
- `server-block` test — AC5, AC7
  run: `./mvnw -B -pl data-prism-server -am verify -Dtest=NoUnitTest -Dit.test=ConfigurationRefusalMessageIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
  report: `data-prism-server/target/failsafe-reports/TEST-*ConfigurationRefusalMessageIT.xml`
  min-passing: 3  max-skipped: 0
  (Existing 2, AC7's among them; the missing timeout 1; 2 + 1 = 3.)
- `workflow-unchanged` command — AC7
  run: `git diff --exit-code origin/main...HEAD -- .github/workflows/publish-image.yml`
- `register-docs-and-outcome` read — AC9, AC11
  how: the reviewer reads the register, `codes.txt` (225 + 4 = 229 `startup` lines) and the Outcome against Context and AC9.
- `red-first-and-mutations` read — AC1
  how: the Outcome shows the new rows failing first and M1 to M3 each failing a named test; the reviewer re-runs M3 in a clone.
- `module-verify` command — AC8, AC11
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure,data-prism-server,data-prism-integration-tests,data-prism-architecture -am verify`
- `full-verify` command — AC8
  run: `./mvnw -B verify`

## Out of scope
- Changing any refusal code's name or meaning. The connector's refusal sites, codes and type (329).
- Runtime (call-time) refusals sent to MCP clients. This task covers startup only.
- Versioned documentation. Splitting the Required column (281), and `docs/protect-your-own-api.md:443`, which quotes the old raw text (281).
