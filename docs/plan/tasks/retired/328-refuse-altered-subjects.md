# 328 — Refuse a subject that would reach a source altered

**Repo:** `.`
**Priority:** high (wrong-subject defect; owner decision 2026-12-19: a separate task, required before 0.9.0, and the outcome is refusal, not silent re-encoding)
**Base branch:** `origin/main` once 325 and 327 have merged
**Depends on:** 325 (Owns overlap on `RestDataSourceAdapter.java` and `docs/extending.md`), 327 (adds `SOURCE_SUBJECT_NOT_ALLOWED` and the header predicate this task adds to; Owns overlap on `OutboundHeaderGuard.java`, `DeclaredSourcesRegistrar.java`, the register, `docs/extending.md` and `docs/tools.md`)
**Decisions:** D1 to D8 below are the planner's recommendations. The owner accepted D4, D5 and D8 as recommended and added D9 on 2026-12-21, and added D10 on 2026-12-22 after the first code review (f-r043), so none is open.
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/RestDataSourceAdapter.java *(the check before the call, and its Javadoc)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/OutboundHeaderGuard.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourcesRegistrar.java *(`Argument`, `argumentOf`, `interfaceAdapter` and `probe` only)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourceSettings.java *(`guard` and `clientBuilder` only)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/AlteredSubjectTest.java *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/AlteredSubjectDeclaredTest.java *(new; its fixtures and its raw-byte server are nested in it)*
- docs/plan/design/contract-register.md *(the `SOURCE_SUBJECT_NOT_ALLOWED`, `SOURCE_HEADER_NOT_ALLOWED` and `INVALID_DECLARED_SOURCE` rows only)*
- docs/extending.md *(the declared-source section and the hand-written adapter's `fetch` paragraph only)*
- docs/tools.md *(the `REFUSED` status row only)*

## Goal
Some subjects are changed on the way to a source, so the source is asked about a different subject and can return another person's data under this caller's request. Over HTTP/1.1, for example, the header subjects `Lé1` and `Lè1` both arrive as `L?1`. Refuse such a call before anything is sent, through `SourceCallRefusedException`, on every route Data Prism itself sends. A subject that arrives unchanged today is still served, apart from the cases in D4 and D9. D9 also closes a related hole: a `String` body declared as JSON or form data lets the caller write the whole document.

## Context
**What was run** (2026-12-19, at 326's head 84770992; JDK 25.0.4, spring-web 7.0.9; scratch programs outside the repository). Each declared shape ran against a loopback server that shows the raw bytes. Characters U+0000 to U+02FF and 13 boundary values were placed first, inside and last in the subject. The header, default `String` body and path shapes also ran over TLS against Tomcat, with HTTP/2 and with HTTP/1.1.

| Route | Altered today | Sent unchanged |
|---|---|---|
| `@RequestHeader` | Outer spaces and tabs are dropped by the JDK request builder itself, not by the receiver, so on HTTP/2 too. U+0080 to U+00FF become `?` on HTTP/1.1 only; on HTTP/2 they arrive intact. | U+0021 to U+007E; inner spaces and tabs |
| `@PathVariable`, `@RequestParam` as query or form, record route, `RestDataSourceAdapter` | a lone surrogate becomes `?` (`%3F`) | everything else |
| `String` `@RequestBody` | whatever the body's charset cannot encode becomes `?` (U+FFFD in UTF-16). Some charsets also encode a character to the bytes of another one: in Shift_JIS and EUC-JP `L\u00A51` arrives as `L\1` and `L\u203E1` as `L~1` (run 2026-12-22 at 13fd218f). UTF-8, UTF-16, US-ASCII, ISO-8859-1 and windows-1252 have no such character (scan of the BMP). | everything else, outer spaces included |
| record `@RequestBody` | a lone surrogate, when the body is not UTF-8 JSON: U+FFFD in `application/json;charset=UTF-16BE`, U+2431 in `application/yaml` | in UTF-8 JSON, everything: a lone surrogate goes out as the JSON escape `\uD800` |
| `@PathVariable` whose name is not in the url, or only after `#` | the subject is **never sent**: `/loans` is requested for every subject, and startup accepts the declaration | — |

- **The charset of a `String` body** (run): the one the final `Content-Type` names; else UTF-8 for `application/json`; else ISO-8859-1. With no `contentType` declared, the client sends `text/plain;charset=ISO-8859-1`. With `contentType = "text/plain"` the bytes are the same but no charset is named.
- **Only read, not run.** Link follows and both tools reach an adapter through the one call at `SourceFanOut.java:684`, so they take the routes above. `ConfiguredJsonDataSourceAdapter.java:59` delegates to `RestDataSourceAdapter`, which was run directly with `ObjectNode` and a default client; the mTLS client was not run. A blank subject cannot reach a source from a tool call or an identity resolver (`ContextRequest.java:71`, `IdentityResolver.SourceRef`). A link key can be all spaces (`LinkBuilder.java:307-311`); the outer-space rule covers it.
- **Where the guard sits.** `OutboundHeaderGuard.execute()` sees the final headers of every interface-route call, and `forCall` gives it the subject. The record route also passes through it, but without a subject, and configured JSON sources do not use it.
- `Harness` decodes bodies as UTF-8, so the body rows need a server that keeps the raw bytes. `RuntimeRefusalTypeTest` is the pattern to follow.
- Mutations run in a scratch copy, never in the shared worktree (`docs/conventions.md:322-343`). Build with `-am`. Fixtures are invented; domains are `.invalid` or `.example`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## The rule
A refused call sends nothing. "Well-formed" means no lone surrogate.

| Route | Refuse when the subject | Code |
|---|---|---|
| `@RequestHeader` | starts or ends with a space or tab, or holds U+0080 to U+00FF (327 already refuses what the JDK refuses) | `SOURCE_HEADER_NOT_ALLOWED` |
| `@PathVariable`, `@RequestParam` (query and form) | is not well-formed | `SOURCE_SUBJECT_NOT_ALLOWED` |
| `String` `@RequestBody` | does not equal itself after being encoded and then decoded in the body's charset, as in Context (D10) | `SOURCE_SUBJECT_NOT_ALLOWED` |
| record `@RequestBody`, JSON in UTF-8 | never | — |
| record `@RequestBody`, any other `Content-Type` | is not well-formed | `SOURCE_SUBJECT_NOT_ALLOWED` |
| record route, configured JSON, direct use of `RestDataSourceAdapter` | is not well-formed | `SOURCE_SUBJECT_NOT_ALLOWED` |

At startup, a `String` `@RequestBody` whose final `Content-Type`, as the probe records it, is not `text/plain` (with any charset) refuses with `INVALID_DECLARED_SOURCE` (D9). The message names the remedies: a record body for JSON, `@RequestParam` for form data.

## Decisions (recommendation first)
| | Question | Recommended | Alternatives, and why not |
|---|---|---|---|
| D1 | Code on the header route | Reuse `SOURCE_HEADER_NOT_ALLOWED`, as 327's D1 does for an illegal value. One bad header subject then has one code. | `SOURCE_SUBJECT_NOT_ALLOWED`: U+00E9 and U+0141 in the same header would get different codes. |
| D2 | Code on every other route | Reuse 327's `SOURCE_SUBJECT_NOT_ALLOWED`: this source cannot be asked about this subject. `codes.txt` is unchanged. | A new code: a second frozen code with the same meaning and remedy. |
| D3 | Where the check sits | Two points. (1) `OutboundHeaderGuard.execute()` for every interface shape: it has the call's subject and the final `Content-Type`. Each accepted shape names its binding kind, chosen in `argumentOf`, never null, and the rule switches over the kinds with no default, so a new shape does not compile without a rule. (2) `RestDataSourceAdapter.fetch`, before the URI is built: the record route, configured JSON and direct users all pass there. | In `SourceFanOut`: it does not know the route, so it would refuse subjects that a JSON body or a hand-written adapter carries correctly. Only in the guard: configured JSON sources do not use it, and an encoded `%3F` no longer shows whether the subject held `?`. |
| D4 **(owner, accepted)** | Header characters U+0080 to U+00FF, which HTTP/2 delivers intact | Refuse them always. This newly refuses subjects that an HTTP/2 source is served today. The protocol is only settled while connecting, can differ between two calls to one source, and is not known when the check runs. On HTTP/1.1, two people can become one subject. | Serve them over `https`: the defect stays for every HTTP/1.1 source. Percent-encode the header: the source must then decode it, which is the silent re-encoding the owner ruled out. |
| D5 **(owner, accepted)** | A `String` body outside ISO-8859-1 when no `contentType` is declared | Refuse, and document the remedy: `contentType = "text/plain;charset=UTF-8"` on the exchange serves every well-formed subject (run). | Data Prism sends UTF-8 by default and declares it. Correct encoding serves more subjects than refusing, and the interface route is unreleased. But it changes the bytes sent for U+0080 to U+00FF, which a source that ignores the charset would misread. |
| D6 | A `String` body whose `Content-Type` names no charset | Keep serving what the charset in use can encode. No information is lost, and a source that reads ISO-8859-1 is right today. Document that the charset should be named. | Refuse all non-ASCII there: newly refuses subjects served correctly today. |
| D7 | A lone surrogate in a UTF-8 JSON record body | Serve it: the JSON escape carries it unchanged. | One well-formedness rule for all routes: simpler, but newly refuses a subject sent correctly today. |
| D8 **(owner, accepted)** | A `@PathVariable` that never reaches the request | Refuse startup with the existing `INVALID_DECLARED_SOURCE`: the probe requires its subject in the final raw path or raw query. No subject can be served correctly by such a declaration, and the route is unreleased. | Refuse each call: the operator learns only from callers. Leave it to a follow-up: every caller keeps getting one fixed record as their subject's. |
| D9 **(owner, decided)** | A `String` body in a structured format (JSON, form, XML and so on), where the raw subject is the whole document: `{"loanId":"L-2"}` adds or replaces fields, gives one person a second pseudonym, and starts a new per-subject read budget | Refuse startup unless the `Content-Type` is `text/plain`. An ID such as `L-1` is not valid JSON by itself, so such a declaration barely works today. A source that wants a bare JSON value needs a hand-written adapter. | Check each call for syntax: every format needs its own rules, and one missed case reopens the hole. Encode the subject for the format: changes what Spring sends, and a source that expects the number `123` gets text. Document only: the hole stays. |
| D10 **(owner, decided 2026-12-22)** | A `text/plain` charset that can encode a character, but to the bytes of another one (f-r043) | Refuse the call unless the subject equals its own encode-then-decode in the body's charset. This also covers what the charset cannot encode, so it replaces that test. Subjects that arrive intact are still served in every charset. | Admit only named charsets at startup: refuses a Shift_JIS or EUC-JP source even for ordinary subjects, and the list needs upkeep. Keep "cannot be encoded": two people's subjects can reach the source as one. |

The refusal names the code, the source or declaration, the header name (through `StaticHeaders.safe`) where there is one, and a fixed sentence. It never shows the subject, a character of it, its position, a header value or a body. It has no cause and no log line.

## Acceptance
"Refused" means: `fetch` throws exactly `SourceCallRefusedException` with the code in "The rule", and the server receives no request. "Served" means: one request arrives and the subject decoded from its raw bytes equals the subject.
- [ ] AC1 `RestDataSourceAdapter` and `ConfiguredJsonDataSourceAdapter` each refuse `L\uD8001`, `L\uDC001` and `L1\uD800`, and each serve `L\uD83D\uDE00` and ` Lé 1 `.
- [ ] AC2 A `@RequestHeader` source refuses ` L1`, `L1 `, `\tL1`, `L1\t`, `L\u00801`, `L\u00E91` and `L\u00FF1`, and serves `L 1`, `L\t1`, `L~1` and `"L\1"`. One more test puts each of U+0000 to U+00FF first, inside and last: every subject is either refused or served.
- [ ] AC3 `@PathVariable`, query `@RequestParam` and form `@RequestParam` sources each refuse `L\uD8001` and `L\uDC001`, and serve ` Lé+1&\uD83D\uDE00 `.
- [ ] AC4 A `String` `@RequestBody` source, one row each: no `contentType` serves `Lé1` and refuses `L\u01411` and `L\uD83D\uDE00`; `text/plain` serves `Lé1` and refuses `L\u01411`; `text/plain;charset=UTF-8` serves `L\u01411` and refuses `L\uD8001`; `text/plain;charset=US-ASCII` refuses `Lé1`; `text/plain;charset=Shift_JIS` refuses `L\u00A51` and serves `L\1` and `L\u65E51`; `text/plain;charset=EUC-JP` refuses `L\u203E1`.
- [ ] AC5 A record `@RequestBody` source serves `L\uD8001` and `L\uD83D\uDE00` as `application/json`, and refuses `L\uD8001` as `application/json;charset=UTF-16BE`.
- [ ] AC6 A `@PathVariable("id")` method with url `/loans`, and one with `/loans#{id}`, refuse startup with `INVALID_DECLARED_SOURCE`. One with `/loans?ref={id}` starts and serves `L-1`. A `String` `@RequestBody` refuses startup with `INVALID_DECLARED_SOURCE`, one row each, for `contentType` `application/json`, `application/x-www-form-urlencoded` and `application/xml`, and for `application/json` set through `headers`; the message names the remedies in "The rule". A record `@RequestBody` sent as `application/json` serves the subject `{"loanId":"L-2"}` as the value of its one field.
- [ ] AC7 For one refusal of each interface binding kind and one of `RestDataSourceAdapter`, with a sentinel in the subject, neither the message nor the captured log holds the sentinel, and there is no cause. The interface test iterates over the binding kinds, so a new kind without a row fails.
- [ ] AC8 Through `SourceFanOut` with a breaker of threshold N, 3N refusals by a header source, and 3N by a configured JSON source, are `REFUSED` with the code as detail, and the next ordinary subject reaches the server.
- [ ] AC9 The existing tests in `connectors/rest/**` pass unmodified, 325's and 327's included. `codes.txt` and `spi-signatures.txt` are unchanged.
- [ ] AC10 The two runtime register rows state the rule and its surface per route, and the `INVALID_DECLARED_SOURCE` row covers D8 and D9. `docs/extending.md` states the rule, the remedy of D5, the advice of D6 and the startup refusals of D8 and D9 with D9's remedies, and tells a hand-written adapter to check that its own encoding keeps the subject. The `docs/tools.md` `REFUSED` row says that a configured JSON source can refuse before sending too.
- [ ] AC11 Red first and non-vacuous. Every refused row of AC1 to AC8 fails on the base. In a scratch copy, each mutation fails at least one named row. M1: the `RestDataSourceAdapter` check removed (AC1). M2: the outer space and tab rule removed (AC2). M3: U+0080 to U+00FF allowed in a header (AC2). M4: every `String` body checked as UTF-8 (AC4). M5: well-formedness required of UTF-8 JSON record bodies (AC5). M6: the startup check also accepts the subject in the fragment (AC6). M7: a `String` body of any `Content-Type` starts (AC6). M8: a `String` body checked only with `canEncode` (AC4).
- [ ] AC12 `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.

## Checks
- `altered-subjects` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC8
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest='AlteredSubjectTest,AlteredSubjectDeclaredTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*AlteredSubject*Test.xml`
  min-passing: 58  max-skipped: 0
  (AC1 10, AC2 12, AC3 9, AC4 12, AC5 3, AC6 8, AC7 2, AC8 2.)
- `existing-tests-and-freeze-unmodified` command — AC9
  run: `git diff --exit-code --diff-filter=MD origin/main...HEAD -- data-prism-connectors-rest/src/test data-prism-architecture/src/test/resources/freeze`
- `register-and-docs` read — AC10
  how: the reviewer reads the three register rows and the doc passages against "The rule" and D1 to D10.
- `red-first-and-mutations` read — AC11
  how: the Outcome shows the refused rows failing before the fix and M1 to M8 each failing a named row; the reviewer re-runs M5 in a clone.
- `module-verify` command — AC9, AC12
  run: `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify`
- `full-verify` command — AC12
  run: `./mvnw -B verify`

## Out of scope
- A source that parses a `text/plain` body as a structured format of its own: that is the source's contract. D9 covers the declared structured formats.
- What the request record does to the subject in its constructor or accessor: that mapping is the application's.
- A hand-written adapter, `QuickstartCustomerAdapter` included, and a custom `RestClient` that rewrites the request.
- A subject the source rejects after it is sent: 327's Out of scope.
- `SourceFanOut`, the breaker, `SourceCallRefusedException` (326), `SourcePathCheck` (325) and 327's two refusals.
- The other `docs/tools.md` passages, `docs/operations.md` and `CHANGELOG.md` (281). Give the CHANGELOG line in the Outcome.
- `RefusalGuide` (279): this task adds no startup code.

## Outcome
Landed 2026-12-22 as merge `f8590077`, verified at `a79f3fd188e52c3e4aae8fc5cd2bb772f27fdc4d`. A call whose subject would reach a source altered is now refused through `SourceCallRefusedException` before anything is sent, on every route Data Prism itself sends, and two declarations that could never send a subject correctly refuse startup with `INVALID_DECLARED_SOURCE` (D8, D9). The first code review found that a charset can encode a character to the bytes of another one (f-r043); the owner added D10, and the fix is in the final head. The D10 text of this brief was added on `main` after the branch was cut.

**Checks (from n-accw).** `altered-subjects` at `a79f3fd1`: 58 passed, 0 skipped (AC1 10, AC2 12, AC3 9, AC4 12, AC5 3, AC6 8, AC7 2, AC8 2). Module verify and full verify passed. `existing-tests-and-freeze-unmodified` exited 0 at `13fd218f` (n-66zm). The AC4 test is now `aStringBodyIsRefusedExactlyWhenItsCharsetWouldNotKeepTheSubject`.

**Red first.** At the final head 38 of 58 tests fail on the base, every refused row among them; the acceptance reviewer re-ran this. 36 of 54 was the count at `13fd218f`, before D10 (n-66zm). With `src/main` as at `13fd218f`, only the two new refused rows fail: Shift_JIS `L\u00A51` (row 9) and EUC-JP `L\u203E1` (row 12) (n-accw).

**Mutations, each in a scratch copy.**
- Run at `13fd218f` only (n-66zm): M1 (adapter check removed) fails 8; M2 (outer space and tab rule removed) fails 5; M3 (U+0080 to U+00FF allowed in a header) fails 6; M5 (well-formedness required of UTF-8 JSON record bodies) fails row 1 of `aUtf8JsonRecordBodyCarriesTheSubjectUnchanged`; M6 (the startup check accepts the fragment) fails row 2 of the never-reaches test; M7 (any `Content-Type` starts) fails the four not-plain-text rows. The reviewer re-ran M5 at `a79f3fd1`.
- Run at `a79f3fd1` (n-accw): M4 (every `String` body checked as UTF-8) fails AC4 rows 2, 3, 5, 8, 9, 12 and `noRefusalOfAnyBindingKindShowsTheSubject`; M8 (`canEncode` only) fails AC4 rows 9 and 12.

**Decisions.** D4, D5 and D8 were accepted and D9 added by the owner on 2026-12-21 (n-bgtj, n-bz3w); D10 on 2026-12-22 (n-8b6e). The binding kinds are a sealed interface, not an enum, because `freeze/enums.txt` is outside Owns.

**CHANGELOG line (for 281).** "A subject that would reach a source altered is now refused before anything is sent. On a declared HTTP-interface source, a `@RequestHeader` subject that starts or ends with a space or tab, or holds U+0080 to U+00FF (on HTTP/2 too), is refused with `SOURCE_HEADER_NOT_ALLOWED`. A subject with a lone surrogate is refused with `SOURCE_SUBJECT_NOT_ALLOWED` as a path variable, a query or form parameter, in a record body that is not UTF-8 JSON, on the record route, on a configured JSON source and through `RestDataSourceAdapter` directly. A `String` `@RequestBody` subject is refused with `SOURCE_SUBJECT_NOT_ALLOWED` unless it equals itself after encoding and decoding in the body's charset; with no `contentType` that charset is ISO-8859-1, and `contentType = "text/plain;charset=UTF-8"` serves every well-formed subject. Startup now refuses with `INVALID_DECLARED_SOURCE` a `@PathVariable` that never reaches the request, and a `String` `@RequestBody` whose `Content-Type` is not `text/plain`."

**Open findings.** f-vf5z (P3), f-prx9 (P3) and f-nqhn (NOTE) are follow-ups in `PLAN.md`. f-vfxq (NOTE) is undecided there and needs a decision before 0.9.0.
