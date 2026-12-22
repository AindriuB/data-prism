# 330 — Refuse a declared source that sends a form subject in the URL or labels a UTF-8 record body as US-ASCII

**Repo:** `.`
**Release:** 0.9.0 (two new startup refusals on a route that is not released yet)
**Base branch:** `origin/main` once 329 has merged
**Depends on:** 329 (re-types the refusal sites in `connectors.rest.declared`; both edit the register)
**Blocks:** 279 (runs after this task)
**Findings:** f-vfxq (review 303-2), f-nqhn (review 303-1), f-vf5z and f-prx9 (328's reviews); f-6e7a, f-q4c0, f-3w5h and f-pmtt (329's review), 304-1 and 304-2 (review of PR #304); f-0tn3, f-efm2, f-43qe, f-406k, f-4jzc, f-ja2x and f-fjn6 (this task's review round 1), f-54yn (round 2), f-zse1 and f-6zc7 (round 3), f-4avf (round 4)
**Decisions:** D1 and D2 below, both decided by the owner on 2026-12-22; D3 by the orchestrator, under the owner's delegation. None is open.
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourcesRegistrar.java *(`probe`, `requireSubjectSentAsOneValue` and `isPlainText`; and the refusal of a class that cannot be loaded, for D3)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/AlteredSubjectDeclaredTest.java *(new rows and fixtures; the existing rows stay as they are)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesInitializer.java *(`describe`, the `INVALID_SOURCE_NAME` message, and the comment in `mutualTls` that lists what `where()` holds: D3)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSources.java *(the refusal of a file that is not YAML only: D3)*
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
| `@RequestParam` | a recorded `Content-Type` value is a form type, `application/x-www-form-urlencoded` or `multipart/form-data`, with any parameters, and the probe's subject is in the URL | the subject would go in the URL; declare the content type once, as `application/x-www-form-urlencoded` with no parameter; Spring sends forms as UTF-8 without it |
| record `@RequestBody` | Java resolves the charset of a recorded `Content-Type` value to US-ASCII, whatever its type | the body is written as UTF-8; remove the charset, and the bytes stay the same |
| record `@RequestBody` | the recorded `Content-Type` values do not all resolve to one charset (a value that names none counts as UTF-8), or one of them cannot be read | the values disagree on the charset of the body; declare the content type once |

A match in any recorded value counts, as `isPlainText` already fails closed on two values. This is the planner's reading, not an owner decision.

## Decisions (D1 and D2 by the owner, 2026-12-22; their extensions and D3 by the orchestrator)
| | Decided | Rejected |
|---|---|---|
| D1 | Refuse startup for a form source whose subject goes out in the URL (f-vfxq). A plain query source, and a form source with no parameter, still start. | Data Prism removes the parameter itself: it silently changes what the developer declared. Documenting only: the id can still leak. |
| D1, extended | `multipart/form-data` is a form too (f-0tn3): Spring puts `@RequestParam` in the body only for the bare urlencoded type, so a multipart form always sends the id in the URL. The owner's answer covers any form whose subject goes there. | Every `multipart/*` type: the others are not forms. Leaving it: the message for a `String` body sends such a user here. |
| D2 | Refuse startup for a record body labelled `charset=US-ASCII`, by any alias (f-nqhn). The owner decided this for JSON. The orchestrator applied the same answer to YAML, which has the same defect, and so to every type: a converter that did honour the label would write `?` for each non-ASCII character. | Refusing only non-ASCII subjects on each call: operators learn only from failing calls. Documenting only. |
| D2, extended | A second `Content-Type` value with another charset, or one Java cannot read, refuses too (f-43qe, f-efm2). The converter reads only the first value, so the second labels the body wrongly, as `US-ASCII` does; and what cannot be read is refused, not passed. | Refusing any second value: two that agree mislabel nothing. Leaving it: a source that trusts the second label can misread the subject. |
| D3 | Six corrections to what 329 shows, before 279 prints `where`. (a) `describe()` gives `<location not shown>` for a `classpath:` or `file:` location that holds a further `://`, for `file://` with a host, and for a location that starts with `//` or `\\`. `file:/x`, `file:///x` and a plain path stay shown. For these tests a backslash counts as a slash, and `file:` followed by four or more slashes is hidden, so `file:////h`, `file:\\h`, `file:/\h` and `/\h` are hidden (f-4jzc: on Windows they name the same network share). (b) A `tls.store-type` that does not exist is named in `where` as `tls.store-type`. (c) A declared source class that cannot be loaded keeps the end of its name in `where`, as a blank name already does. (d) The `INVALID_SOURCE_NAME` message for a JSON source also says that the name starts with a letter. (e) The message for a `json-sources:` file with a YAML syntax error gives the parser's line number, and nothing else from the parser. The line is that of the last good token, so the message says that the error is at or after it (f-406k). (f) The message for a store that cannot be loaded names only the failing store and one of two fixed reasons, chosen from the exception type: the file cannot be read, or the password or `store-type` is wrong or the store is damaged (f-fjn6). It shows no path and no cause. | (a) Leaving it: a long remote address shows its end, which can hold a token. Hiding `host/path` with the scheme forgotten: it cannot be told from a relative path, so it stays shown (accepted). (e), (f) Leaving them: 329 dropped the cause that told an operator what to fix. All six in 331: it runs after 279. |

## Acceptance
"Refuses startup" means: the context fails with `INVALID_DECLARED_SOURCE` and the server receives no request. "Served" is as in 328.
- [ ] AC1 A `@RequestParam` source refuses startup, one row each, for `contentType` `application/x-www-form-urlencoded;charset=UTF-8`; for `application/x-www-form-urlencoded;v=1`; for the charset form set through `headers` alone; for `contentType = "application/json"` with the charset form in `headers`; for `contentType` `multipart/form-data`; and, set through `headers` alone, for `Application/X-WWW-Form-Urlencoded;charset=UTF-8`, `application/x-www-form-urlencoded ;charset=UTF-8` and `Multipart/Form-Data` (f-zse1: Spring normalises `contentType`, not `headers`).
- [ ] AC2 A record `@RequestBody` source refuses startup, one row each, for `contentType` `application/json;charset=US-ASCII`; for `application/json;charset=ascii`; for `application/hal+json;charset=US-ASCII`; for `application/yaml;charset=US-ASCII`; for `contentType = "application/json"` with `Content-Type=application/json;charset=US-ASCII` in `headers`; and for the same with `charset=ISO-8859-1` and with `charset=nope-1`, whose refusal does not show `nope-1`.
- [ ] AC3 A record `@RequestBody` source serves `L\uD8001` as `application/hal+json` and as `application/json;charset=UTF-8` (f-vf5z). One with `contentType = "application/json"` and `Content-Type=application/json;charset=UTF-8` in `headers` starts.
- [ ] AC4 A `String` `@RequestBody` source with `contentType = "text/plain"` and `headers = "Content-Type=application/json"` refuses startup (f-prx9).
- [ ] AC5 The existing rows still pass as they are: the query and the parameterless form source are served, and the `application/json;charset=UTF-16BE` record source starts.
- [ ] AC6 The three new messages say what "The rule" gives. The message for a `String` body that is not `text/plain`, and `docs/extending.md` where it points form users to `@RequestParam`, both say that the form content type takes no charset parameter. `docs/extending.md` lists the new startup refusals with their remedies, and its refusal table and the register's `INVALID_DECLARED_SOURCE` row cover all three conditions. The register's text on `where()` matches D3 (a).
- [ ] AC7 Every other existing test in `connectors/rest/**` passes unmodified. `codes.txt` and `spi-signatures.txt` are unchanged.
- [ ] AC8 Red first and non-vacuous. All rows of AC1 and AC2 fail on the base. The rows of AC3 and AC4 pass there, so M7 to M9 prove them. In a scratch copy, each mutation fails at least one named row. M1: the form check looks only for a `charset` parameter (AC1). M2: the form check ignores where the subject went (AC5, form). M3: the form check ignores the content type (AC5, query). M4: the charset check compares the charset's text with `US-ASCII` (AC2). M5: the charset check refuses every charset (AC3, AC5). M6: both checks read only the first recorded value (AC1, AC2). M7: `isUtf8Json` ignores the `+json` suffix (AC3). M8: `isUtf8Json` accepts only a type with no charset (AC3). M9: `isPlainText` reads the first value and drops the one-value test (AC4). M10: the charset check covers only JSON types (AC2). M12: the form check knows only the urlencoded type (AC1). M13: a value that cannot be read is ignored (AC2). M14: values that disagree are not refused (AC2). M15: any second value is refused (AC3). M20: the form check compares the urlencoded type by case, M21: it does not trim, M22: it compares the multipart type by case (AC1). Then a sweep: every condition that this task adds to `src/main` is broken once, and each break fails a named row or is listed with the reason why no input can show it. Two rows hold guards that the first sweep wrongly listed (f-4avf): a `json-sources:` file with a plain number of 1001 digits is refused with `JSON_SOURCE_CONFIG_INVALID` and no line (M23: no null-location guard), and a `@RequestParam` source with `contentType = "application/json"` and `Content-Type=;;` in `headers` starts (M24: `split` without a limit). The owner decided on 2026-12-22, at the round cap: after these rows, a review finding that only asks for a test of behaviour that is right is a follow-up and does not hold this task.
- [ ] AC10 D3, one row each. JSON sources, 19: `describe()` hides `classpath:https://h.invalid/PLANTED`, `file:https://h.invalid/PLANTED`, `file://h.invalid/PLANTED`, `//h.invalid/PLANTED`, `\\h.invalid\PLANTED`, `file:////h.invalid/PLANTED`, `file:\\h.invalid\PLANTED`, `file:/\h.invalid/PLANTED`, `/\h.invalid/PLANTED`, `file:https:\\h.invalid\PLANTED` and `FILE://h.invalid/PLANTED`, and shows `file:///etc/x.yaml`; two good PKCS12 stores with `store-type: BOGUS` give `where` ending in `tls.store-type`; the name `-a` gives a message that says how a name starts; a second file with a syntax error on a known line gives that line in the message and no planted text; a key store that does not exist and one opened with the wrong password give the two reasons, each naming only `key-store`; a trust store that does not exist, beside a good key store, gives the first reason, naming only `trust-store`, and one opened with the wrong password gives the second (f-6zc7). Declared sources, 1: a class that cannot be loaded, whose name is over 64 characters, gives a `where` that ends with its simple name. All but the `file:///` row fail on the base. In a scratch copy, hiding every location with `://` fails the `file:///` row (M11), and not counting a backslash as a slash fails a new row (M16). So do looking for the further `://` without counting a backslash as a slash (M17), matching `file:` only in lower case (M18), and a "file cannot be read" message that always names `key-store` (M19). `describe()` is compared with the base over many location forms, and shows nothing that the base hides. Never use an operating-system key store as a store type: on macOS it opens the user's keychain.
- [ ] AC9 `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.

## Checks
- `mislabelled-declarations` test — AC1, AC2, AC3, AC4, AC5
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=AlteredSubjectDeclaredTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*AlteredSubjectDeclaredTest.xml`
  min-passing: 65  max-skipped: 0
  (46 existing, counted in the source at 6bc61dfe, plus 19 new: AC1 8, AC2 7, AC3 3, AC4 1. A row that the sweep of AC8 adds comes on top.)
- `where-corrections` test — AC10
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest='JsonSourceStartupRefusalTest,DeclaredStartupRefusalTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*StartupRefusalTest.xml`
  min-passing: 105  max-skipped: 0
  (85 existing at 8c0a2601, 70 + 15, plus 20 new: 19 JSON and 1 declared. A row that the sweep of AC8 adds comes on top.)
- `messages-register-and-docs` read — AC6
  how: the reviewer reads the four messages, the register row and the `docs/extending.md` passages against "The rule", D1 and D2.
- `existing-tests-and-freeze-unmodified` command — AC7
  run: `git diff --exit-code --diff-filter=MD origin/main...HEAD -- data-prism-connectors-rest/src/test data-prism-architecture/src/test/resources/freeze ':(exclude)data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/AlteredSubjectDeclaredTest.java' ':(exclude)data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/JsonSourceStartupRefusalTest.java' ':(exclude)data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredStartupRefusalTest.java'`
- `red-first-and-mutations` read — AC5, AC8, AC10
  how: the Outcome shows the fifteen refused rows of AC1 and AC2 and the nineteen of AC10 failing before the fix, and M1 to M22 each failing a named row; the diffs of the three test classes change no existing row.
- `module-verify` command — AC7, AC9
  run: `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify`
- `full-verify` command — AC9
  run: `./mvnw -B verify`

## Out of scope
- Any change to what Spring sends, and any new per-call refusal.
- A plain query `@RequestParam` source: its subject is in the URL because the developer declared it so.
- `RefusalGuide` and `docs/configuration.md` (279); `CHANGELOG.md` (281). Give the CHANGELOG line in the Outcome.

## Outcome
Landed 2026-12-22 as merge `c60b5300`, verified at `2b6392484b503f8d6a6ee5e6be71f449e664e1ed`. The three new startup refusals of "The rule" and the six D3 corrections are in. It took four review rounds; the main code has not changed since the first fix round (`15cfa716`), and the later rounds added test rows only.

**Checks.** At `2b639248`: full code review clean (e-t44k); acceptance pass, 10 of 10 (e-4bqa); tester pass (e-j7y0): `mislabelled-declarations` 69 passed, `where-corrections` 110 passed, module and full verify 5,872 passed, 0 failed, 1 skipped (the opt-in `LinkTimingSoakTest`). One known Surefire message, no new flake.

**Red first (AC5, AC8, AC10).**
- On main files from `0792fc1c` with the first round's tests, 20 of 155 failed: AC1 4 rows, AC2 5 rows, AC10 11 rows (n-e03n).
- At `15cfa716`, the same base gave 27 failures of 163: AC1 5 rows, AC2 7 rows, AC10 15 rows. The `file:///` row, AC3, AC4 and the existing AC5 rows pass on the base (n-tygs).
- The round 2 rows (backslash form, `FILE://`, missing trust store) fail on the base (n-v1gv). The later rows for upper-case and untrimmed `headers` values (f-zse1), the unreadable-beside-US-ASCII case and a wrong trust store password fail there too; the rest are guards that pass on the base (n-78aw, n-qbx3).
- No existing test line was removed or changed (n-e03n).

**Mutations, each alone in a scratch copy.**
- M1 to M16 each failed a named row at `15cfa716` (n-tygs, n-tj7b). M17 to M19 each failed one row (n-v1gv).
- Sweep of the conditions the branch adds to `src/main` (n-78aw): 57 of 62 breaks fail a row, among them the M20 to M22 cases. Two of the other five were then shown and are held by rows (M23, no null-location guard; M24, `split` without a limit; n-qbx3).
- Three have no input that shows them: no `getLineNr` guard and `getLineNr >= 0` (the YAML parser always gives line 1 or more), and `contains("-store")` for `endsWith`. The two password clears were not broken, since the arrays cannot be observed.
- `describe()` compared with the base over 3360 location forms: nothing newly shown, nothing shown differently, 795 newly hidden (n-emsk). A Windows path written as `c:` and two backslashes is now hidden, as `c://` already was.

**CHANGELOG line (for 281)**. "Startup now refuses with `INVALID_DECLARED_SOURCE` a declared form source (`application/x-www-form-urlencoded` with a parameter, or `multipart/form-data`), because its subject would go in the URL, a record body labelled `US-ASCII`, and a record body whose `Content-Type` values disagree on the charset or cannot be read; and the refusals of configured JSON sources give the line of a YAML syntax error, say which TLS setting failed and why, and hide more spellings of a remote location."

**Open findings.** f-w93e, f-2bq3, f-0ff9, f-enhp and f-26d4 (for 279) have no brief and are in `PLAN.md`.
