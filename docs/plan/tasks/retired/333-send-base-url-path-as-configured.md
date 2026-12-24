# 333 — Send the path of `base-url` as it is configured

**Repo:** `.`
**Release:** 0.9.0 (changes the URL that some sources call, so it must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 279 has merged
**Depends on:** 279 (edits `DeclaredSourcesRegistrar.java` and `DeclaredStartupRefusalTest.java`, and leaves this defect as the residual of its D17)
**Blocks:** 281. The Owns here do not meet those of 331 and 332, so the three may run in parallel.
**Findings:** f-nex6, f-9vkn
**Decisions:** D1 and D4 by the orchestrator, under the owner's delegation (2026-12-23); D2 and D3 by the planner.
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/SourceUriFactory.java *(new)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/RestDataSourceAdapter.java *(how the URI is built, and the class Javadoc)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourcesRegistrar.java *(what the two clients and guards of an interface get as their base)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/BaseUrlPathTest.java *(new; all three routes)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredStartupRefusalTest.java *(insertions only: the rows of AC4)*

## Goal
`base-url` is parsed as a URI, so its path is already encoded, and Spring then encodes it once more. With `https://loans.example.invalid/my%20api`, a record source and a configured JSON source start and call `/my%2520api/…`; a 404 there reads as "no record", so the source is silently absent. An interface source refuses to start and blames its `url`. Send the path as it is configured on all three routes. A `%XX` in the `path` of a record or JSON source has the same fault and gets the same rule (D4).

## Context
Line numbers are at cd133f9d (279's head). "Run" means a scratch copy compiled and tested outside the repository on 2026-12-23 (Spring 7.0.9, Java 21 and 25), without Maven.
- **Where.** `RestDataSourceAdapter.java:57` (records, and JSON sources through `ConfiguredJsonDataSourceAdapter.java:39`; the 404 is at :107) and the two `RestClient.builder()…baseUrl(…)` of `DeclaredSourcesRegistrar.java` (:353 for calls, :403 for the probe). `OutboundHeaderGuard.checkWithinBase` (:191) compares the final URI with `base-url` as configured.
- **Today** (run over loopback):

| Path of `base-url` | Record and JSON source send | Interface |
|---|---|---|
| `/my%20api`, `/a%2Fb`, `/%7Eana`, `/x/%2e%2e/y` | each `%` as `%25` | refused, `loans url` |
| `/café` | `/caf%C3%A9`, which is right | refused, `loans url`, only by the guard's comparison |
| no `%` and no non-ASCII character | the path as configured, `//` merged into `/` | the same |

- **What works** (run). Spring builds the URI as today; then the part that came from `base-url` is put back, where each `%` had become `%25`. The guards get the base-url in that same form, so `OutboundHeaderGuard` needs no change, and an encoded dot segment gives `base-url`, as D16 of 279 says. With 4 million random base-urls, templates and subjects nothing else changed, and the connector's 803 tests pass as they are.
- **What does not** (run). Encoding the url on its own and setting Spring to `VALUES_ONLY`: a url of `{region:.*}`, refused today, then starts and calls a wrong path, and all 803 tests still pass.
- **`path`** (run). `/my%20loans/{subject}` of a record or JSON source goes out as `/my%2520loans/…`; a space and `é` go out right. A `%` without two hex digits after it goes out as `%25` in a query or at the very end; elsewhere each call fails and nothing is sent. The prototype does not cover D4 (not run): the template's own `%XX` has to be kept apart from a `%` that the subject brings.
- Spring joins `base-url` and url as text. So a url with no leading slash is inside `/api/` but outside `/api`, and a type-level `/` with the method url `/loans/{id}` gives `//loans/{id}`, whose host is `loans`. Both stay as they are.
- `RestSource.baseUrl()` must stay as configured: `ConfiguredJsonSourcesInitializer.java:316` compares it.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Fixtures are invented; domains are `.invalid` or `.example`. Mutations run in a scratch copy.

## Decisions
| | Decided | Rejected |
|---|---|---|
| D1 | On all three routes the path of `base-url` is sent as it is configured. A percent-encoding is kept byte for byte; only a character that a URI cannot carry is percent-encoded, as UTF-8. | Refusing such a `base-url` at startup: it is a valid URL, and `/café` works today on two routes. Decoding it before Spring encodes it: `%2F` would become a separator and `%7B` a template variable. |
| D2 | One class, `SourceUriFactory`, builds the URI for all three routes. It is public only because `declared` is another package, as the types of `jsonpath` are. It depends on no adapter, so the edges in `CatalogArchitectureTest` stay, and it is in no package that `freeze/` lists. | A copy in each package, as `SourcePathCheck` is (f-2nny). A new public method on `RestSource` or `RestDataSourceAdapter`, which applications use. |
| D3 | `//` in `base-url` is merged into `/` as today, also beside a `%`. | |
| D4 | A `%XX` in the `path` of a record source or a JSON source is sent as it is written, in the path and in the query; any other `%` goes as today. An interface's url stays Spring's. | Leaving it and documenting that `path` is written unencoded: a source with `%20` in it stays silently absent. Refusing a `%` at startup: a literal `%` would have no other way to be written. |

No existing test changes. `DeclaredStartupRefusalTest` gains the rows of AC4, because `where` is asserted there; no row pins the wrong part today.

## Acceptance
- [ ] AC1 Over a loopback server, on each route (a `@DataPrismSource` record, a JSON source read from YAML, a `@DataPrismSource` interface), the path of `base-url` arrives as configured, one row each: `/my%20api`, `/a%2Fb/c%2fd`, `/%7Eana`, `/a%2520b` and `/%7Bid%7D` as they are, `/my%20api/` with one slash before the url, `/café` as `/caf%C3%A9`, `/cafe` + U+0301 as `/cafe%CC%81`, and `/caf%C3%A9/€` as `/caf%C3%A9/%E2%82%AC`.
- [ ] AC2 A `base-url` whose path has neither a `%` nor a non-ASCII character is sent as today, one row for each route: no path, `/`, `/api`, `/api/`, and `/a//b`, which arrives as `/a/b`.
- [ ] AC3 Under `/api` and under `/my%20api` the rest of the request is as today, one row each. The subject `../%2F?x=1#f{id}` arrives as `..%2F%252F%3Fx%3D1%23f%7Bid%7D`: as one segment on each route, as the query value and as the form value of an interface, and as the query value of a JSON `path`. The JSON `path` `/my loans/café/{subject}` arrives as `/my%20loans/caf%C3%A9/…`, and the interface url `/my%20loans/a b/café/{id}` as `/my%2520loans/a%20b/caf%C3%A9/…`.
- [ ] AC4 `where` of a refused interface source, one row each; the code stays `INVALID_DECLARED_SOURCE`. `base-url`: a `base-url` with the segment `%2e%2e`, and one that ends in `.%2E`. `url`, under an encoded `base-url`: a url with no leading slash, a type-level `/` with the method url `/loans/{id}`, and a dot segment in the url. `startup probe (IllegalArgumentException)`, under a plain `base-url`: the url `{region:.*}` with a `@RequestParam` subject.
- [ ] AC5 An encoded dot segment in `base-url` refuses each call of a record source and of a JSON source with `SOURCE_PATH_NOT_ALLOWED`, and nothing is sent, as a plain one does today.
- [ ] AC10 D4, over loopback. For a record source and a JSON source, one row each: `/my%20loans/{subject}` and `/a%2Fb/c%2fd/{subject}` arrive as written; `/my%20loans/{subject}` with the subject of AC3 keeps that subject as one encoded segment; `/x/%2e%2e/{subject}` refuses the call with `SOURCE_PATH_NOT_ALLOWED` and nothing is sent. For a JSON source also `/loans?q=a%20b&id={subject}`, which arrives as written, and `/loans/{subject}?rate=5%`, whose `%` arrives as `%25`, as today.
- [ ] AC6 What is refused today under a plain `base-url` is still refused, with the same code, `where` and message: no existing assertion changes. No existing public signature changes, and no file in `freeze/` does, `codes.txt` included.
- [ ] AC7 Red first: 35 of the 66 new rows of AC1 to AC5 fail on the base (23 of AC1, 8 of AC3, 2 of AC4, 2 of AC5), and by reading 9 of the 10 of AC10, all but the last. In a scratch copy each mutation fails a named row. M1: `URI.toASCIIString()` gives the path (AC1, U+0301). M2: the path is decoded first (AC1, `%2F`, `%7E`, `%7B`). M3: `%25` becomes `%` in the whole URI (AC3). M4: the guards get `base-url` as configured (AC1, `/café`, interface). M5: only the probe's client changes, then only the calls' (AC1, interface). M6: a missing leading slash is added (AC4). M7: `//` at the start of the url is merged (AC4). M8: the `VALUES_ONLY` way in Context (AC4, `{region:.*}`). M9: the dot-segment check runs before the path is put back (AC5). M10: the path is taken from `base-url` as written, `//` included (AC2). M11: the `%XX` of `path` is restored in the subject too (AC3, AC10). M12: `path` is decoded first (AC10, `%2F`).
- [ ] AC8 The Outcome gives, for 281, the CHANGELOG line and the sentences for `docs/configuration.md`, for `base-url` and for `path`.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
- `base-url-path` test — AC1, AC2, AC3, AC4, AC5, AC10
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=BaseUrlPathTest,DeclaredStartupRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*.xml`
  min-passing: 106  max-skipped: 0
  (`BaseUrlPathTest` 70 = 9 × 3 routes for AC1 + 5 × 3 for AC2 + 8 × 2 for AC3 + 2 for AC5 + 4 × 2 + 2 for AC10; `DeclaredStartupRefusalTest` 36 = 30 existing + 6 for AC4.)
- `freeze-files` command — AC6
  run: `git diff --exit-code origin/main...HEAD -- data-prism-architecture/src/test/resources/freeze`
- `signatures-and-outcome` read — AC6, AC7, AC8
  how: the reviewer checks that the diff only inserts in `DeclaredStartupRefusalTest` and changes no existing public signature, and reads the Outcome for the red run, M1 to M12 and the texts for 281.
- `full-verify` command — AC6, AC9
  run: `./mvnw -B verify`

## Out of scope
- Refusing a dot segment in `base-url` when the settings are read, and `JSON_SOURCE_BASE_URL_MISMATCH`.
- Refusing a JSON `path` that is a full URL, which today replaces `base-url`: see `PLAN.md`, "279 follow-ups".
- Hand-written adapters, which build their own client. An interface's own url, which is Spring's.
- `CHANGELOG.md` and every docs page (281).

## Outcome
Verified at `fd3f1aced759149bea40e45a88fadea3453ee457` and merged into the record branch as `fa813f8c` on 2026-12-23. The path of `base-url` is now sent as it is configured on all three routes, and a `%XX` in the `path` of a record or JSON source is sent as written, with the subject always encoded whole. `SourceUriFactory` builds the URI.

**Checks.** At `fd3f1ace` the full verify passed: 6,491 tests, 0 failed, 3 skipped (two `AuditRetentionConfigurationTest` cases that need a case-insensitive filesystem, and the opt-in `LinkTimingSoakTest`). It ran in four parts, as for 332. The code review is clean and the acceptance check approved, both at `fd3f1ace`. The final review compared about 394,000 random inputs with `main`. The branch was tested without the merges of 331 and 332; they share no file with it, and CI on the pull request tests them together.

**Red first (AC7)**, on base `12ba139` with the tests only (n-yg5f): 106 run, 44 failed (23 of AC1, 8 of AC3, 2 of AC4, 2 of AC5, 9 of AC10). The first fix round was red with 4 of 78 (`/my%a%20loans` and `/my%2%20loans`, record and JSON, nothing thrown; n-zp9f), and the second with 3 errors of 81 (invalid URI scheme: `my%20loans:v1` with no base path and under `/api/`, `%41b:c`; n-hz5c). At the end the check passed 117 of 117 and the `connectors-rest` tests 890 of 890.

**Mutations**, in a scratch copy, each failed (n-yg5f): M1 the AC1 `cafe` + U+0301 rows (3 routes); M2 AC1 `%2F`, `%7E` and `%7B`; M3 the AC3 `/my%20api` rows (7); M4 AC1 interface `/café`; M5 with only the probe's client changed, AC1 interface `/my%20api` and 10 more, and with only the calls' client, the same plus AC4 `%2e%2e` and `.%2E`; M6 AC4 no leading slash; M7 AC4 the url that becomes a host; M8 AC4 `{region:.*}`; M9 AC5 record and JSON, and the AC10 dot rows; M10 AC2 `/a//b` (3 routes); M11 AC10 space path with the subject of AC3, record and JSON; M12 AC10 `%2F`, record and JSON. M11 fails AC10 rows and no AC3 row, because it was applied only to templates that carry `%XX` and the AC3 templates carry none. After round 2 (n-hz5c) M11 also fails with the mark subject `%20xpMark0z`, M12 fails `a%2Fb` and others, putting the subject in first fails that mark subject, and removing the collision loop fails `MarkInPath`.

**Interfaces.** An interface client keeps `baseUrl` and wraps the guard in `SourceUriFactory.sending`, so anything above the request factory of an interface source, such as a `RestClient` interceptor, still sees `base-url` in its doubled form.

**For 281 (AC8).** The CHANGELOG line: "The path of base-url is now sent as configured: a percent-encoding is no longer encoded a second time (%20 went out as %2520), and an interface source with such a base-url now starts. A %XX in the path of a record or JSON source is sent as written; a path that relied on it arriving as %25XX must now say %25XX."

`docs/configuration.md`, `base-url`: "The path of base-url is sent as you configure it. A percent-encoding is kept byte for byte, a character that a URI cannot carry is percent-encoded as UTF-8, and // is merged into /. An encoded dot segment (%2e) in it is refused like a plain one."

`docs/configuration.md`, `path`: "In the path of a record or JSON source, % followed by two hex digits is sent as written, in the path and in the query. Any other % is not an encoding: in a query or at the very end it is sent as %25, elsewhere each call fails and nothing is sent. The url of an HTTP interface source is different: it is written unencoded, and a % in it is encoded."

**Findings.** f-nex6 and f-9vkn (the residual of 279 D17) are closed. f-374x and f-8sf7 were fixed in the two rounds.

**Follow-ups**, in `PLAN.md`: f-pjx1 and f-qcye (P3, test gaps), f-5dbw (NOTE, cannot start once 334 lands), and the implementer's remark, read and not run, that `RestSources.load` appears to accept a `base-url` with a query or user-info.
