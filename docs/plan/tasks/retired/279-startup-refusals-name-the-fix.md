# 279 — Make every startup refusal name the property to set, an example value and the doc anchor

**Repo:** `.`
**Release:** 0.9.0 (changes the operator-facing refusal text; must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 330 has merged
**Depends on:** 330 (adds conditions to the `INVALID_DECLARED_SOURCE` register row and `docs/extending.md`), 329 (adds the connector codes and the core exception type this task renders; both edit `codes.txt` and the register), 328 (both edit the register). Already merged: 260, 261, 273, 275, 276, 277, 278, 323, 325, 327
**Wave:** 19 (0.9 starter onboarding; filed 2026-10-23; refreshed 2026-12-22 against `main` at 3a92f502 and 328 at a79f3fd1)
**Decisions:** what a refusal must say, and that it never echoes a secret, are owner decisions made in the spec, section 3. D1, D4, D6, D7 and D9 to D12 below are decided (2026-12-22), and D13 to D17 (2026-12-23). D2, D3, D5 and D8 concern only the connector and are in 329.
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
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSources.java *(the `where` of the YAML syntax refusal in `read`, and `syntaxErrorAt`: D9; and the `where` of the three codes of D15: `read`, `coded` and `onlyKeys` with its callers)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/JsonSourceStartupRefusalTest.java *(the `where` assertions of `syntaxErrorGivesTheLine` and `parserFailureWithNoLocationGivesNoLine`: D9; the `where` of the rows of D15's three codes, and new rows for them)*
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/StrictYaml.java *(only what hands the path of a duplicate key or an unsupported construct to the caller: D15)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/model/StrictYamlTest.java *(insertions only: D15)*
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/refusal/StartupRefusalException.java *(the Javadoc of `where()` only: D9)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourcesRegistrar.java *(only the `where` of what the startup probe refuses with `INVALID_DECLARED_SOURCE`: D16)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/OutboundHeaderGuard.java *(only the `where` of `checkWithinBase`'s startup refusal: D16)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourceRefusal.java *(only what D16's `where` needs)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredStartupRefusalTest.java *(D16: the `where` of three rows, and new rows)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/declared/** *(new package: `DeclaredSourceRefusalBlockTest` and its small apps, D16)*
- docs/configuration.md *(the "Startup refusal index" section, :1294-1370, only; its introduction also for D15, D16 and 306-2)*
- docs/extending.md *(the first sentence of "Refusals", :152, only: D16)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(insertions only: the `startup` lines of AC11)*
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/freeze/CodeSetFreezeTest.java *(leave `RefusalGuide.java` out of the extraction, and its test, only: D11, f-mefs)*
- docs/plan/design/contract-register.md *(insertions only, in section 3.5; and its sentence on what `where()` holds: D9, f-26d4)*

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
D1, D4 and D13 to D17 by the owner (the form of `where` in D15 and D16 by the orchestrator); D6, D7 and D9 to D12 by the orchestrator under the owner's delegation. The number D8 is 329's.

| | Decided | Why, and what was rejected |
|---|---|---|
| D1 | Split. 329 gives the connector's refusals their codes and type; this task is the guide, the rendered text and the docs. | 329 changes behaviour at about 60 sites; this task is 229 rows of text. Splitting by code family was rejected: every part would edit the same guide and doc section. |
| D4 | The block prints the core type's `where` (source name and key, cut to 64 characters; or the file's location, 329 D8). | A file can hold many sources, and the raw message that names the source today is no longer printed. Printing the message was rejected: some messages could carry a value. |
| D6 | The 4 codes only an application's own code can raise get a hint and an anchor, but no change of type: they still print a stack trace. | A third analyser for `PrivacyClusterRefusal` is more code for a caller who already holds the exception. |
| D7 | `dataprism.sources.<name>` with no `base-url` refuses with the existing `INVALID_SOURCE_URL`. Today it ends in a `NullPointerException` (`DataPrismPropertiesValidator.java:870`, read, not run). | One line and one test. As a follow-up, the likeliest first mistake would keep printing a stack trace in 0.9.0. |
| D9 | D4 stands: the block never prints the message. 330 put two facts only there, so they reach the operator another way. (a) The `where` of a `json-sources:` file with a YAML syntax error ends in `, at or after line N`, as the message already says; with no line, or no location, `where` is as today. (b) The hint of `JSON_SOURCE_TLS_UNUSABLE` covers each cause for the key that `where` names: the file can be read; the password and `store-type` match the store; the store is not damaged; the variable that holds the password is set. | Printing the message of these two codes: it breaks D4's rule that no message is printed, which AC4 tests for every code. Leaving them: the line and the cause would be in no output, since a JSON source is read before the context refresh. |
| D10 | An operator follows a hint without reading further, so each hint keeps three rules, in `RefusalGuide` and in its docs row alike. (a) **Safe.** Where a fix turns a protection off, or asserts something the server cannot check, the place says what it gives up or asserts, and the example is the protective fix if there is one. (b) **It works as printed.** The example, applied to a start that is otherwise valid, does not bring back a refusal, and a `dataprism.*` or `spring.*` example is valid YAML: prose goes in a trailing `# comment` or in the place. (c) **It covers the causes the block hides.** The place names the other property in a relation, the join mode a setting is not allowed with, every key reference the code can mean, and the keys a block accepts. | Review round 1 found 12 hints that broke one of these. The three P3s that break (a) or (b) are fixed with them: f-c070, f-15fx and f-2vd6. `INVALID_DECLARED_SOURCE` stays as it is: Spring's WARN line gives its message (f-9vw3, follow-up). D16 corrects this for the startup probe. |
| D11 | `CodeSetFreezeTest` leaves `RefusalGuide.java` out of its extraction (f-mefs). | The guide holds every startup code as a literal, so the test no longer saw a code whose last throw site was removed. Building the guide's codes in a form the scan misses was rejected: it hides the codes from a reader too. |
| D12 | Round 2 sweeps all 229 hints against D10, one code at a time, and records what it checked. Reading of the rules: where a setting has a weaker and a stronger value, the place names each value and what the weaker one gives up. Where a code refuses two settings against each other, the place names both and the relation, and the example is not the value that can have been refused. A fix that needs another setting removed or added says so. A next refusal is allowed only where its own block names the setting that is missing (f-ten5, follow-up). | Two reviews found 12 and then 8 blocking hints, the second lot in hints the first did not name. Another round on the named ones alone would leave the rest to a third review. A test that starts a context for each code was rejected for the branch: about 180 starts, for text; the sweep does it once, as a probe. |
| D13 | Decided by the owner at the round cap (2026-12-23): fix f-875t (`INVALID_CLUSTER_MEMBERS`), then one last full review. In that review only a leak, or a hint that gives up a protection without saying so, blocks. Any other finding on a hint is a follow-up. | Four reviews blocked on 12, 8, 4 and 1 hints, and none found a leak. Merging with the gap was rejected: the example can switch off approval protection without a word. |
| D14 | Decided by the owner on 2026-12-23, after that review: fix f-as6h (`CLUSTER_PORT_SHARED`), then a closing full review in which only a leak, or a defect in the code or the tests, blocks. Every finding on a hint is then a follow-up, whatever it is. It replaces D13's rule. | A review of 229 pieces of advice can always find one more gap. Keeping D13's rule was rejected: it could go round again. |
| D15 | Decided by the owner on 2026-12-23, after the external review of PR #306: 306-1 (P2) is fixed here, before the merge. The `where` of `DUPLICATE_CONFIG_KEY`, `UNSUPPORTED_CONFIG_YAML` and `UNKNOWN_CONFIG_KEY` from a `json-sources:` file names the key, as D9 does for the line. A refusal of the whole file reads `<location>, key <path>`, such as `…/depot-sources.yaml, key json-sources.customers.timeout`; with no location it is `key <path>`. An unknown key in a `description` or a `fields` entry is named after the block that `where` names today. Every name in the path passes `StrictYaml.shown`, and no value is ever in it. The path comes from the reader as a path, not cut out of the message. The type and message of every exception that the other five readers throw stay as they are. | Before this task the message in the stack trace named the key, and a JSON source is read before the context refresh, so no log line has it. Merging first and fixing it in a task of its own was offered and rejected. Printing the message was rejected in D4. |
| D16 | Decided by the owner on 2026-12-23, after the second external review of PR #306: 306-1 of that review (P2, f-v28m) is fixed here, before the merge. D10 left `INVALID_DECLARED_SOURCE` alone because Spring's WARN line gives its message. That is true of what the scan refuses and false of what the startup probe refuses: the probe runs while the adapter bean is created, and Spring then logs only "Instantiation of supplied bean failed" (run with the starter, at e852ef52 and at 9731b6bf: the reason was in the stack trace before this task and is in no line now). So the `where` of every `INVALID_DECLARED_SOURCE` that the probe raises names, after the source, the part of the declaration at fault, as `url` and `path` do today; the table below gives the forms. The hint and its docs row cover each cause (D10(c)). Code, type and message stay as they are. The rule of D14 now holds for the external review too: only a leak, or a defect in the code or the tests, holds the merge, and a finding on the text of a hint is a follow-up. | The reason itself in `where`: it says where, and the hint says what. Printing the message: rejected in D4. The hint alone, listing ten causes: it would not say which one it is. Naming the part in what the scan refuses too: its message is in the WARN line. Naming the header of a `SOURCE_HEADER_NOT_ALLOWED` from the probe: its hint already covers each cause. Merging first and fixing it in a task of its own was offered and not chosen. |
| D17 | Decided by the owner on 2026-12-23, after the code review of D16's fix: f-9vkn (P2) is a known residual, and this task merges with it. Where the path of `base-url` holds a `%` (an encoded dot segment included) or a non-ASCII character, an interface source is refused with `url`, although `base-url` is at fault. The cause is older and is on all three routes (f-nex6: the path of `base-url` is encoded a second time). 333 fixes it before 0.9.0, and the wrong part goes with it. | Correcting the `where` here first: one more round, and 333 makes it unnecessary. Fixing the cause here: it changes how all three kinds of source build their URLs. |

**D16: `where` for a refusal of the startup probe**, after the source name and a space. Lines are at f783e75a.

| What the probe finds | `where` ends in |
|---|---|
| The body record's constructor refuses the sample subject (`DeclaredSourcesRegistrar.java:397`) | `@RequestBody constructor` |
| The `@PathVariable` reaches neither the path nor the query (:423) | `@PathVariable` |
| A `String` body that is not `text/plain` (:427) | `@RequestBody Content-Type` |
| A form whose subject would go in the URL (:435) | `@RequestParam Content-Type` |
| A record body labelled US-ASCII (:458), or `Content-Type` values that disagree or cannot be read (:463) | `@RequestBody Content-Type` |
| A dot segment, or a URI outside `base-url` (`OutboundHeaderGuard.java:209`) | `url`; `base-url` where `base-url` itself holds the dot segment (known residual: D17) |
| Any other failure of the probe's call or of building its client (:498, :502, :511) | `startup probe (<simple name of the exception>)`, the name shown as `StrictYaml.shown` does; `startup probe` where there is none |

Behind the last line (all run): `InvalidMediaTypeException`, an `accept` or `contentType` that is not a media type or names an unknown charset; `IllegalArgumentException`, a `{variable}` in the url that no `@PathVariable` fills; `RestClientException`, a content type that no converter writes a record as, such as `text/plain`; `HttpMessageNotWritableException`, a record that cannot be written.

**Decided here (low stakes):**
- Links use `site_url` (`mkdocs.yml:7`) plus `configuration/#<anchor>`. The site is not versioned; the Outcome says so. The anchor is `<a id="…">` in the code's index row, the code in lower case (a scratch mkdocs build accepts it).
- A hint's place has a kind: property, `json-sources:` key, `spring.*` key, bean, dependency, source code, or cluster action. Not every code has a property.
- A code that several properties can raise lists them all, so no throw site changes for it. A 273-derived setting names the Spring key. For a secret-bearing property the example is the reference form, never a literal secret.
- The literal `DataPrismConfigurationException: <CODE>` stays, so `publish-image.yml` is unchanged and left Owns. A code without a hint prints today's text.

## Acceptance
- [ ] AC1 Tests are written first and fail on the base commit; the Outcome names them. In a scratch copy each mutation fails a named test. M1: a made-up `startup` line in `codes.txt` (AC2). M2: one anchor removed from the docs (AC2). M3: the block prints `detail` (AC4). M4: `where` without the line (AC14). M5: the only throw site of a startup code changed to another listed code (AC16). M6: `where` without the key's path (AC17). M7: the `where` of a startup-probe refusal without its part (AC19, AC20).
- [ ] AC2 `RefusalGuideCoverageTest`: every `startup` code in `codes.txt` has a hint with a place, an example and an anchor, and no hint names another code. Each `dataprism.*` property is in the configuration metadata, or in `configuration-metadata-gaps.txt`.
- [ ] AC3 For every startup code the analyser output contains the code, the place, the example and the full URL. The whole text is asserted for `MISSING_HMAC_KEY_REFERENCE`, `MISSING_AUDIT_SINK`, `MISSING_JWT_ISSUER` (273) and `JSON_PATH_RECURSIVE_DESCENT` (275).
- [ ] AC4 Never echo. For every startup code, a sentinel in `detail` is absent from the analyser output. For the four value-carrying codes in Context, a start with a sentinel as the value leaves it out of the analyser output and out of the captured log.
- [ ] AC5 `ConfigurationRefusalMessageIT` shows a missing `timeout` in a `json-sources:` file rendered by the server like any other refusal, with no stack trace.
- [ ] AC6 The startup refusal index in `docs/configuration.md` has exactly one anchor per startup code, and its row holds the hint's place and example.
- [ ] AC7 `publish-image.yml` is unchanged, and `ConfigurationRefusalMessageIT` still finds `DataPrismConfigurationException: MISSING_JWT_ISSUER` with no configuration.
- [ ] AC8 `./mvnw -B -pl data-prism-spring-boot-autoconfigure,data-prism-server,data-prism-integration-tests,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.
- [ ] AC9 The Outcome gives, for 281's CHANGELOG, the new refusal format and D7's refusal. It repeats 329's new codes and exception-type change, because 281 reads the Outcomes of 273 to 279 only.
- [ ] AC11 `codes.txt` gains 4 `startup` lines, the `SOURCE_MODEL_*` codes of the freeze gap. Section 3.5 of the register has a row for each and states the rendered format. Its sentence on `where()` also lists what `describe()` hides or cuts and it leaves out today (f-26d4): a location with `@`, another scheme with no readable host, and a remote location, cut to `scheme://host[:port]`.
- [ ] AC13 `dataprism.sources.<name>` with a `timeout` and no `base-url` refuses startup with `INVALID_SOURCE_URL`.
- [ ] AC14 D9. In a start with two `json-sources:` files, the second with a syntax error on a known line, `where` is that file's shown location and `, at or after line N`, and the analyser output holds it. A parser failure with no location gives the shown location alone. The hint of `JSON_SOURCE_TLS_UNUSABLE` names the four causes.
- [ ] AC15 D10. Every hint that review round 1 names (f-pzaq, f-jebx, f-5t48, f-ne99, f-hycp, f-t4fs, f-9mg1, f-6z2v, f-751v, f-9hzm, f-28kg, f-s454, f-c070, f-15fx, f-2vd6) keeps the three rules, and its docs row says the same. The Outcome shows, for each changed example, that the start it was refused in is accepted once the example is applied. A row of `RefusalGuideCoverageTest` parses every `property` and `spring key` example, as printed, as YAML with a key that the place names; an example that says to remove a setting is exempt.
  Round 2 (D12) does the same for f-nssh, f-6xbp, f-ad06, f-2r4c, f-jsmk, f-pr79, f-tark, f-1ctq and f-x8pn, and for every other hint. The sweep table has one row per startup code: its causes, the values or settings the place must name, the refused start or input that was tried for each cause, the result with the example applied, and what was read where nothing could be started. The Outcome names the table and lists each hint that the sweep changed beyond the findings.
- [ ] AC16 D11. `CodeSetFreezeTest` fails when the only throw site of a startup code goes, although the guide still names the code. A test of its own holds that exactly one source file is left out, so that a renamed guide fails and does not come back into the scan.
- [ ] AC17 D15. For a duplicate key (in a source, nested, and at the root), an alias, an explicit tag, an anchor on a key, a mapping and a list, and an unknown key (at the root, under `tls`, in a source, in a `description` and in each kind of `fields` entry), `where` names the key's path after the file's location or the source, and holds no value: each planted value is absent from `where` and from the block. With no location, `where` is the key alone, but for an unknown key under `tls`, where it stays empty as before. `StrictYamlTest` and `RestSourcesYamlCharacterisationTest` pass with no existing assertion changed. M6: `where` without the path fails a named row.
- [ ] AC18 306-2 and f-ryjr. The introduction of the "Startup refusal index" says what `where` now holds, and no longer says that no block prints a configured value: a key is shown as it is written, a `fields:` filter key included, so data does not belong in a key. The Javadoc of `where()` and the sentence on it in section 3.5 of the register say the same.
- [ ] AC19 D16. Each line of its table refuses with exactly that `where` (but for D17's residual), in `DeclaredStartupRefusalTest`: a row for each cause of a line that has two, both `url` causes and `base-url`, and the exceptions named under the table but the last. Every declared or configured value (a media type, a url, `base-url`) is planted and absent from `where` and from every message. Code, type and message are as before; so is the `where` of what the scan refuses and of `SOURCE_HEADER_NOT_ALLOWED`.
- [ ] AC20 D16. An application that uses the real starter and declares such a source prints the part. In two starts the block holds the line `Where: loans @RequestBody constructor` and the line `Where: loans startup probe (InvalidMediaTypeException)`, and the planted media type is nowhere in the output. M7 fails this test and the rows of AC19.
- [ ] AC21 D16. The hint of `INVALID_DECLARED_SOURCE` and its docs row cover every cause in the table and those behind its last line, and its example still starts. The introduction of the "Startup refusal index", the Javadoc of `where()` and section 3.5 of the register give the new forms; the introduction also says that `Where:` can be a class name (f-ts9f). `docs/extending.md:152` says that the refusal names the source and, for the startup probe, the part at fault, and no longer that it names the class.

AC10 and AC12 moved to 329 (its AC2 and AC4); the numbers are not reused.

## Checks
- `guide-coverage` test — AC2, AC6, AC15
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=RefusalGuideCoverageTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*RefusalGuideCoverageTest.xml`
  min-passing: 231  max-skipped: 0
  (One row per startup code, for AC2 and AC6 together, 229 = 220 + 5 from 329 + 4 here; no hint for another code 1; the examples parse 1; 229 + 1 + 1 = 231.)
- `analyser-output` test — AC3, AC4
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=DataPrismConfigurationFailureAnalyzerTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*DataPrismConfigurationFailureAnalyzerTest.xml`
  min-passing: 243  max-skipped: 0
  (Existing 3; one row per startup code, for AC3 and AC4 together, 229; AC3 whole texts 4, a code without a hint 1, the core type with `where` 1; AC4 starts 4, which call the analyser on the failure as `JsonSourcesServedPreflightTest.java:130` does; AC14's start 1; 3 + 229 + 4 + 1 + 1 + 4 + 1 = 243.)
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
- `yaml-line` test — AC14, AC17
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=JsonSourceStartupRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*JsonSourceStartupRefusalTest.xml`
  min-passing: 105  max-skipped: 0
  (94 existing; AC17's 15 inputs, less the 4 that may have a row today, give 11: 94 + 11 = 105. A start with no location comes on top.)
- `reader-unchanged` test — AC17
  run: `./mvnw -B -pl data-prism-core,data-prism-integration-tests -am test -Dtest=StrictYamlTest,RestSourcesYamlCharacterisationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*StrictYamlTest.xml`
  min-passing: 25  max-skipped: 0
  (Existing 25; new rows come on top.)
- `declared-source` test — AC19
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=DeclaredStartupRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*DeclaredStartupRefusalTest.xml`
  min-passing: 26  max-skipped: 0
  (Existing 16, three of which change their `where`; new: constructor, lost `@PathVariable`, `String` body, form, US-ASCII, disagreeing types, dot segment in the url, url outside `base-url`, unfilled variable, no converter; 16 + 10 = 26.)
- `declared-source-block` test — AC20
  run: `./mvnw -B -pl data-prism-integration-tests -am test -Dtest=DeclaredSourceRefusalBlockTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*DeclaredSourceRefusalBlockTest.xml`
  min-passing: 2  max-skipped: 0
- `freeze-guard` test — AC11, AC16
  run: `./mvnw -B -pl data-prism-architecture -am test -Dtest=CodeSetFreezeTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*CodeSetFreezeTest.xml`
  min-passing: 5  max-skipped: 0
  (Existing 4; exactly one file left out 1.)
- `workflow-unchanged` command — AC7
  run: `git diff --exit-code origin/main...HEAD -- .github/workflows/publish-image.yml`
- `register-docs-and-outcome` read — AC9, AC11
  how: the reviewer reads the register, `codes.txt` (225 + 4 = 229 `startup` lines) and the Outcome against Context and AC9.
- `red-first-and-mutations` read — AC1, AC15, AC17, AC19, AC20
  how: the Outcome shows the new rows failing first and M1 to M7 each failing a named test; the reviewer re-runs M3 in a clone.
- `module-verify` command — AC8, AC11
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure,data-prism-server,data-prism-integration-tests,data-prism-architecture -am verify`
- `full-verify` command — AC8
  run: `./mvnw -B verify`

## Out of scope
- Changing any refusal code's name or meaning. The connector's refusal sites, codes and type (329), but for the one `where` of D9.
- Runtime (call-time) refusals sent to MCP clients. This task covers startup only.
- Versioned documentation. Splitting the Required column (281), and the refusal text that `docs/protect-your-own-api.md` quotes at :290-294 and :443 (281).

## Outcome
Landed 2026-12-23 as merges `ca1370e4` (`bf2cf4a7`), `803a6a24` (`f783e75a`) and `eba90a33` (`cd133f9d`), verified at `cd133f9d7bcff14d47cb37f6b1e802258bd7b2fa`. Every startup code has a hint and a docs anchor. The links use the unversioned site, so they show the latest docs.

**Checks.** At `cd133f9d`: full code review CLEAN (e-7eyn); acceptance approved (e-hn1j), with AC8 met by the tester's run; tester pass (e-jhaz): `guide-coverage` 231, `analyser-output` 246, `missing-source-url` 31, `server-block` 4, `yaml-line` 117, `reader-unchanged` 38 and 7, `declared-source` 30, `declared-source-block` 2, `freeze-guard` 5, module and full verify each 6,403 passed, 0 failed, 1 skipped (the opt-in `LinkTimingSoakTest`). The known Surefire message appeared once in the full verify and did not fail it.

**Reviews.** Six on the branch blocked on 12, 8, 4, 1 and 1 hints, and the last was clean. None found a leak. D13 and then D14 set what could still block. The external review of PR #306 then found 306-1 (P2: the key's path was only in the message, which is no longer printed) and 306-2 (P3: the docs said that no block prints a configured value). Both are fixed (D15, AC17, AC18), and AC18 settles f-ryjr (from 329). The second external review of PR #306 found f-v28m (P2: a source that the startup probe refuses said only its name, for nine causes, and the reason was printed nowhere). It is fixed here (D16, AC19 to AC21), with f-9vw3 and f-ts9f. The code review of that fix found f-9vkn (P2), a residual by the owner's decision (D17): where the path of `base-url` holds a `%` or a non-ASCII character, `Where:` of an interface source says `url`. 333 removes it.

**Red first (AC1)**, on the base code with empty stubs for `RefusalGuide` and `StartupRefusalFailureAnalyzer` (n-4gcv): `RefusalGuideCoverageTest` 230 of 230 failed; `DataPrismConfigurationFailureAnalyzerTest` 237 of 244 failed (the 7 that passed are 3 existing tests, 3 AC4 starts that already leaked nothing, and the code without a hint); the missing `base-url` test in `DataPrismAutoConfigurationTest` failed; `syntaxErrorGivesTheLine` failed; 3 of 6 server IT tests failed. In round 1 the new example row failed on the old examples (15 codes) and the one-file-left-out test failed with nothing left out (n-b7z7). The `tr-TR` locale row, the unknown-profile message row, the orphan name in the `base-url` row and the empty-location `where` assertion were added later and are proven by mutation only.

**Mutations, in a scratch copy.** M1 and M2 fail `RefusalGuideCoverageTest`, and M1 also the analyser row; M3 fails the per-code, sentinel and AC4 tests; M4 fails `syntaxErrorGivesTheLine` and `startupRefuses`; M5 fails `CodeSetFreezeTest`, naming `INVALID_HAZELCAST_TTL`. Beyond M1 to M4 there were 36 single breaks: 35 fail a named test and one survives, returning the hint map mutable, which no production code writes to (n-m4j7).

**Red first and mutations for D15** (n-ym43). 22 of 117 tests in `JsonSourceStartupRefusalTest` and 12 of 38 in `StrictYamlTest` failed first. M6 and 28 more single breaks each fail a named test.

**Red first and mutations for D16** (n-625k). 17 of 30 rows of `DeclaredStartupRefusalTest` and both starts failed first. M7 fails all 17 rows and both starts, and each narrower break fails its rows.

**Deviations.** A third `where` assertion changed in `JsonSourceStartupRefusalTest` (the file-is-not-YAML row), accepted as D9 requires it (n-e1aa). The connector is not on the autoconfigure test classpath, so AC14's analyser row throws the core type from an initializer and the two-file start is a test in `ConfigurationRefusalMessageIT`.

**Sweep (AC15, D12).** The table had a row per startup code (205 with a refused input that was run, 24 read only) and was a scratch file that is not kept, so this list is what remains (n-63bf). 92 hints changed, 72 of them beyond the findings:
- Weaker value not named: `MISSING_PRIVACY_PROFILE`, `MISSING_AUDIT_SINK`, `AUDIT_SINK_BEAN_REQUIRED`, `CASE_AUTHORISATION_CONFLICT`, `CLIENT_ALLOWLIST_CONFLICT`, `MISSING_CLIENT_ALLOWLIST`, `UNSUPPORTED_HAZELCAST_TOPOLOGY`, `MISSING_APPROVAL_QUORUM`, `INVALID_APPROVAL_QUORUM`, `AUDIT_RECORDER_REPLACED_WITH_HMAC_KEY`, `INVALID_CATALOG_SETTING`.
- Following it lost a protection: `UNKNOWN_OVERSIGHT_TOOL`, `FOLLOW_NOT_APPROVAL_GATED`, `UNKNOWN_CAPABILITY`, `EMPTY_ROLE_CAPABILITIES`, `HAZELCAST_TLS_UNSUPPORTED`, `UNSEALED_CLUSTER_STATE`, `LEGACY_OVERSIGHT_STATE`, `SOURCE_MODEL_JACKSON_ANNOTATION`, `JWT_SETTINGS_UNSUPPORTED`, `REIDENTIFICATION_INDEX_DISABLED`.
- Asserts what the server cannot check: `MISSING_SHARED_LINK_LIMITER`.
- The refused value could be the example: `HMAC_KEY_UNRESOLVED`, `AUDIT_HMAC_KEY_UNRESOLVED`, `LINK_KEY_UNRESOLVED`, `CLUSTER_KEY_UNRESOLVED`, `NAME_KEY_UNRESOLVED`, `MODEL_DESCRIPTOR_FILE_NOT_FOUND`, `MODEL_DESCRIPTOR_FILE_UNREADABLE`, `AUDIT_SINK_FILE_UNUSABLE`, `AUDIT_CHECKPOINT_FILE_UNUSABLE`, `AUDIT_JSON_DIRECTORY_UNUSABLE`, `JSON_SOURCE_FILE_UNREADABLE`.
- Relation or other setting not named: `LINK_KEY_SHARED`, `AUDIT_KEY_REUSES_PSEUDONYMISATION_KEY`, `CLUSTER_KEY_SHARED`, `NAME_KEY_SHARED`, `DUPLICATE_CLUSTER_KEY_ID`, `AUDIT_RETIRED_KEYS_REQUIRE_HMAC_KEY`, `RETENTION_REQUIRES_CHECKPOINT`, `AUDIT_FIELD_MAPPING_CONFLICT`, `DUPLICATE_CALLER_CLAIM`, `JSON_SOURCE_SUBJECT_INVALID`, `CORRELATION_PATTERN_NOT_APPLICABLE`.
- The example brought a refusal back: `STDIO_TRANSPORT_UNSUPPORTED`, `STANDALONE_HTTP_ONLY`, `CORRELATION_REQUIRES_HTTP_TRANSPORT`, `JWT_SETTINGS_MOVED`, `MISSING_CALLER_CLAIM`, `RESERVED_CALLER_CLAIM`, `BLANK_ROLE`, `BLANK_SOURCE_NAME`, `INVALID_SOURCE`, `MISSING_HMAC_KEY_REFERENCE`, `MISSING_AUDIT_HMAC_KEY_REFERENCE`, `MISSING_CLUSTER_KEY`, `CLUSTER_KEY_MISMATCH`, `UNSAFE_HAZELCAST_PERSISTENCE`, `MISSING_OPERATOR_SECURITY`, `UNKNOWN_AUDIT_FIELD`, `SOURCE_MODEL_NOT_A_RECORD`.
- Cause or range hidden: `MCP_TRANSPORT_UNAVAILABLE`, `INVALID_CORRELATION_HEADER`, `INVALID_CHAINABLE_FIELD`, `UNSUPPORTED_SOURCE_SETTING`, `SOURCE_HEADER_NOT_ALLOWED`, `INVALID_REQUEST_LIMITS`, `INVALID_LINK_LIMIT`, `INVALID_KEY_RESOLVER_SETTING`, `INVALID_OVERSIGHT_LIMIT`, `INVALID_AUDIT_ROUTING_VALUE`, `JSON_SOURCE_TLS_INVALID`.

The later rounds changed more hint text (four hints in round 3, then `INVALID_CHAINABLE_FIELD`, `INVALID_CLUSTER_MEMBERS` and `CLUSTER_PORT_SHARED`). Cluster property codes were probed through `validateCluster`, not a full start, and the three `SOURCE_MODEL_*` code-shape hints were checked by reading only (n-b7z7).

**For 281's CHANGELOG (AC9).**
1. A refused startup now prints `Refusal: <exception simple name>: <CODE>`, for a connector refusal also `Where: <source and key, or file location, or property>`, then `Set:`, `Example:` and `Read: https://aindriub.github.io/data-prism/configuration/#<code in lower case> (docs/configuration.md)`. The block never prints the exception's message. The four codes that only an application's own code can raise still print a stack trace (D6). A YAML syntax error in a `json-sources:` file ends `where` in `, at or after line N`. For a `json-sources` file, `Where:` also names the key of a duplicate key, an unknown key, or an alias, anchor or tag, for example `Where: .../depot-sources.yaml, key json-sources.customers.timeout`. Keys are shown as written, so do not put data in a key. When the startup check of a declared source refuses with `INVALID_DECLARED_SOURCE`, `Where:` names the source and the part at fault, for example `Where: loans @RequestBody constructor` or `Where: loans startup probe (InvalidMediaTypeException)`.
2. `dataprism.sources.<name>` with no `base-url` refuses `INVALID_SOURCE_URL` instead of a `NullPointerException`.
3. The `UNKNOWN_PRIVACY_PROFILE` message no longer holds the configured value, so the log does not either.
4. Repeated from 329: every connector startup refusal that configuration can reach has a code; the new codes are `JSON_SOURCE_BASE_URL_MISMATCH`, `JSON_SOURCE_PATH_INVALID`, `JSON_SOURCE_TLS_INVALID`, `JSON_SOURCE_TLS_UNUSABLE` and `JSON_SOURCE_FILE_UNREADABLE`; the new public type is `core.refusal.StartupRefusalException extends IllegalArgumentException`; refusals that were `IllegalStateException` or `UncheckedIOException` now have this type; a legacy oversight pause is a `DataPrismConfigurationException` with `LEGACY_OVERSIGHT_STATE`.

**Flake.** `ConfiguredJsonSourcesPackagingIT.packagedServerStartsWithAConfiguredJsonSourceExtensionOnTheLoaderPath`, accepted by the owner (n-nxwn); in `known-flakes.md` and 322.

**Open findings.** In `PLAN.md`, "279 follow-ups".

