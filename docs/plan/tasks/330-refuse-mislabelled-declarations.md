# 330 — Refuse a declared source that sends a form subject in the URL or labels a UTF-8 record body as US-ASCII

**Repo:** `.`
**Release:** 0.9.0 (two new startup refusals on a route that is not released yet)
**Base branch:** `origin/main` once 329 has merged
**Depends on:** 329 (re-types the refusal sites in `connectors.rest.declared`; both edit the register)
**Blocks:** 279 (runs after this task)
**Findings:** f-vfxq (review 303-2), f-nqhn (review 303-1), f-vf5z and f-prx9 (328's reviews); f-6e7a, f-q4c0, f-3w5h and f-pmtt (329's review)
**Decisions:** D1 and D2 below, both decided by the owner on 2026-12-22; D3 by the orchestrator, under the owner's delegation. None is open.
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourcesRegistrar.java *(`probe`, `requireSubjectSentAsOneValue` and `isPlainText`; and the refusal of a class that cannot be loaded, for D3)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/AlteredSubjectDeclaredTest.java *(new rows and fixtures; the existing rows stay as they are)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesInitializer.java *(`describe` and the `INVALID_SOURCE_NAME` message only: D3)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/MutualTlsRestClients.java *(`sslContext` and `loadStore` only: D3)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/JsonSourceStartupRefusalTest.java *(new rows; the existing rows stay as they are)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredStartupRefusalTest.java *(one new row)*
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/refusal/StartupRefusalException.java *(the Javadoc of `where()` only)*
- docs/plan/design/contract-register.md *(the `INVALID_DECLARED_SOURCE` row, and what `where()` holds in section 3.5)*
- docs/extending.md *(the declared-source section only)*

## Goal
Two declared-source declarations start today although what they send does not match their `Content-Type`. A form with a parameter in its content type puts the subject id in the URL, where access logs keep it. A record body labelled `US-ASCII`, JSON or YAML, is written as UTF-8, so a source that trusts the label can misread the subject. Refuse both at startup with the existing `INVALID_DECLARED_SOURCE`, and add two tests that 328's reviews found missing.

## Context
Line numbers are at 6bc61dfe; 329 moves them. Spring is spring-web 7.0.9, read in its sources jar. The results marked "run" come from a scratch program outside the repository (2026-12-22, JDK 25.0.4, Jackson 3.1.8, the default `RestClient`).

- **What makes a call a form.** `HttpRequestValues.java:592-595` compares the first `Content-Type` value with `application/x-www-form-urlencoded` by `equals`, parameters included. If they are equal the parameters become the body, else they are appended to the URL (`build()`). Run: `;charset=UTF-8` and `;v=1`, set by `contentType` or by `headers`, each send `POST /l?id=…` with an empty body. With no parameter, the subject is in the body.
- **Which JSON charsets Spring relabels: only US-ASCII.** `AbstractJacksonHttpMessageConverter.java:97-104` maps Jackson's five encodings (UTF-8, UTF-16BE, UTF-16LE, UTF-32BE, UTF-32LE) to themselves and `US-ASCII` to UTF-8. `canWrite` (:276-280) rejects every other charset. Run: the five are written as labelled; `US-ASCII`, `ascii` and `ISO646-US` are written as UTF-8 under their own label, for `application/hal+json` too; ISO-8859-1, windows-1252, Shift_JIS, UTF-16 and UTF-32 find no converter, so the probe already refuses them. `application/yaml;charset=US-ASCII` is relabelled in the same way (run); its converter comes in through core.
- `DeclaredSourcesRegistrar.requireSubjectSentAsOneValue` (:381-393) is the place: it has the binding, the probe's URI and the recorded headers. `isPlainText` (:395-398) is the pattern for reading the recorded `Content-Type`.
- With `contentType` and a `Content-Type` in `headers`, the probe records two values (run).
- 328's D9 message (:389-391) and `docs/extending.md:133-136` send form users to `@RequestParam` and do not say that a charset parameter breaks it.
- Mutations run in a scratch copy, never in the shared worktree (`docs/conventions.md`). Build with `-am`. Fixtures are invented; domains are `.invalid` or `.example`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## The rule
Checked at startup on what the probe records. Each refusal is raised as 329 leaves the neighbouring ones, names the declaration and the source, and shows no header value.

| Binding | Refuse when | The message says |
|---|---|---|
| `@RequestParam` | a recorded `Content-Type` value is `application/x-www-form-urlencoded`, with any parameters, and the probe's subject is in the URL | the subject would go in the URL; remove the parameter from the content type and declare it once; Spring sends forms as UTF-8 without it |
| record `@RequestBody` | Java resolves the charset of a recorded `Content-Type` value to US-ASCII, whatever its type | the body is written as UTF-8; remove the charset, and the bytes stay the same |

A match in any recorded value counts, as `isPlainText` already fails closed on two values. This is the planner's reading, not an owner decision.

## Decisions (D1 and D2 by the owner, 2026-12-22)
| | Decided | Rejected |
|---|---|---|
| D1 | Refuse startup for a form source whose subject goes out in the URL (f-vfxq). A plain query source, and a form source with no parameter, still start. | Data Prism removes the parameter itself: it silently changes what the developer declared. Documenting only: the id can still leak. |
| D2 | Refuse startup for a record body labelled `charset=US-ASCII`, by any alias (f-nqhn). The owner decided this for JSON. The orchestrator applied the same answer to YAML, which has the same defect, and so to every type: a converter that did honour the label would write `?` for each non-ASCII character. | Refusing only non-ASCII subjects on each call: operators learn only from failing calls. Documenting only. |
| D3 | Four corrections to what 329 shows, before 279 prints `where`. (a) `describe()` gives `<location not shown>` for a `classpath:` or `file:` location that holds a further `://`, for `file://` with a host, and for a location that starts with `//` or `\\`. `file:/x`, `file:///x` and a plain path stay shown. (b) A `tls.store-type` that does not exist is named in `where` as `tls.store-type`. (c) A declared source class that cannot be loaded keeps the end of its name in `where`, as a blank name already does. (d) The `INVALID_SOURCE_NAME` message for a JSON source also says that the name starts with a letter. | (a) Leaving it: a long remote address shows its end, which can hold a token. Hiding `host/path` with the scheme forgotten: it cannot be told from a relative path, so it stays shown (accepted). All four in 331: it runs after 279. |

## Acceptance
"Refuses startup" means: the context fails with `INVALID_DECLARED_SOURCE` and the server receives no request. "Served" is as in 328.
- [ ] AC1 A `@RequestParam` source refuses startup, one row each, for `contentType` `application/x-www-form-urlencoded;charset=UTF-8`; for `application/x-www-form-urlencoded;v=1`; for the charset form set through `headers` alone; and for `contentType = "application/json"` with the charset form in `headers`.
- [ ] AC2 A record `@RequestBody` source refuses startup, one row each, for `contentType` `application/json;charset=US-ASCII`; for `application/json;charset=ascii`; for `application/hal+json;charset=US-ASCII`; for `application/yaml;charset=US-ASCII`; and for `contentType = "application/json"` with `Content-Type=application/json;charset=US-ASCII` in `headers`.
- [ ] AC3 A record `@RequestBody` source serves `L\uD8001` as `application/hal+json` and as `application/json;charset=UTF-8` (f-vf5z).
- [ ] AC4 A `String` `@RequestBody` source with `contentType = "text/plain"` and `headers = "Content-Type=application/json"` refuses startup (f-prx9).
- [ ] AC5 The existing rows still pass as they are: the query and the parameterless form source are served, and the `application/json;charset=UTF-16BE` record source starts.
- [ ] AC6 The two new messages say what "The rule" gives. The message for a `String` body that is not `text/plain`, and `docs/extending.md` where it points form users to `@RequestParam`, both say that the form content type takes no charset parameter. `docs/extending.md` lists the two new startup refusals with their remedies, and its refusal table and the register's `INVALID_DECLARED_SOURCE` row cover both conditions.
- [ ] AC7 Every other existing test in `connectors/rest/**` passes unmodified. `codes.txt` and `spi-signatures.txt` are unchanged.
- [ ] AC8 Red first and non-vacuous. All rows of AC1 and AC2 fail on the base. The rows of AC3 and AC4 pass there, so M7 to M9 prove them. In a scratch copy, each mutation fails at least one named row. M1: the form check looks only for a `charset` parameter (AC1). M2: the form check ignores where the subject went (AC5, form). M3: the form check ignores the content type (AC5, query). M4: the charset check compares the charset's text with `US-ASCII` (AC2). M5: the charset check refuses every charset (AC3, AC5). M6: both checks read only the first recorded value (AC1, AC2). M7: `isUtf8Json` ignores the `+json` suffix (AC3). M8: `isUtf8Json` accepts only a type with no charset (AC3). M9: `isPlainText` reads the first value and drops the one-value test (AC4). M10: the charset check covers only JSON types (AC2).
- [ ] AC10 D3, one row each. JSON sources, 8: `describe()` hides `classpath:https://h.invalid/PLANTED`, `file:https://h.invalid/PLANTED`, `file://h.invalid/PLANTED`, `//h.invalid/PLANTED` and `\\h.invalid\PLANTED`, and shows `file:///etc/x.yaml`; two good PKCS12 stores with `store-type: BOGUS` give `where` ending in `tls.store-type`; the name `-a` gives a message that says how a name starts. Declared sources, 1: a class that cannot be loaded, whose name is over 64 characters, gives a `where` that ends with its simple name. All but the `file:///` row fail on the base. In a scratch copy, hiding every location with `://` fails the `file:///` row (M11). Never use an operating-system key store as a store type: on macOS it opens the user's keychain.
- [ ] AC9 `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.

## Checks
- `mislabelled-declarations` test — AC1, AC2, AC3, AC4, AC5
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=AlteredSubjectDeclaredTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*AlteredSubjectDeclaredTest.xml`
  min-passing: 58  max-skipped: 0
  (46 existing, counted in the source at 6bc61dfe, plus 12 new: AC1 4, AC2 5, AC3 2, AC4 1.)
- `where-corrections` test — AC10
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest='JsonSourceStartupRefusalTest,DeclaredStartupRefusalTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*StartupRefusalTest.xml`
  min-passing: 94  max-skipped: 0
  (85 existing at 8c0a2601, 70 + 15, plus 9 new: 8 JSON and 1 declared.)
- `messages-register-and-docs` read — AC6
  how: the reviewer reads the three messages, the register row and the `docs/extending.md` passages against "The rule", D1 and D2.
- `existing-tests-and-freeze-unmodified` command — AC7
  run: `git diff --exit-code --diff-filter=MD origin/main...HEAD -- data-prism-connectors-rest/src/test data-prism-architecture/src/test/resources/freeze ':(exclude)data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/AlteredSubjectDeclaredTest.java' ':(exclude)data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/JsonSourceStartupRefusalTest.java' ':(exclude)data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredStartupRefusalTest.java'`
- `red-first-and-mutations` read — AC5, AC8, AC10
  how: the Outcome shows the nine refused rows of AC1 and AC2 and the eight of AC10 failing before the fix, and M1 to M11 each failing a named row; the diffs of the three test classes change no existing row.
- `module-verify` command — AC7, AC9
  run: `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify`
- `full-verify` command — AC9
  run: `./mvnw -B verify`

## Out of scope
- Any change to what Spring sends, and any new per-call refusal.
- A plain query `@RequestParam` source: its subject is in the URL because the developer declared it so.
- `RefusalGuide` and `docs/configuration.md` (279); `CHANGELOG.md` (281). Give the CHANGELOG line in the Outcome.
