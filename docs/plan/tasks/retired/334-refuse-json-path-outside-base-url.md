# 334 — Refuse a JSON source `path` that is not a path under `base-url`

**Repo:** `.`
**Release:** 0.9.0 (refuses sources that start today, so it must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 331 and 335 have merged
**Depends on:** 331 (edits `RefusalGuide.java`, `JsonSourceStartupRefusalTest.java`, `docs/configuration.md` and the register) and 335 (edits `RefusalGuide.java`, `docs/configuration.md` and the register, so never beside this)
**Blocks:** 280 and 281. The Owns here do not meet those of 332 and 333, so it may run beside them.
**Decisions:** that such a `path` refuses, and with which code, by the owner (2026-12-23); D1 to D3 by the planner, D4 by the orchestrator under the owner's delegation; D5 by the coordinator and orchestrator (2026-12-24) while the owner was away, open to the owner's change before the merge.
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/RestSource.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSources.java *(`checkTransport` only)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/SourcePathCheck.java *(one new method: D2)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/RestSourceTest.java *(insertions only)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/JsonSourceStartupRefusalTest.java *(insertions only)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java *(the `JSON_SOURCE_PATH_INVALID` entry only)*
- docs/configuration.md *(the `JSON_SOURCE_PATH_INVALID` row only)*
- docs/plan/design/contract-register.md *(the `JSON_SOURCE_PATH_INVALID` row only)*

## Goal
A `path` in a `json-sources:` file may be a full URL. Spring then drops `base-url`: the subject id goes to the other host, in plain HTTP too, although startup promises HTTPS outside fixture development. Other paths reach the right host with a wrong request. Refuse at startup, with `JSON_SOURCE_PATH_INVALID`, every `path` whose request would not be under `base-url` or would not carry the subject. `RestSource` makes the HTTPS promise, so it refuses the same paths for every caller.

## Context
Line numbers are at 76bc0629. "Run" means programs and a scratch copy compiled outside the repository on 2026-12-23 (Spring 7.0.9, Java 21), without Maven.
- **Where.** `ConfiguredJsonSources.checkTransport` (:384) and `RestSource` (:55) check only that `{subject}` occurs once. `RestDataSourceAdapter.java:71` gives `path` to Spring, which first reads it as a URI of its own. The record route is safe: `DeclaredSourcesRegistrar.requireSubjectPath` (:252).
- **Today** (run), under `https://api.example.invalid/v1`:

| `path` | What each call does |
|---|---|
| `http://other…/{subject}`, `https://{subject}/x` | goes to that host, which in the second the subject names |
| `http:/customers/{subject}` | goes to the host of `base-url`, in plain HTTP |
| `/customers#{subject}`, `/{{subject}}`, `//user:x{subject}@` | sends the same request for every subject. Nothing compares the identifier in the body with the one asked for, so one person's record answers for everyone |
| `/search?where={"id":"{subject}"}` | sends `where=C-1`: Spring reads the whole filter as one variable |
| `/a/{region}/{subject}`, `//other…/{subject}`, `loans:search/{subject}` | throws before anything is sent; the source counts as failed (this half read) |
| `customers/{subject}` | sends `/v1customers/C-1`; a 404 there reads as "no record". It is right under a `base-url` with no path or one that ends in `/` |

- **Right today** (run): a query, a fragment after `{subject}` (it is not sent), `?id={subject}`, literal braces such as `opts={}`, and `/Customers('{subject}')`.
- **Nothing in the repository is refused.** Every `RestSource` and every JSON `path` in code, tests, fixtures, examples, `load-test/` and docs starts with one `/` and has `{subject}` as its only brace (searched by script). With the check prototyped the connector's 803 tests pass as they are.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Fixtures are invented; domains are `.invalid` or `.example`. Mutations run in a scratch copy.

## Decisions
| | Decided | Rejected |
|---|---|---|
| D1 | `RestSource` refuses for every caller, with an `IllegalArgumentException`. `checkTransport` refuses first, with the code and `where`, as its Javadoc says. | Only `checkTransport`: an application that builds a `RestSource` or uses `RestSources.fromYaml` keeps the hole. |
| D2 | Both ask one package-private method. It refuses a scheme, as Spring's parser reads one, a leading `//`, and `{subject}` after a `#`. Then Spring builds the URL twice on a fixed base, once with a value and once with that value written into the text; if the two differ, or a build fails, `{subject}` is not the one variable. Each `%` is asked as `%25`. Of 3 million random paths it passed none that the adapter gets wrong, but for D3's `%` (run). | The record route's text rule: it refuses a query, a fragment and `opts={}`. Looking only for a host: `//user:x{subject}@` has none. Looking for the value in the URL: `where=C-1` has it. Asking on the real `base-url`: one that Spring cannot parse would be blamed on `path`. |
| D3 | A full URL is refused even if it names the host of `base-url`. A lone `%`, as in `/x/5%/{subject}`, still starts and fails each call: 333 leaves it so. | |
| D4 | A `path` with no leading `/` refuses only where it would be glued to the last segment of `base-url`: `base-url` has a path that does not end in `/`, and `path` starts with neither `/` nor `?`. Of the sources that work today this refuses only those glued on purpose, such as `/api-` with `v2/{subject}`, and they can be rewritten to send the same request (run). | Refusing it always, as the record route does: sources that work today would no longer start. Putting a `/` between the two: a source glued on purpose then silently calls another URL, and it needs 333's files. |
| D5 | AC1 and AC2 gain a row: a plain `http` URL on the host of an `https` `base-url` with no path (f-p5yz). The other same-host row is also refused by D4, so a same-host exemption in the scheme check passed every row and would send the subject in plain HTTP. Decided 2026-12-24 by the coordinator and orchestrator while the owner was away; open to the owner's change before the merge. | Moving the existing same-host row to a `base-url` with no path: it loses the case outside the `base-url` path. Accepting the gap. |

## Acceptance
- [ ] AC1 A `json-sources:` file with each of these refuses startup with a `StartupRefusalException`, code `JSON_SOURCE_PATH_INVALID`, `where` `customers path`, no cause and no configured value in it, one row each. Under a `base-url` with no path, so that only the scheme is at fault: `http://other…/{subject}`, the same with `HTTPS://`, `https://{subject}/x`, `http:/x/{subject}`, `loans:search/{subject}`, and a full URL in plain `http` on the host of an `https` `base-url` (D3, D5). Under one whose path ends in a name: a full URL on the host of `base-url` but outside its path (D3), `//other…/{subject}`, `//user:x{subject}@`, `/x#{subject}`, `/x/{region}/{subject}`, `/x/{{subject}}`, `/x?where={"id":"{subject}"}`, `x/{subject}`.
- [ ] AC2 `new RestSource(…)` refuses the same 14 with an `IllegalArgumentException` that names the source and shows no configured value, and `RestSources.fromYaml` refuses a full URL in the same way.
- [ ] AC3 `RestSource` accepts each of these and the adapter's URL is that of today, and a JSON source starts with each, one row each: `/customers?id={subject}`, `/customers/{subject}#part`, `/Customers('{subject}')`, `/a:b/{subject}`, `/search?opts={}&id={subject}`, `/customers/{subject}?back=https://x.example.invalid/`, `?id={subject}`, and `customers/{subject}` under a `base-url` with no path and under one that ends in `/`. A JSON source also starts with `/x/5%/{subject}`, `/../{subject}` and `/x/%2e%2e/{subject}`.
- [ ] AC4 The hint and the docs row of `JSON_SOURCE_PATH_INVALID` say that `path` starts with `/`, names no scheme and no host, and has `{subject}` as its only variable, before any `#`. The row's "When" and the register row name the new causes. No file in `freeze/` changes, `codes.txt` included.
- [ ] AC5 No existing test, assertion or public signature changes.
- [ ] AC6 Red first: the 29 rows of AC1 and AC2 fail on the base (25 run). In a scratch copy each mutation fails a named row (M1 to M13 run on the prototype). M1: `RestSource` does not ask (AC2). M2: only `RestSource` asks (AC1). M3: a host is looked for, not `//` (`//user:x{subject}@`). M4: only `http://` and `https://` are a scheme (`HTTPS://`, `http:/x`, `loans:search`). M5: the fragment is ignored (`/x#{subject}`). M6: any fragment is refused (AC3). M7: it is enough that the URL holds the value (`?where=`). M8: any other brace is refused (AC3, `opts={}`). M9: a failed build passes (`{region}`). M10: the `/` is always asked for (AC3). M11: it never is (`x/{subject}`). M12: `%` is asked as it is (AC3, `5%`). M13: the message shows the path (AC1, AC2). M14: a full URL on the host of `base-url` is let through, by the scheme check only or by the whole check; each form fails the D5 row (AC1, AC2).
- [ ] AC7 The Outcome gives the CHANGELOG line for 281.
- [ ] AC8 `./mvnw -B verify` passes. It runs `RefusalGuideCoverageTest`, which compares the hint with its row.

## Checks
- `path-rule` test — AC1, AC2, AC3
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=RestSourceTest,JsonSourceStartupRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*.xml`
  min-passing: 175  max-skipped: 0
  (`RestSourceTest` 31 = 7 existing + 15 for AC2 + 9 for AC3; `JsonSourceStartupRefusalTest` 144 = 118 after 331 + 14 for AC1 + 12 for AC3.)
- `freeze-files` command — AC4
  run: `git diff --exit-code origin/main...HEAD -- data-prism-architecture/src/test/resources/freeze`
- `texts-and-outcome` read — AC4, AC5, AC6, AC7
  how: the reviewer reads the hint, both rows and the diff of the two test classes (insertions only), and the Outcome for the red run, M1 to M14 and the CHANGELOG line.
- `full-verify` command — AC4, AC5, AC8
  run: `./mvnw -B verify`

## Out of scope
- `base-url` itself, a dot segment in `path` (refused on each call today) and a `%` in it (333).
- The record and interface routes. `CHANGELOG.md` and the rest of `docs/configuration.md` (281).

## Outcome
Verified at `e0755ee9c6a7bef37f3e47e21d0e7adba01d945b` and merged into the record branch as `40711ef0` on 2026-12-24. The merge of the pull request into `main` waits for the owner's approval. Startup now refuses, with `JSON_SOURCE_PATH_INVALID`, a JSON source whose `path` names a scheme or a host (also the host of `base-url`, and a leading `//`), has `{subject}` after a `#`, has any variable other than the one `{subject}`, or has no leading `/` where it would be glued to the last segment of `base-url`. `RestSource` refuses the same paths with an `IllegalArgumentException`, also through `RestSources.fromYaml`.

**A deployment can be affected.** A source with such a `path` starts today and is refused after this change. Set `path` to a path under `base-url` that starts with `/`, and put the host in `base-url`.

**D5.** The coordinator and orchestrator decided D5 on 2026-12-24 while the owner was away. The owner did not decide it and may change it before the merge.

**Checks.** At `e0755ee9` the full verify passed, run in four parts: 6,589 tests, 0 failed, 3 skipped. The `path-rule` check passed 175 of 175 and no file in `freeze/` changed. The first code review found one P2, a test gap (f-p5yz), which D5 settles. The second full code review is clean at `e0755ee9`; it tried about 7 million random paths and no bad path was accepted. The acceptance check approved.

**Red first (AC6).** 27 of the 29 rows of AC1 and AC2 were run on the base `641942ae` and failed there: 173 tests ran and exactly those 27 failed. The two D5 rows were not run on the base. That they fail there follows from reading (f-v1pd): nothing in `RestSource` or `checkTransport` at that commit refuses the path.

**Mutations**, in a scratch copy. M1 to M13 were run on the build before the D5 row and are not recorded as rerun. `R` is `RestSourceTest` and `J` is `JsonSourceStartupRefusalTest`.

| Mutation | Rows that failed |
|---|---|
| M1 `RestSource` does not ask | every AC2 row in `R`, the YAML test included |
| M2 only `RestSource` asks | every AC1 row in `J` |
| M3 a host is looked for, not `//` | `R` and `J`, `//user:x{subject}@` |
| M4 only `http://` and `https://` are a scheme | `R` and `J`, `HTTPS://`, `http:/x`, `loans:search` |
| M5 the fragment is ignored | `R` and `J`, `/x#{subject}` |
| M6 any fragment is refused | `R` and `J`, `/customers/{subject}#part` |
| M7 it is enough that the URL holds the value | `R` and `J`, `?where=` |
| M8 any other brace is refused | `R` and `J`, `opts={}` |
| M9 a failed build passes | `R` and `J`, `{region}`, `{{subject}}`, `?where=` |
| M10 the `/` is always asked for | `R` and `J`, `customers/{subject}` under both `base-url` forms |
| M11 the `/` is never asked for | `R` and `J`, `x/{subject}` |
| M12 `%` is asked as it is | `J`, `5%` |
| M13 the message shows the path | every refusal row |

M14 (a full URL on the host of `base-url` is let through) was run in both forms, by the whole check and by the scheme check only, by the second code review, in both test classes; each form fails the D5 row. Before that row, the form that exempts only the scheme check passed every row.

**For 281 (AC7).** The CHANGELOG line: "A JSON source (and RestSource) whose path is not a path under base-url now refuses to start (JSON_SOURCE_PATH_INVALID): one that names a scheme or a host, including a full URL on the host of base-url or a leading //; has {subject} after a # or another {variable}; or lacks a leading / where it would join the last segment of base-url." 281's brief already holds a longer line for 334. The two agree on what is refused. 281's also names braces around `{subject}`, says what a full URL did before, names `RestSources.fromYaml` and gives the remedy.

**Findings.** f-p5yz is settled by D5. f-v1pd asks that the record say what was run and what was read, which "Red first" above does.

**Follow-ups**, in `PLAN.md`: f-wncp (NOTE, for 281).
