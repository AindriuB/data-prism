# 329 — Give every connector startup refusal a code and a type the analyser can find

**Repo:** `.`
**Release:** 0.9.0 (new public exception type and five new codes; must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 328 has merged
**Depends on:** 328 (adds `INVALID_DECLARED_SOURCE` sites in `connectors.rest.declared` that this task re-types; both edit the register)
**Blocks:** 279 (renders the codes and the type added here; both edit `codes.txt` and the register)
**Wave:** 19 (split from 279 on 2026-12-22; read against `main` at 3a92f502 and 328 at a79f3fd1)
**Decisions:** D1 to D5, D8 and D9 below, all decided 2026-12-22 (D9 after review round 1). None is open. D6 and D7 are in 279.
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/refusal/StartupRefusalException.java *(new)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSources.java *(refusal sites only, as for every connector file here)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesInitializer.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesAutoConfiguration.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSource.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonPaths.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/RestSource.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/RestSources.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/OutboundCorrelationHeader.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/TlsSettings.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/MutualTlsRestClients.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/**
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/**Test.java *(new `JsonSourceStartupRefusalTest` and `declared/DeclaredStartupRefusalTest`; elsewhere only assertions on the type or text of a refusal in "Raw refusals")*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/ClusterBackedState.java *(`dataPrismClusterOversightState` only)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/LegacyOversightRefusalTest.java *(new)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(insertions only: the 5 new `startup` codes)*
- docs/plan/design/contract-register.md *(a row for each new code beside the JSON startup rows; the description cell of the five reused rows, `JSON_SOURCE_BASE_URL_INVALID`, `_CONFIG_INVALID`, `_FIELD_INVALID`, `_SUBJECT_INVALID` and `_TIMEOUT_INVALID`, where "Raw refusals" gives them a condition they do not name; and the core type in section 3.5; plus one sentence in the `SOURCE_PATH_NOT_ALLOWED` row, :284, for f-d4xs; and the `INVALID_SOURCE_NAME` row, for D9 (a))*

## Goal
Some connector refusals have no code, and none of them has a type the auto-configuration can recognise, so each prints a Java stack trace. Give each one a code and a shared exception type in core. Then 279 can render them like every other startup refusal.

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, section 3 (binding): what a refusal must say, and that it never echoes a secret.
- **Codes in scope.** Of the 220 `startup` lines in `freeze/codes.txt`, these are raised with a type the analyser cannot find:
  - 28 only from the connector: 17 `JSON_PATH_*` and 6 `JSON_SOURCE_*` as `IllegalArgumentException`; `DUPLICATE_JSON_SOURCE` and 4 declared-source codes as `IllegalStateException`.
  - 7 more that the auto-configuration raises correctly and the connector does not: `INVALID_CORRELATION_HEADER`, `INVALID_REQUEST_LIMITS`, `MODEL_DESCRIPTOR_RESOLVER_REPLACED`, `INVALID_SOURCE_DESCRIPTION` and `INVALID_CHAINABLE_FIELD` (configured JSON sources); `INVALID_SOURCE_TIMEOUT` and `INVALID_SOURCE_URL` (declared sources).
  - 8 of the 9 codes of core's `StrictYaml`, which a `json-sources:` file can raise. The ninth, `LEADING_ZERO_CONFIG_NUMBER`, it cannot.
  - `LEGACY_OVERSIGHT_STATE`, thrown inside `ClusterBackedState.dataPrismClusterOversightState` (:184) and not translated.
- The connector does not depend on the auto-configuration, so its refusals need a type in core. Precedent: `LinkConfigurationException` (`extends IllegalArgumentException`, has `code()`).
- `DeclaredSourcesRegistrar.invokeProbe` (:400-416 on 328) catches `IllegalStateException` by message prefix and rethrows it. It must catch the new type, or a probe's `SOURCE_HEADER_NOT_ALLOWED` becomes `INVALID_DECLARED_SOURCE`. `DeclaredSourceRefusal.atCall` (`SourceCallRefusedException`) stays as it is.
- `declared/RuntimeRefusalTypeTest.java:73,77` pins the exact type `IllegalStateException` for a probe refusal; it changes with D2.
- Two tests outside this task's Owns must stay green unchanged:
  - `ConfiguredJsonSourcesPackagingIT.java:104` (server; 279 changes it) looks for `has no path`, `has no timeout` or `has no model-version` in the raw output of a file that also has an `http` `base-url`. Keep those words in the messages, and keep checking for missing keys before the scheme.
  - `RestSourcesYamlCharacterisationTest` (integration tests) pins the simple name `IllegalArgumentException` for `RestSources.fromYaml`, its `tls:` block included. Translate in the `json-sources:` reader, not in code that `fromYaml` shares.
- Until 279 merges, these refusals still print a stack trace, now with a code. Nothing gets worse in between.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## Raw refusals to code
None shows a value, a URL, a store path or a cause. "Rows" counts the test rows of AC2, one per condition; they sum to 24.

| Condition in a `json-sources:` file or its location | Rows | Today | Code |
|---|---|---|---|
| `base-url` missing, not http(s), without a host, or http where https is needed; http beside a `tls:` block in another file | 5 | `RestSources.java:166`, `RestSource.java:45,49,53`, `ConfiguredJsonSourcesInitializer.java:165` | `JSON_SOURCE_BASE_URL_INVALID` |
| `base-url` differs from `dataprism.sources.<name>.base-url`. The fix is to make the two match. The message repeats neither URL. | 1 | `ConfiguredJsonSourcesInitializer.java:256` | **new** `JSON_SOURCE_BASE_URL_MISMATCH` |
| `path` missing, without `{subject}`, or with two | 3 | `RestSources.java:166`, `RestSource.java:56,62` | **new** `JSON_SOURCE_PATH_INVALID` |
| `timeout` zero; negative | 2 | `RestSource.java:66` | `JSON_SOURCE_TIMEOUT_INVALID` |
| `model-version` missing; file is not YAML; its root is not a mapping | 3 | `RestSources.java:166`, core `StrictYaml.readMapping` | `JSON_SOURCE_CONFIG_INVALID` |
| `subject-json-path` missing | 1 | `RestSources.java:166` | `JSON_SOURCE_SUBJECT_INVALID` |
| a classification, a namespace or an action that does not exist | 3 | core `StrictYaml.enumValue` (quotes the value), from `ConfiguredJsonSources.java:400-416` | `JSON_SOURCE_FIELD_INVALID` |
| a `tls:` key missing; a store path that cannot be parsed; `tls:` in two files | 3 | `RestSources.java:157,166`, `ConfiguredJsonSourcesInitializer.java:155` | **new** `JSON_SOURCE_TLS_INVALID` |
| the named environment variable is not set; a store cannot be loaded | 2 | `TlsSettings.java:40`, `MutualTlsRestClients.java:62` (prints both store paths) | **new** `JSON_SOURCE_TLS_UNUSABLE` |
| the file cannot be read | 1 | `ConfiguredJsonSourcesInitializer.java:142`, `ConfiguredJsonSources.java:108` | **new** `JSON_SOURCE_FILE_UNREADABLE` |

`RestSources.java:77,83,93,116,118` are reached only through the public `RestSources.fromYaml`, which no property reaches. They stay raw and are listed in the Outcome.

`RestSource` and `TlsSettings` keep plain argument checks for Java callers; the JSON reader refuses first, with the code.

## Decisions (all decided 2026-12-22)
D1, D3 and D4 by the owner; D2, D5, D8 and D9 by the orchestrator under the owner's delegation.

| | Decided | Why, and what was rejected |
|---|---|---|
| D1 | Split from 279. This task first, then 279. | This changes behaviour at about 60 sites; 279 is a row of text for every code. |
| D2 | The type is `core.refusal.StartupRefusalException extends IllegalArgumentException`, with `code()` and no cause. The few `IllegalStateException` sites change type. | Released callers that catch `IllegalArgumentException` keep working. `extends IllegalStateException` breaks them and 63 test assertions. `DataPrismConfigurationException` would make the connector depend on the auto-configuration. |
| D3 | Five new codes, as in the table; every other condition reuses a code. | A code per condition: about 20 frozen codes with few distinct remedies. The mismatch has its own code because its fix differs. |
| D4 | The type carries a separate `where`: the source name and key, cut to 64 characters by `StrictYaml.shown`. 279 prints it. | A file can hold many sources, and 279 stops printing the message. Printing the message could show a value. |
| D5 | The 8 `StrictYaml` codes are translated in the connector. | Core's public readers keep the type that `docs/configuration.md:75` documents. Changing `StrictYaml` also changes six public readers and their pinned tests. |
| D8 | Where no single source is at fault (a file that cannot be read or parsed, or its `tls:` block), `where` holds the file's location exactly as `ConfiguredJsonSourcesInitializer.describe()` shows it, then the `tls:` key if there is one. A direct caller of the public reader has no location, so `where` is empty there. | Nothing: with several files the operator cannot tell which one failed once 279 stops printing the message. The raw location: it can hold a credential, which `describe()` already removes. |
| D9 | Settled after the review of 71e2ead3. (a) A `json-sources:` name that Spring cannot use as a property name (`my_source`, `Customers`, `a b`, `-a`) is refused with `INVALID_SOURCE_NAME`, the code that OD-C18 (c) gives such a name. Only names that already fail to start change; a name that starts today still starts. (b) Where a refusal concerns a global property, `where` holds the property's name. The source name and the key are each cut to 64. (c) A shown file, classpath or plain path over 64 characters keeps its end, not its start, and marks the cut. (d) A location that is not `file:` or `classpath:` and holds `://` anywhere but after a leading scheme is `<location not shown>`. (e) A store that cannot be loaded is named in `where` as `tls.key-store` or `tls.trust-store`. (f) A blank declared source name gives the class name in `where`; a class name over 64 keeps its end. | (a) The whole OD-C18 grammar here: it would refuse names that start today, for JSON sources alone; it needs its own task. (c) As D8 first had it: two files in one deep directory look the same. (d) As before: a remote path inside quotes is shown, and it can hold a token. (c) to (f) in 279: it does not own these files. |

## Acceptance
- [ ] AC1 Tests are written first and fail on the base commit; the Outcome names them. In a scratch copy, `invokeProbe` catching the old type fails a named row of AC2.
- [ ] AC2 One row per connector startup code in Context (35), per `StrictYaml` code a JSON file can raise (8) and per condition in "Raw refusals" (24): the start fails with exactly the core type, the expected `code()`, no cause, and no planted value in the message. The mismatch row plants a value in both URLs. Where the refusal concerns one source, `where` holds the source name and key as D4 says; otherwise it holds the location as D8 says, and the unreadable-file row uses a location with a planted credential that must not appear.
- [ ] AC2b Eleven more rows, from the review of 71e2ead3, each asserting what AC2 asserts. JSON sources: a name with an underscore and one with an upper-case letter (`INVALID_SOURCE_NAME`); a location whose port is over 65535 (`JSON_SOURCE_FILE_UNREADABLE`); a malformed `subject-json-path` holding a planted value; a trust store that cannot be loaded (`tls.trust-store`; the existing row gives `tls.key-store`); two files in one directory whose path is over 64 characters, where `where` ends with the failing file's name; a remote location in double quotes with a planted path. Declared sources: an unparseable `contentType` and an unparseable `accept`, each with a planted value (`INVALID_DECLARED_SOURCE`); a refused subject header name (`where` is the source name); a blank name (`where` is the class name). Each fails at 71e2ead3 except the subject header row, which a mutation proves.
- [ ] AC3 Every connector refusal that configuration can reach is coded. The Outcome lists each `new IllegalArgumentException(` and `new IllegalStateException(` left in `data-prism-connectors-rest/src/main`, with why configuration cannot reach it at startup.
- [ ] AC4 `LEGACY_OVERSIGHT_STATE` at startup is a `DataPrismConfigurationException` with that code.
- [ ] AC5 `codes.txt` gains exactly the 5 new `startup` codes. The register has a row for each, describes every condition "Raw refusals" gives a reused code, names the core type in section 3.5, and its `SOURCE_PATH_NOT_ALLOWED` row says it also covers the record route and configured JSON sources (f-d4xs). Its `INVALID_SOURCE_NAME` row says that declared sources raise it for the whole grammar, and configured JSON sources only for a name Spring cannot use.
- [ ] AC6 The Outcome gives, for 281's CHANGELOG, the new codes and the exception-type change.
- [ ] AC7 `./mvnw -B -pl data-prism-core,data-prism-connectors-rest,data-prism-spring-boot-autoconfigure,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.

## Checks
- `connector-refusals` test — AC2, AC2b, AC3
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest='JsonSourceStartupRefusalTest,DeclaredStartupRefusalTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*StartupRefusalTest.xml`
  min-passing: 78  max-skipped: 0
  (JSON sources 61 = 29 codes (17 + 6 + 1 + 5 shared) + 8 `StrictYaml` + 24 raw conditions; declared sources 6 = 4 + 2 shared; 61 + 6 = 67. AC3 is the 24. The fifth new code splits a row, 6 = 5 + 1, so it adds none. AC2b adds 11 = 7 JSON + 4 declared; 67 + 11 = 78.)
- `legacy-oversight` test — AC4
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=LegacyOversightRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*LegacyOversightRefusalTest.xml`
  min-passing: 1  max-skipped: 0
- `raw-refusals-left` read — AC3
  how: the reviewer greps both constructors in the connector's `src/main` and compares each hit with the Outcome's list.
- `register-freeze-and-outcome` read — AC5, AC6
  how: the reviewer reads the register, `codes.txt` (220 + 5 = 225 `startup` lines) and the Outcome against "Raw refusals" and D3.
- `red-first-and-mutation` read — AC1
  how: the Outcome shows the new rows failing first and the `invokeProbe` mutation failing a named row.
- `module-verify` command — AC5, AC7
  run: `./mvnw -B -pl data-prism-core,data-prism-connectors-rest,data-prism-spring-boot-autoconfigure,data-prism-architecture -am verify`
- `full-verify` command — AC7
  run: `./mvnw -B verify`

## Out of scope
- The guide, the rendered text, the second analyser, `docs/configuration.md` and the server tests (279).
- The 4 `SOURCE_MODEL_*` freeze lines, and the missing `base-url` in `dataprism.sources.<name>` (279).
- Changing any refusal code's name or meaning, other than giving a raw refusal its first code.
- Runtime (call-time) refusals sent to MCP clients.
- Refusing a source name that starts today (the rest of OD-C18 (c)), and the scalar anchor that core's `StrictYaml` accepts (f-d2n9). Each needs its own task.
- `JSON_PATH_MIXED_ARRAY_SHAPE` naming a bare step (f-hd80) and the unused constants in `ConfiguredJsonSources` (f-abh4).

## Outcome
Landed 2026-12-22 as merge `f13b1168`, verified at `8c0a260102d1b64c0ab3f1337ff100a9c6696082`. Every connector startup refusal that configuration reaches is now a coded `core.refusal.StartupRefusalException` with `where` and no cause, and `LEGACY_OVERSIGHT_STATE` is a `DataPrismConfigurationException` (n-aq58). D9 and AC2b were added on `main` after the branch was cut. It took one fix round (71e2ead3, then 8c0a2601).

**Checks.** At `8c0a2601` (e-caej): `connector-refusals` 85 passed, `legacy-oversight` 1 passed, full verify 5,824 passed with 1 opt-in skip. Module verify and full verify passed, each with one Surefire `kill self fork` message that did not fail the run (n-1wm7).

**Red first and mutations (AC1, AC2b).**
- Before the fix, on base `d8108187` plus only the new core type, all 69 tests of `JsonSourceStartupRefusalTest` and `DeclaredStartupRefusalTest` failed (wrong type, or a planted value in the message), and `LegacyOversightRefusalTest` failed with `LegacyOversightStateException` (n-2ch1). The `UNSUPPORTED_CONFIG_YAML` row first failed only because a scalar anchor is accepted; its fixture was changed to a mapping anchor and it failed again on the base. `otherRefusals` then stopped at its first row, so its later rows were not each seen red.
- Acceptance review (e-j85v): the head's test set run on the base with only the new core type gives 84 of 85 failing. The one pass is the guard `digitFirstNameStillStarts`.
- Mutation in a scratch copy, `invokeProbe` catching `IllegalStateException` by prefix as before: 1 of 7 failed, the row `SOURCE_HEADER_NOT_ALLOWED` from the probe (n-2ch1).
- Round 1 (n-1wm7): 11 new or changed rows failed at `71e2ead3` before any source change: the 7 new JSON rows, the existing TLS store row (now `tls.key-store`), and the unparseable `contentType`, unparseable `accept` and blank name declared rows. The refused subject header name row passed there; calling `checkSubjectHeaderName` without `aboutSource` fails that row alone (1 of 85). `otherRefusals` is now one parameterized case per row. `ConfiguredJsonPathKeysTest.subjectRefusals` changed because it pinned the echo of `subject-json-path`.

**Raw constructors left in `connectors-rest` `src/main` (AC3; n-3kwx, updated by n-470t).**
- `RestSource.java:45,49,53,56,62,66`: the JSON reader checks each first (`checkTransport`); for declared sources the settings and path checks already exclude them.
- `OutboundCorrelationHeader.java:50`: configuration reaches it, but each startup caller translates it (`ConfiguredJsonSources.read`, `DeclaredSourcesRegistrar.restSource`); `RestSources.fromYaml` keeps the plain type.
- `RestSources.java:77,83,93,116,118`: only the public `fromYaml`, which no property reaches.
- `RestSources.java:157,165,169`: shared with the JSON reader, which refuses those conditions first.
- `TlsSettings.java:29,37,40`: the JSON reader refuses first.
- `TlsSettings.java:59`: the variable unset between construction and build; a JVM environment does not change.
- `HttpInterfaceDataSourceAdapter.java:78,80`: per call.
- `DeclaredSourcesRegistrar.java:530`: the request body builder; the startup probe turns it into `INVALID_DECLARED_SOURCE`, otherwise per call.

**Judgement calls (n-1dx7).** `where` cuts the name and the key to 64 each. `INVALID_REQUEST_LIMITS`, `MODEL_DESCRIPTOR_RESOLVER_REPLACED` and the global `INVALID_CORRELATION_HEADER` use the property name; declared static header and probe refusals use the source name only. An upper-case scheme in a declared `base-url` was already refused by `RestSource` with no code and is now `INVALID_SOURCE_URL`. `JSON_PATH_NULL_KEY` is tested by calling the parser, since YAML cannot produce a null key. Type or text assertions changed in `ConfiguredJsonJavaFirstEngineTest`, `ConfiguredJsonSourceFilesTest`, `ConfiguredJsonSourcesAutoConfigurationTest`, `ConfiguredJsonSourcesTest` and `RuntimeRefusalTypeTest`.

**Decision (n-a8c2).** D9 settled f-grx0, f-33xc, f-9vjt, f-8rhn and f-28c8 under the owner's delegation. f-2tep, f-gxpq, f-ce3c and f-f5tw joined the round because AC2, AC3 and D8 already asked for them, and f-9vjt, f-8rhn and f-28c8 because 279 prints `where` and does not own these files.

**CHANGELOG line (for 281)** (AC6; n-y66z and n-470t). "Every connector startup refusal that configuration can reach now has a code, and its message begins with it. New codes: `JSON_SOURCE_BASE_URL_MISMATCH`, `JSON_SOURCE_PATH_INVALID`, `JSON_SOURCE_TLS_INVALID`, `JSON_SOURCE_TLS_UNUSABLE` and `JSON_SOURCE_FILE_UNREADABLE`. New public type `core.refusal.StartupRefusalException extends IllegalArgumentException`. Refusals that were `IllegalStateException` (a duplicate source, `tls:` in two files, plaintext beside `tls:`, a base-url mismatch, an unreadable file, request limits, a replaced descriptor resolver, declared-source refusals, `MutualTlsRestClients.build`) or `UncheckedIOException` (`ConfiguredJsonSources.fromYaml` on a file that is unreadable or not YAML) now have this type. A `json-sources:` name that Spring cannot use as a property name is refused with `INVALID_SOURCE_NAME`, a failure to open a location with `JSON_SOURCE_FILE_UNREADABLE`, and a declared media type that cannot be parsed with `INVALID_DECLARED_SOURCE`. A legacy oversight pause at startup is a `DataPrismConfigurationException` with `LEGACY_OVERSIGHT_STATE`. Messages no longer show an unknown enum value, the TLS environment variable name, the store paths, the URL scheme or a refused `subject-json-path`."

**Open findings.** f-6e7a, f-q4c0, f-3w5h and f-pmtt are in 330, f-643c in 331 and f-d2n9 in 332. f-ryjr (NOTE) has no brief and is in `PLAN.md`.
