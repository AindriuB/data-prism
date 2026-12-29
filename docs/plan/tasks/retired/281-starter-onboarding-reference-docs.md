# 281 — Update the reference docs: mandatory versus optional, the path grammar, the 0.9 migration notes and the changelog

**Repo:** .
**Release:** 0.9.0
**Depends on:** 213, 261, 273, 275, 276, 277, 278, 279, 280, 331, 332, 333, 334, 335, 354, 381, 382, 383, 384, 402, 403, 404, 405
**Owns:**
- docs/configuration.md
- docs/migration-0.9.md
- docs/architecture.md
- docs/protect-your-own-api.md
- docs/tools.md
- docs/extending.md
- docs/operations.md
- mkdocs.yml
- CHANGELOG.md
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ConfigurationMetadataDocumentedTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/EmptySettingRefusalTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/DefaultedSettingsConfigurationTest.java

## Goal
Bring the reference pages into line with what 0.9 has changed so far, in one pass. Say in `docs/configuration.md` which settings are mandatory and which are optional, replace the retired JSON grammar, and write the 0.9 migration page and the `[Unreleased]` changelog. Upgraders from 0.8 meet more than ten new startup refusals, and today no page lists them.

## Context
Read at ffbc0acf (`main`). Find a place by its section name. All dependencies are merged. The brief is long because the table replaces some forty Outcomes to search.
- The texts stand in the Outcome of each retired task file, `docs/plan/tasks/retired/<id>-*.md`. Read the Outcome only. The rig notes that the Outcomes of 273 and 275 to 277 cite (`n-mvnt`, `n-tsyc`, `n-t1tt` and others) are not in the rig store of this host; the table names what replaces them.
- Where the merged code and an Outcome differ, the code wins and your Outcome says so.
- 405 merged after this brief was read: it edited the introduction of "Scrub and validation refusals", "A refused source is withheld" and the rows `TOO_DEEP` and `SOURCE_TREE_TOO_LARGE` in `docs/tools.md`, and boundary 2 in `docs/architecture.md`. Keep what it says about the whole call.
- `docs/migration-0.8.md` is the shape of the migration page. A new page has its own front matter (`title`, and a unique `description` of at most 155 characters), so `docs-site/page-meta.yml` does not change (`CONTRIBUTING.md`, "Docs site").
- `ConfigurationMetadataDocumentedTest` finds the `Default` column by its name, so a further column needs no change of the parser (read, not run). It refuses a key that stands in two tables whose first header is `Property`: write the mandatory set as a paragraph or list.
- `RefusalGuideCoverageTest` wants the text of a hint word for word in its index row.
- Other pages link to headings of `docs/configuration.md`, and 282 will link to "Defaults and derived settings", "Topology" and "Auto-configured beans". Keep the headings, or change the links that you own.
- `docs/conventions.md`: British spelling, plain prose. No task number, finding id or decision id in the changelog or the migration page. One entry for each change a reader sees, not for each task.

**What you may change in the shared files**

| File | Only |
|---|---|
| `docs/configuration.md` | everything but the startup refusal index, of which only the rows `FORBIDDEN_PRIVACY_OVERRIDE` and `MISSING_METRICS_SINK` |
| `docs/architecture.md` | in "How they talk", the JSON grammar in the Deployment paragraph and the breaker in the Concurrency paragraph |
| `docs/protect-your-own-api.md` | the two quoted refusals (AC13) |
| `docs/tools.md` | the rows of AC8, AC9 and AC16 and the introduction of "Scrub and validation refusals" |
| `docs/extending.md` | one breaker note at the first mention, "A 404 is "no data"", in the section on `@DataPrismSource` |
| `docs/operations.md` | the `dataprism.privacy.source.withheld` row |
| `mkdocs.yml` | one `nav` and one `llmstxt` line for the new page; a site check compares the two lists |
| `RefusalGuide.java` | the `FORBIDDEN_PRIVACY_OVERRIDE` hint |
| `ConfigurationMetadataDocumentedTest` | a parser change, only if a table needs it; no rule gets weaker |
| `EmptySettingRefusalTest`, `DefaultedSettingsConfigurationTest` | new tests or rows for AC20 and AC2 |

**What is wrong on `main` now**

| Page, section | Wrong |
|---|---|
| configuration, introduction | the auto-configuration is "planned" and the manual wiring stands in for it |
| configuration, "Supported modes" | the server has "initially Java-first REST adapters only" |
| configuration, "`dataprism.*` vocabulary" | "`Required` means required in every protected HTTP deployment unless a row says otherwise"; "the complete V1 vocabulary", though `dataprism.identity.resolver` and `dataprism.json-sources` have no row |
| configuration, "Strict keys in YAML configuration files" | `nested-catalogues` as a key; a file that is not YAML is only "could not be read" (a JSON source file has `JSON_SOURCE_CONFIG_INVALID`); check the sentence on messages that repeat a value against 329 |
| configuration, "Defaults and derived settings" | the "Still required" paragraph leaves out the JWT settings, the writer id, `role-sources` and the beans of AC1 |
| configuration, "Dropped list entries" | promises the code for every gap (AC20) |
| configuration, "Java-first now; …" and `config-location` | `nested:`, `nested-catalogues:` and a `subject-json-path` that is only a bare name, all refused since 275; the mode is described for the server only; `path` has "exactly one `{subject}` segment", though `?id={subject}` and `/Customers('{subject}')` are accepted (f-wncp) |
| architecture, Deployment paragraph | the same retired grammar, and "no dotted path, no JSONPath" |
| protect-your-own-api, "The identity resolver" and "Prove it fails closed" | both quoted refusals are of the old format |
| tools, `NO_SOURCE_DATA` and the introduction of "Scrub and validation refusals" | leave out a refusal before sending and a refusal at a size cap |

**The mandatory set, read from the code**

| Setting | Refusal | Test on `main` |
|---|---|---|
| `spring.security.oauth2.resourceserver.jwt.issuer-uri` / `.audiences` (`jwk-set-uri` is optional) | `MISSING_JWT_ISSUER` / `MISSING_JWT_AUDIENCE` | `DefaultedSettingsConfigurationTest` |
| `dataprism.security.caller-claims.principal`, `.roles`, `.investigation` | `MISSING_CALLER_CLAIM` | the same, for `principal` only |
| `dataprism.security-policy.purposes` / `.roles` | `EMPTY_PURPOSE_LIST` / `MISSING_ROLE_POLICY` | the same for `purposes`; none for `roles` |
| `dataprism.security-policy.role-sources`, for each role with a tool | `MISSING_ROLE_SOURCES` | `RoleSourcesConfigurationTest` |
| case authorisation: `case-authorisation: token-trusted` or a `CaseAuthorizer` bean | `MISSING_CASE_AUTHORIZER` | `DefaultedSettingsConfigurationTest` |
| client allowlist: `allowed-clients`, `client-allowlist: unrestricted` or a `ClientAllowlist` bean | `MISSING_CLIENT_ALLOWLIST` | `SecurityWiringTest` |
| `dataprism.privacy.hmac-key`: `key-id` and one reference | `MISSING_HMAC_KEY_REFERENCE` | `DefaultedSettingsConfigurationTest`, for `key-id` |
| `dataprism.audit.sink` | `MISSING_AUDIT_SINK` | the same |
| `dataprism.audit.writer-id`, unless `spring.application.name` is set | `MISSING_AUDIT_WRITER` | the same |
| `dataprism.identity.resolver` or a bean, only with two or more sources or an orchestrator of your own | `MISSING_IDENTITY_RESOLVER` | `ConfiguredIdentityResolverTest` |
| beans, not settings: a source, and an `HmacKeyReferenceResolver` (the packaged server brings one, the starter does not) | `MISSING_SOURCE_ADAPTER`, `MISSING_KEY_PROVIDER` | `DataPrismContractValidatorTest`, `ServerStartupTest` |

Mandatory only below a choice: `file-path` with `hash-chained`, the cluster settings with `embedded`, the settings of an enabled surface, and `base-url` and `timeout` of each named source. Say "with X" there, not "mandatory".

## Source lines
B Breaking, A Added, C Changed, R Removed, F Fixed: the section of `[Unreleased]`. M: it needs a place on the migration page. "Outcome" is the quoted or named paragraph there.

| Task | What it leaves | Where | Text |
|---|---|---|---|
| 273 | any `dataprism.security.jwt` key refuses (`JWT_SETTINGS_MOVED`); `jws-algorithms` and `public-key-location` refuse (`JWT_SETTINGS_UNSUPPORTED`); a cluster setting or your own `PrivacyCluster` needs an explicit `topology: embedded` (`CLUSTER_SETTINGS_IGNORED`) | B, M | Outcome, "Breaking" |
| 273 | the defaults and derived settings; the auto-configured JWT decoder and when it steps aside; the starter loads last; the resolver rules of AC6 | C, M | Outcome; "Defaults and derived settings" and "Load order" |
| 273 | `MISSING_CLUSTER_TOPOLOGY` / `DefaultContextOrchestrator.sourceCount()` | R, M / A | Outcome |
| 275 | fields keyed by restricted JSONPath, bare names still work; `nested:` and `nested-catalogues:` refuse; the `JSON_PATH_*` codes | C; B, R, M; A | Outcome; `docs/protect-your-own-api.md`, "A nested response", has the rule for a catalogue whose API sends an object or an array |
| 276 | the security chains, the caller-context extractor and the metrics bean; a host with no chain of its own needs a JWT everywhere but health; `/` or a `*` in `http.path` refuses; `MISSING_MCP_SECURITY`; excluding the starter takes four classes (older notes say two or three) | A, C, B, M | Outcome; "Auto-configured beans" and "Load order" |
| 277, 323 | the starter brings `data-prism-connectors-rest`, inert until `config-location` is set; that key works from `application.yaml`, as a value or a list; `JSON_SOURCES_NOT_SERVED` where it is set and not served, for example through `@PropertySource` | A, C, M | both Outcomes; the index row |
| 278 | `@DataPrismSource`, its two routes, `@JsonAlias` for other names, four codes | A | Outcome, "For 281's docs and CHANGELOG" |
| 279 | the four numbered points; the format of the refusal block | C, M | Outcome, "For 281's CHANGELOG" |
| 280 | the starter brings a Micrometer registry and no Actuator; three examples, not published | C, A, M | Outcome |
| 325 | word for word | C | Outcome, "Suggested CHANGELOG line" |
| 326 | a refusal before sending is a `REFUSED` with its code, audited, and never counts toward a breaker | C | Outcome; add `SOURCE_SUBJECT_NOT_ALLOWED` (327) |
| 327, 328 | word for word, one line each | C | Outcome, "CHANGELOG line (for 281)" |
| 329 | five codes, `StartupRefusalException`, what changed its type, what messages no longer show | A, C, M | Outcome; 334 widens `JSON_SOURCE_PATH_INVALID` |
| 330 | three declarations that now refuse, and clearer JSON source refusals | B, C, M | Outcome |
| 331 | the name grammar, the label cap of 64, the removed gauge, method and WARN; what a rename changes; the custom `ValueTokenSource` | B, R, M | Outcome, three paragraphs (f-sa0k in the third) |
| 332 | an anchor on a scalar refuses | B, M | Outcome |
| 333 | word for word; two texts for `docs/configuration.md` (AC12) | C, M | Outcome, "For 281" and the two paragraphs after it |
| 334 | word for word, the longer line under this table | B, M | here |
| 335 | word for word | B, M | Outcome, "For 281" |
| 336, 338, 340 | page links and truncation, as one change: over a per-source cap, a source is cut and marked `_truncated` with a `next`, while links are on; new components of `RequestLimits` and `SourceResult`; `IssuedLink.namespace` may be null | A | Outcome of 338 and 340. The line of 336 ("nothing issues it") is out of date |
| 340 | one source over its caps that cannot be cut is refused alone, not the whole call, also with links off | C, M | Outcome, "Migration line" |
| 337 | permits for a number of items; a limiter that does not override the new method refuses more than one; stop every 0.8 member before the first 0.9 one | A, M | Outcome |
| 339 | `describe_entity_model` and its codes; a role that already has the capability can call it | A, M | Outcome |
| 341, 342 | `get_entity_contexts`, its capability and metrics; a batch with more text than one scan reads is cut | A, M | Outcome of 342, and the metrics and the cut from 341. See "Two lines that must agree" |
| 343 | `ContextOrchestrator.followBulk`, `FOLLOW_BULK`, metrics, two audit codes; changed records | A, M | Outcome. Do not say that a tool serves it, unless 344 has merged |
| 355, 356 | an audit entry over 4 MiB: the call answers `AUDIT_ENTRY_TOO_LARGE` with no data and a reduced entry is written; withheld sources and links are counted after the audit write | A, C | both Outcomes, one entry. The key is 359's |
| 373, 378, 379, 380 | the comparison reads JSON sources, nested values, lists, numbers and booleans, with exact numbers; `PARTIAL_OVERLAP`; `identity` shows only own, compared values; what a custom correlation service or engine must do | F, C, M | the "For 281" texts, as one change. Later ones win: 378 over the "root text fields" of 373, 379 over reading as a double, 380 for `fieldsFor(sourceKey, namespace)` |
| 379, 403 | tokens, hashes and ids of numbers use one plain form; the read budget counts one number once; a sensitive number refuses every written form of itself; a followed number is sent without an exponent | B, C, M | both Outcomes. 403 wins over "also prohibits its plain form" and over keys "as the source sent it". State limits 1 to 5 of 403 beside "every written form" |
| 374 | a case id with `\|` or a lone surrogate refuses | B, M | Outcome (its note `n-zvjn`; an older note lacks the surrogate) |
| 375 | three keys that nothing reads refuse | B, M | Outcome |
| 381, 404 | empty settings and sections, an emptied tool list, dropped list entries | B, M | both Outcomes. 404 closes the gap that 381 left: do not repeat it |
| 382 | `sources` in `compare_entity_sources` | A | Outcome |
| 383 | the cap of 67,108,864 units; the row of AC16 | B, M | Outcome |
| 384 | an application `ToolAdmission` or `OversightPolicy` bean refuses, a guarded bean in a parent context too; what to mock instead | B, M | Outcome |
| 401 | Spring Boot 4.1.4 | Security | there already: keep it |
| 402 | a real description that names another source refuses; refusal paths start at `$` | B, C, M | Outcome |
| 405 | a value that a configured JSON source declares sensitive is refused in every other source of the call; `ScrubbingEngine.prohibitedValues` and `RAW_VALUES_UNKNOWN`; a configured response over the read caps refuses the whole call | Security, C, M | Outcome, "Lines for 281", word for word |

The line of 334, word for word: "A configured JSON source whose `path` is not a path under its `base-url` now refuses startup with `JSON_SOURCE_PATH_INVALID`: one that names a scheme or a host, even the host of `base-url`; one with `{subject}` after a `#`, inside other braces or beside a second `{variable}`; and one with no leading `/` that would be glued to the last segment of `base-url`. Before, a full URL replaced `base-url`, so the subject id went to that host, in plain HTTP too. `RestSource` refuses the same paths with an `IllegalArgumentException`, also through `RestSources.fromYaml`. Start `path` with `/`, and put the host in `base-url`."

**Two lines that must agree**
- 342 tells a custom `ToolAdmission` to override the five-argument `admit`; 384 refuses such a bean in a Spring application. So the advice is only for plain Java and for an application that builds its own `HttpTransport`.
- 379 says what a rolling upgrade does to the read budget; 337 and 335 say to stop all members first. The page tells the reader to stop them all, and does not describe a rolling upgrade as an option.

**Not this task's lines**
- 350 and 354 (`role-sources`, `SourceGrant`, the removed constructors, `SourceVisibility`): 358 writes them, though both Outcomes say "for 281". The mandatory list of AC1 names the setting all the same.
- 362 (the prompt stop): its line stands in 349.
- 274, 351, 352, 353, 360, 361, 363 to 372, 376, 377, 385 and 400 leave no line.

## Settled with this brief as (a) (orchestrator, 2026-12-29; the owner may still change them)
- **OD-281-1: a mandatory row with no refusal test.** AC2 asks for a test "that already exists". `roles` has none, and `caller-claims.roles` and `.investigation` were not found to have one. (a) Add three rows to `a_security_decision_is_still_required`, which must pass on the unchanged code. (b) Name them in the Outcome as untested.
- **OD-281-2: 350-1, a gap that refuses without the code.** (a) Correct the sentence and pin the behaviour with a test. (b) Change `EmptySettings` so that every gap has the code: a code change, in a class that 345 edits next. (c) The sentence only.

## Acceptance
- [ ] AC1 The group table and the property reference each say, per key, whether it is mandatory (no default; startup refuses without it) or optional, with its default or derivation. A short paragraph above the tables lists the mandatory set in one place, with the two decisions on case authorisation and the client allowlist and the beans that a starter application supplies.
- [ ] AC2 Every mandatory row is checked against the code by a refusal test that already exists, or by a row of OD-281-1. The Outcome maps each row to its test.
- [ ] AC3 The JSON section states the restricted JSONPath grammar: what is allowed, what is refused and with which codes, the exactly-one-path coverage rule, the limits (15 steps, 64 object positions, no object in an array of arrays), `subject-json-path` and chainable fields, which `path` templates are accepted, and how to use it from the starter and from the server, where it stays opt-in through `-Dloader.path`. The paragraph in `docs/architecture.md` matches it. Neither page teaches a retired key.
- [ ] AC4 `docs/migration-0.9.md` exists, is in `nav` and `llmstxt`, and has a before-and-after example for each breaking change of the table, including the retired `MISSING_CLUSTER_TOPOLOGY` and the rule that cluster settings need an explicit `topology: embedded`.
- [ ] AC5 "Topology" and the migration page state the cost of the single-node default: replicas with no `dataprism.hazelcast` settings each run alone, so read budgets, link limits and pseudonym state are per replica, not shared. They name the startup WARN for Kubernetes. The text does not suggest that the pseudonyms themselves differ between replicas with the same key.
- [ ] AC6 `[Unreleased]` has Added, Changed, Removed (`MISSING_CLUSTER_TOPOLOGY`) and Breaking entries for 273 to 280 and 325 to 329, including that the examples are not published. Added has `DefaultContextOrchestrator.sourceCount()` (`@since 0.9`). Changed has the rules that, with a defaulted resolver, a custom `ContextOrchestrator` refuses startup, and so does a context with no `ContextOrchestrator` at all ("no ContextOrchestrator found (usually: no data source is configured)"), until a resolver or an explicit `pass-through` is configured.
- [ ] AC7 `ConfigurationMetadataDocumentedTest` passes with no rule weakened. The strict site build and every `docs-site/hooks/check_*.py` pass.
- [ ] AC8 (f-n706, f-d4xs) `NO_SOURCE_DATA` and the introduction of "Scrub and validation refusals" say that, when no source returned a record, the call carries the first scrub refusal's code, else the first validation refusal's, else the first size-cap refusal's (340), else the first code of a source refused before sending. The tables there have a row for `SOURCE_PATH_NOT_ALLOWED`, `SOURCE_HEADER_NOT_ALLOWED` and `SOURCE_SUBJECT_NOT_ALLOWED`. The `REFUSED` row says that `SOURCE_PATH_NOT_ALLOWED` covers the record route and configured JSON sources. The `source.withheld` row says that it also counts a source refused before sending. Each statement is checked against `DefaultContextOrchestrator`.
- [ ] AC9 The `CIRCUIT_OPEN` row, the Concurrency paragraph and the note in `docs/extending.md` say that every shipped wiring uses `SourceCircuitBreaker.disabled()`, that no property turns a breaker on, and that `CIRCUIT_OPEN` is therefore seen only where an embedder builds `SourceFanOut` with its own breaker. The note also says that such a breaker is shared by all callers and counts timeouts and every upstream error except a 404, so a caller who repeats a subject that the source rejects can open it; a refusal before sending does not count.
- [ ] AC10 `[Unreleased]` has the lines of 325, 327, 328, 333, 334 and 335 word for word.
- [ ] AC11 `[Unreleased]` has the lines of 279, 329, 330, 331 and 332 with everything that their row and their Outcome name: for 329 the five codes, the new type, what changed to it, the three newly coded conditions, the `LEGACY_OVERSIGHT_STATE` type and the values no longer shown; for 279 also that `dataprism.sources.<name>` with no `base-url` refuses with `INVALID_SOURCE_URL`; for 331 also what a rename changes, and the refused aliases of 65 to 128 code points; for 332 that `application.yaml` is not concerned.
- [ ] AC12 `docs/configuration.md` has both texts of 333's Outcome: the one for `base-url` in the `dataprism.sources.<name>.base-url` row (for a `@DataPrismSource` source) and in the `base-url` and `path` bullet of the JSON section, the one for `path` in that bullet.
- [ ] AC13 (f-ee22) The two refusals that `docs/protect-your-own-api.md` quotes, `UNSUPPORTED_IDENTITY_RESOLVER` and the missing `timeout`, are what the server prints, each copied from a run. The Outcome names the commands. The page's own start command has no `role-sources` yet (358): add it in your run, and leave the page's command.
- [ ] AC14 The changelog and the migration page have the lines of 381, 382, 383 and 384. The new refusals of 381, 383 and 384 are under Breaking.
- [ ] AC15 Every row of the table is in `[Unreleased]` or on the migration page as it says, or the Outcome says why not. The Outcome lists each task with the place of its line. No line that a later one corrects is published.
- [ ] AC16 The `SOURCE_TREE_TOO_LARGE` row of `docs/tools.md` names both caps, in the words of 383's Outcome.
- [ ] AC17 (335-1) The `FORBIDDEN_PRIVACY_OVERRIDE` hint and its index row both name `ToolAdmission` and `OversightPolicy`, and `RefusalGuideCoverageTest` passes.
- [ ] AC18 (239-13) The `dataprism.catalog.real-names-scopes` row and the migration page say that a bare `*` opts in every scope, with no warning.
- [ ] AC19 No owned page states a default or a required setting that the code contradicts. The Outcome lists the claims checked and the source line for each. A false claim outside "What you may change" is a finding in the Outcome, with the task that owns it (358, 349 or 345), and not an edit.
- [ ] AC20 (350-1) With only `DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS_1` set, startup refuses through Spring's binder and without `INVALID_CONFIG_SHAPE`: a test in `EmptySettingRefusalTest` pins it. "Dropped list entries" says so and no longer promises the code for every gap. By reading, `security-policy.allowed-clients` and `json-sources.config-location` in that spelling are bound early too: one row for each shows what happens, and the sentence names exactly the lists that the tests show. No production code changes.
- [ ] AC21 (280) The `dataprism.metrics.sink` row and the `MISSING_METRICS_SINK` row say that the starter brings Micrometer, so the refusal is met only without it.
- [ ] AC22 (405) `[Unreleased]` has the Security line and the Changed line of 405, and the migration page its Migration line, word for word. The Security line says that 0.8.0 is affected. The migration page also says what an engine of one's own must pass on, with a pointer to `docs/extending.md`.

## Checks
The counts for existing classes are from the last whole verify: 1, 235, 250, 197 and 31.
- `metadata` test — AC1, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=ConfigurationMetadataDocumentedTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*ConfigurationMetadataDocumentedTest.xml`
  min-passing: 1  max-skipped: 0
- `guide` test — AC17, AC21
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=RefusalGuideCoverageTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*RefusalGuideCoverageTest.xml`
  min-passing: 235  max-skipped: 0
- `printed` test — AC17
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=DataPrismConfigurationFailureAnalyzerTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*DataPrismConfigurationFailureAnalyzerTest.xml`
  min-passing: 250  max-skipped: 0
- `gap` test — AC20
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=EmptySettingRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*EmptySettingRefusalTest.xml`
  min-passing: 200  max-skipped: 0
- `mandatory` test — AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=DefaultedSettingsConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*DefaultedSettingsConfigurationTest.xml`
  min-passing: 34  max-skipped: 0
- `site` command — AC4, AC7 (from the root of the worktree; `mkdocs` is not installed on this host, so this is the Docker form of `CONTRIBUTING.md`)
  run: `docker run --rm --memory 2g -u "$(id -u):$(id -g)" -e HOME=/tmp -e DP_REQUIRE_NO_STUBS=true -v "$PWD:/w" -w /w python:3.12 sh -c 'python -m venv /tmp/v && /tmp/v/bin/pip -q install -r docs-site/requirements.txt && /tmp/v/bin/mkdocs build --strict && for f in docs-site/hooks/check_*.py; do /tmp/v/bin/python "$f" || exit 1; done'`
- `retired` command — AC3
  run: `! rg -n "nested: <name>|no JSONPath|bare property name \(" docs/configuration.md docs/architecture.md`
- `pages` read — AC1, AC2, AC3, AC4, AC5, AC6, AC8, AC9, AC10, AC11, AC12, AC13, AC14, AC15, AC16, AC18, AC19, AC20, AC21, AC22
  how: each statement is on its page and agrees with the source line that the Outcome cites; the quoted lines match their Outcome word for word; the diff of `RefusalGuide.java` is one hint.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- For AC13, build the server with `package`, never with `install`. Stop only the processes you started.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Name no employer, customer or source document. Mutations run in a scratch copy.

## Out of scope
- 345 runs next: it adds the keys and rows for the batch, the bulk and the per-source caps to the tables of `docs/configuration.md` in the form this task leaves, two index rows, and removes "cannot be configured yet" under `dataprism.limits`. Leave that sentence and add none of its keys.
- 349 has `docs/tools.md` for the new agent tools (batch, bulk, entity model, `_truncated` and `_page`), "Not yet built", the audit and operations pages and the register. It completes the changelog and the migration page for what lands after this task: 344, if it has not merged at the start, 345, 347 and 348. If 344 has merged, take the lines of its Outcome, which then replace the advice on `admit`.
- 358: `role-sources` and per-source authorisation in the changelog, the migration page, `docs/tools.md`, `docs/architecture.md` and the commands of `docs/protect-your-own-api.md`. 359 and 357: the key for the audit-entry cap.
- 394 puts all new startup refusals into one table on the migration page, and checks that no line is lost.
- The getting-started guide and the `application.yaml` template (282), the rest of `docs/extending.md` (278), and the other rows of the startup refusal index (279).
- Any code change, apart from the hint text, the test rows and the parser change allowed above.

## Outcome

Landed 2026-12-29, verified at `ea875023841f36a983cae2dc514b8c45211268f7`, after one fix round that fixed all eight findings. All 22 criteria were met. The declared checks ran at the head; no whole verify was run, because only documents, two test classes and one hint changed, so CI runs it. No mutation sweep: the one production change is a hint string.

The changed files are `CHANGELOG.md`, `mkdocs.yml`, `docs/{configuration,migration-0.9,architecture,protect-your-own-api,tools,extending,operations}.md`, `RefusalGuide.java`, `EmptySettingRefusalTest.java` and `DefaultedSettingsConfigurationTest.java`. Sections of the migration page that need action are marked Breaking (listed under Breaking in the changelog) or Action needed (listed elsewhere, so that the word-for-word lines did not move).

The record commit corrected three things found at the head. The resolver rules are no longer called Breaking: 0.8.0 already refused every start with no resolver bean and no explicit `pass-through`, so what is new is the default for exactly one source. The migration page gained 380's line on a custom correlation finding with a null or `NONE` namespace and the detector refusal under "Numbers". It now says that `compare_entity_sources` is left out of the per-source caps.

### Where each line is
CL is `[Unreleased]` in `CHANGELOG.md`; MP is `docs/migration-0.9.md`.

| Task | CL | MP |
|---|---|---|
| 273 | Breaking, Added, Changed, Removed | JWT settings; topology; the identity resolver |
| 275 | Breaking, Added, Changed, Removed | JSON source fields are paths |
| 276 | Breaking, Added, Changed | MCP path and security chains |
| 277, 323 | Added | the starter brings more |
| 278 | Added | |
| 279 | Changed | refusal blocks |
| 280 | Added, Changed | the starter brings more |
| 325, 327, 328 | Changed, word for word | |
| 326 | Changed, with `SOURCE_SUBJECT_NOT_ALLOWED` added | |
| 329 | Added, Changed | refusal types |
| 330 | Breaking | source declarations |
| 331 | Breaking, Removed | source names |
| 332 | Breaking | declarations and YAML |
| 333 | Changed; two texts in `docs/configuration.md` | base-url path |
| 334, 335 | Breaking, word for word | yes |
| 336, 338, 340 | Added, Changed | sources over their caps |
| 337 | Added | rate limiters; stop every member |
| 339 | Added, Changed | new tools |
| 341 to 344 | Added, Changed | new tools and admission |
| 355, 356 | Added, Changed | |
| 373, 378, 379, 380 | Fixed, Changed | findings |
| 379, 403 | Breaking, with the five limits of 403; Changed | numbers |
| 374, 375 | Breaking | yes |
| 381, 404 | Breaking | yes |
| 382 | Added | |
| 383 | Breaking; row in `docs/tools.md` | yes |
| 384 | Breaking; hint and index row | yes |
| 401 | Security, kept | |
| 402 | Breaking, Changed | yes |
| 405 | Security, Changed, word for word | yes, word for word |

344's corrected `admit` rule replaces 342's advice and is limited to plain Java and an application with its own `HttpTransport`; `follow_bulk` is said to serve 343; nothing says that its approval can be configured. Left out: 379's read budget in a rolling upgrade, since the page says to stop all members. The `role-sources` lines are 358's, and the page only says that it does not cover them. 376, 385 and the other tasks that the brief lists leave no line. The page does not cover 345, 347 and 348; 349 completes it.

### Claims checked
| Claim | Source |
|---|---|
| JWT issuer and audiences mandatory | `DataPrismPropertiesValidator:663-665` |
| caller claims | `:674-678` |
| exactly one HMAC key reference | `:695-699` |
| audit sink; writer id | `:703`; `:760` |
| purposes and roles; re-identification controls; approval tool names | `:850-856`; `:798-801`; `:652` |
| path grammar, codes, limits, coverage | `jsonpath/JsonPath.java`, `ConfiguredJsonPaths.java` (`MAX_STEPS` `:51`), `ConfiguredJsonPathSlots.java:17`, `JsonPathCoverage.java`, `ConfiguredJsonScrubbingEngine.checkShape` |
| path templates | `SourcePathCheck.java:21`, `ConfiguredJsonSources.checkTransport` |
| no-data code order; `source.withheld` | `DefaultContextOrchestrator.java:389-410`; `:474` |
| no breaker | `OrchestrationWiring.java:71`, `ConfiguredJsonSourcesAutoConfiguration.java:241` |
| topology WARN; audit cap; bare `*` real names | `EffectiveSettingsReport.java:75-79`; `AuditRecorder.java:41`; `RealNamesPolicy.java:29-45` |
| metric names | `Metric.java:64-77` |

AC19 was checked for the settings and passages touched and by search, not by reading every owned page line by line.

### Mandatory rows and their tests
`DefaultedSettingsConfigurationTest.a_security_decision_is_still_required` covers issuer, audiences, the three claims, purposes, roles, case authorisation, `key-id`, audit sink and writer id (three rows new, passing on unchanged code, OD-281-1). `RoleSourcesConfigurationTest` covers `role-sources`, `SecurityWiringTest` the client allowlist, `ConfiguredIdentityResolverTest` the resolver, and `DataPrismContractValidatorTest` and `ServerStartupTest` the beans; the last four classes were not rerun. AC20: `an_early_bound_list_with_a_gap_is_refused_by_the_binder` covers three lists, and the underscored spellings were probed and do give the code. AC17 was red first.

### AC13 commands
`mvn package -DskipTests` of `data-prism-server`, `data-prism-connectors-rest` and `data-prism-processor` with what they need, then the page's "Run it" command with `role-sources.investigator[0]=*` added and another port, once with `--dataprism.identity.resolver=probabilistic-match` and once with `pass-through` and a copy of `customer-api.yaml` without `timeout`.

### False or incomplete claims outside what this task could change
- `docs/tools.md`, "A refused source is withheld" (about line 164): the call code is given as scrub, validation, then pre-send, without the size-cap refusal between them (349).
- `docs/protect-your-own-api.md`: the commands have no `role-sources`; the provenance table says both refusals came from the same server command although `role-sources` was added for this run; it names 0.7.0 and 0.8.0 jars (358).
- The refusal index row and the `RefusalGuide` hint of `JSON_PATH_NULL_KEY` still say an empty key under `fields`, which gives `JSON_PATH_MALFORMED` (f-wr1g). No `json-sources` file raises the code.
- The contract rows under `docs/plan/design/` were not looked at.

Closed: 335-1, 239-13, 350-1, f-060e, f-ee22, f-n706, f-d4xs, f-wncp, f-sa0k, and 280's note on `MISSING_METRICS_SINK`.
