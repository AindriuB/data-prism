# 327 — Refuse a subject that a declared source cannot send, instead of counting a source failure

**Repo:** `.`
**Priority:** high (owner decision 2026-12-19 on finding f-9pe8 of 326, note n-v4mt; required before 0.9.0)
**Base branch:** `origin/main` once 326 and 325 have merged
**Depends on:** 326 (adds `core.spi.SourceCallRefusedException` and the fan-out rule this task relies on; Owns overlap on `declared/**`, `freeze/codes.txt`, the register, `docs/extending.md`, `docs/tools.md` and `docs/audit.md`), 325 (Owns overlap on `docs/extending.md` only)
**Decisions:** D1 to D6 below are the planner's recommendations. The owner accepted D2 and D3 on 2026-12-19. Unchanged from 326: only `SourceCallRefusedException` is a refusal, and any other exception is a breaker-counted failure.
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/OutboundHeaderGuard.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/HttpInterfaceDataSourceAdapter.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourcesRegistrar.java *(`argumentOf`, `interfaceAdapter`, `probe` and `adapter` only)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourceRefusal.java *(one constant)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/SubjectRefusalTest.java *(new; its fixtures are nested in it)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/SubjectRefusalBreakerTest.java *(new)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(one insertion)*
- docs/plan/design/contract-register.md *(§3.1 only: one new row, and the `SOURCE_HEADER_NOT_ALLOWED` row)*
- docs/extending.md *(the guard paragraph and the Refusals table of the declared-source section only)*
- docs/tools.md *(the `REFUSED` status row only)*
- docs/audit.md *(the orchestrator's `DENY:<code>` row only)*

## Goal
On a `@DataPrismSource` HTTP interface, some subjects make the call fail inside Data Prism before anything is sent: a subject that is not a legal header value, and a subject that the application's request record rejects. The fan-out records each as an upstream `FAILED` and counts it toward the shared circuit breaker, so a caller who repeats such a subject opens a healthy source's breaker for everyone. Refuse these calls with a code through 326's `SourceCallRefusedException`, so the source is `REFUSED` for that call and its breaker is told nothing.

## Context
- **Header case.** `OutboundHeaderGuard.check` passes the subject header because its value equals the subject. The JDK client then throws `IllegalArgumentException` when the request is built, inside `request.execute()`. The client (JDK 25) refuses U+0000 to U+0008, U+000A to U+001F, U+007F and everything from U+0100 up, surrogates included.
- **Constructor case.** `DeclaredSourcesRegistrar.argumentOf` wraps the `InvocationTargetException` of `canonical.newInstance(subject)` in an `IllegalStateException`. `HttpInterfaceDataSourceAdapter.fetch` applies it before it builds the client.
- **The startup probe** (`DeclaredSourcesRegistrar.probe`) builds the argument from a fixed subject and drives the whole exchange, body writing included, over `ProbeTransport`, which sends nothing. A class that fails for every subject therefore refuses startup (`INVALID_DECLARED_SOURCE`).
- **What else fails before sending.** The planner ran 21 subjects (controls, non-ASCII, lone surrogate, blank, `%zz`, `{id}`, `?#&=;`, 20,000 and 500,000 characters) through every declared parameter shape and the record route, at 326's head 6e1cb73b over loopback:

| Route | Finding | Here? |
|---|---|---|
| `@RequestHeader` | illegal header characters: `IllegalArgumentException`, 0 requests | yes |
| record `@RequestBody` | constructor throws: `IllegalStateException`, 0 requests | yes |
| record `@RequestBody` | an accessor or serialiser throws while the body is written: `HttpMessageNotWritableException`, 0 requests | yes, same defect |
| record `@RequestBody` | constructor throws `StackOverflowError`, as `java.util.regex` can on a long subject: 0 requests | yes, same defect |
| `@PathVariable` | `.` and `..` only | done (278, 326) |
| `@RequestParam` (query and form), `String` `@RequestBody`, record route, configured JSON | none, apart from the record route's dot segments | 325 |
| correlation header | none: `CorrelationIdPolicy` limits it to legal header characters | no |

- `Harness` (same test package) gives a loopback server, the list of requests seen and a runner. `RuntimeRefusalTypeTest` is the pattern to follow. `SourceFanOut` and `new SourceCircuitBreaker(threshold, cooldown, clock)` are public.
- Mutations run in a scratch copy, never in the shared worktree (`docs/conventions.md:322-343`). Build with `-am`. Fixtures are invented; domains are `.invalid` or `.example`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## Decisions (recommendation first)
| | Question | Recommended | Alternatives, and why not |
|---|---|---|---|
| D1 | Code for an illegal header value | Reuse `SOURCE_HEADER_NOT_ALLOWED`. Its `call` surface is already "a final request header the guard refuses", and the guard makes this refusal too. | The new code of D2 for both cases: one failing subject header would then have two codes, depending on which guard rule it broke. |
| D2 **(accepted by the owner, 2026-12-19)** | Code for a request record that rejects the subject | Add one `call` code, `SOURCE_SUBJECT_NOT_ALLOWED`: this source cannot be asked about this subject. No existing code says that, and it becomes part of the frozen contract, so it is cheapest to add before 0.9.0. | `TOOL_INPUT_INVALID` is documented as raised before any source is called, and refuses the whole call. `INVALID_DECLARED_SOURCE` is a startup code that blames the declaration. The header or path code would be false. |
| D3 **(accepted by the owner, 2026-12-19)** | Does an exception from the application's own request class count as a pre-send refusal? | Yes, at two points only, where Data Prism itself calls that class with nothing sent: building the record, and writing it as the body (exactly `HttpMessageNotWritableException` from the exchange). The connector makes the refusal there; the fan-out is unchanged. The exception's type does not matter: a careless `substring` that fails on short subjects lets a caller open the breaker just as a deliberate check does. | Only `IllegalArgumentException`: leaves that hole. Keep counting it as a failure: the defect stays. Ask applications to throw `SourceCallRefusedException` themselves: an unprepared class stays exploitable. |
| D4 | Telling a rejected subject from a defect in the class | On such a failure, repeat the startup probe (same fixed subject, same `ProbeTransport`). If it still passes, the class works and this subject was rejected: refuse. If it fails, the class is broken for every subject: leave today's exception, a breaker-counted failure. It costs one offline probe on the failure path only. | No second probe: a class that breaks after startup would tell every caller that their subject is at fault, and would never reach the error metric. Judging by exception type: see D3. |
| D5 | What the refusal may say | Code, source or declaration, header name (through `StaticHeaders.safe`) and a fixed sentence. Never the subject, a header value, or the application exception's message or class name. No cause, no log line. | Exception class name: an application type name is of no use to the caller, and a log line can be added later. |
| D6 | Which header values are illegal | Exactly those the JDK client refuses, as a predicate checked against the JDK for every `char`. No subject served today is refused. | A stricter ASCII rule also changes subjects that are sent today; see Out of scope. Catching the client's exception: `execute()` can fail after sending. |

`Error`s: `StackOverflowError` from the constructor is treated as an exception under D3 and D4. Every other `Error` stays a failure.

## Acceptance
- [ ] AC1 For every `char` from U+0000 to U+FFFF, the guard's legality predicate gives the same verdict on `"a" + c + "b"` as `HttpRequest.newBuilder().header("X-Loan-Id", value)`.
- [ ] AC2 Over loopback, a `@RequestHeader("X-Loan-Id") String` source refuses subjects holding `\n`, `\r`, U+0000, U+007F, U+0141 and a lone surrogate. Each `fetch` throws exactly `SourceCallRefusedException` with `code()` `SOURCE_HEADER_NOT_ALLOWED`, and the server receives no request. Subjects `L-1` and `L\t1` are still sent.
- [ ] AC3 A record `@RequestBody` whose constructor accepts the probe and, for the real subject, throws `IllegalArgumentException`, `StringIndexOutOfBoundsException` or `StackOverflowError` (one row each) gives exactly `SourceCallRefusedException` with `code()` `SOURCE_SUBJECT_NOT_ALLOWED` and no request. So does a record whose accessor throws while the body is written. An accepted subject is still sent.
- [ ] AC4 A defect is not a refusal. When the class starts to fail for every subject after startup, in its constructor (one row) or in its accessor (one row), `fetch` throws something other than `SourceCallRefusedException`. The same holds for an `AssertionError` from the constructor for one subject only.
- [ ] AC5 A failure after sending is not a refusal: on a record-body source, a 500 answer and a 200 answer with an unreadable body each throw something other than `SourceCallRefusedException`.
- [ ] AC6 Through `SourceFanOut` with a breaker of threshold N: 3N calls refused by an illegal header value, by a constructor and by an accessor (one row each) are all `REFUSED` with the code as detail, the breaker stays closed, and the next ordinary subject reaches the server. N calls to the constructor that is broken for every subject (AC4) are `FAILED` and open the breaker.
- [ ] AC7 For each of the header, constructor and accessor refusals, with a sentinel in the subject and in the application exception's message: neither sentinel, nor the application exception's class name, is in the refusal's message or the captured log, and the refusal has no cause.
- [ ] AC8 Startup behaviour is unchanged: `DeclaredSourceRefusalsTest`, `OutboundHeaderGuardTest`, `GuardedCallsTest` and `RuntimeRefusalTypeTest` pass unmodified.
- [ ] AC9 `freeze/codes.txt` gains only `call SOURCE_SUBJECT_NOT_ALLOWED`, and `CodeSetFreezeTest` passes. `spi-signatures.txt` is unchanged.
- [ ] AC10 Register §3.1 has a shipped 0.9.0 row for `SOURCE_SUBJECT_NOT_ALLOWED` (when, surface as 326's rows, never the subject or the application's message, the probe rule of D4), and the `SOURCE_HEADER_NOT_ALLOWED` row covers an illegal subject value. `docs/extending.md` states both refusals, that the request record may reject a subject by throwing, and that a class failing for the probe subject too is a source failure. The code lists in the `docs/tools.md` `REFUSED` row and the `docs/audit.md` `DENY:<code>` row include the new code.
- [ ] AC11 Red first and non-vacuous. The refusal rows of AC2, AC3, AC6 and AC7 fail on the base. In a scratch copy, each mutation fails at least one named row. M1: the header check removed (AC2). M2: U+007F or U+0100 and above allowed (AC1). M3: the second probe removed, so every constructor failure is a refusal (AC4, AC6). M4: every `RuntimeException` from the exchange becomes a refusal (AC5). M5: the application exception's message appended to the refusal (AC7).
- [ ] AC12 `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.

## Checks
- `subject-refusals` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest='SubjectRefusalTest,SubjectRefusalBreakerTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*SubjectRefusal*Test.xml`
  min-passing: 25  max-skipped: 0
  (AC1 1, AC2 8, AC3 4, AC4 3, AC5 2, AC6 4, AC7 3.)
- `existing-guard-tests` command — AC8
  run: `git diff --exit-code origin/main...HEAD -- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourceRefusalsTest.java data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/OutboundHeaderGuardTest.java data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/GuardedCallsTest.java data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/RuntimeRefusalTypeTest.java`
  (`module-verify` runs them.)
- `freeze` test — AC9
  run: `./mvnw -B -pl data-prism-architecture -am test -Dtest='CodeSetFreezeTest,SpiSignaturesFreezeTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*FreezeTest.xml`
  min-passing: 2  max-skipped: 0
- `freeze-diff` read — AC9
  how: the `codes.txt` diff is that one insertion; `spi-signatures.txt` is not in the diff.
- `register-and-docs` read — AC10
  how: the reviewer reads the two register rows and the three doc passages against AC10 and D1 to D5.
- `red-first-and-mutations` read — AC11
  how: the Outcome shows the rows failing before the fix and M1 to M5 each failing a named row; the reviewer re-runs M3 in a clone.
- `module-verify` command — AC8, AC12
  run: `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify`
- `full-verify` command — AC12
  run: `./mvnw -B verify`

## Out of scope
- `SourceFanOut`, the breaker and `SourceCallRefusedException` (326), and the record route and `SourcePathCheck` (325).
- A subject the upstream rejects. A 400, 414 or 431, or a connection closed on a very long subject, comes after sending and is still a breaker-counted failure. It is a separate decision (PLAN follow-up).
- A subject that is sent but altered, so the upstream is asked about a different subject. That is a wrong-subject defect, not a failure before sending: 328 (`328-refuse-altered-subjects.md`).
- A request-record constructor that is slow rather than failing: it ends as `TIMED_OUT`, as a slow source does.
- A static header value the JDK client refuses: it fails every call, so no subject causes it.
- The other `docs/tools.md` passages, its code tables and `docs/operations.md` (281, finding f-n706), and `CHANGELOG.md` (281). Give the CHANGELOG line in the Outcome.
- Startup refusals and `RefusalGuide` (279): a `call` code needs no hint there.

## Outcome
Landed 2026-12-21 as merge `a9954dc0`, verified at `d4ab6616c05ad8650c9df6071ad990158278d97e` (build e-0b52, code review clean e-7zme, acceptance pass e-qj7s, test pass e-5z3b). On a `@DataPrismSource` HTTP interface, a subject that is not a legal header value is now refused with `SOURCE_HEADER_NOT_ALLOWED`, and a subject that the request record rejects, in its constructor or while it is written as the body, with the new `call` code `SOURCE_SUBJECT_NOT_ALLOWED`. Both are thrown as `SourceCallRefusedException` before anything is sent, so the source is `REFUSED` and the breaker is not told. A class that also fails for the startup probe's subject stays a breaker-counted failure (D4). One round.

**Checks (from n-7t5p).** `subject-refusals`: 25 passed, 0 skipped (min 25; AC1 1, AC2 8, AC3 4, AC4 3, AC5 2, AC6 4, AC7 3). `freeze`: 5 passed (min 2). `codes.txt` gained one line and `spi-signatures.txt` is unchanged. Module verify and full verify exited 0; Surefire printed the known self-fork hang line and no rerun was needed.

**Red first (n-7t5p, corrected by n-jdfw).** With the base `src/main` and a stub `isLegalHeaderValue` returning true, 17 of 25 tests fail: all 16 refusal rows and the predicate test. The other 8 pass on the base: `L-1`, the three AC4 rows, the two AC5 rows, the broken-record breaker row and the tab row. The tab row (`L\t1`) passes on the base and shows only that the call is sent, not that the tab arrives intact: the in-test server reads a header tab as a space, and the row expects a space.

**Mutations, each in a scratch copy, with the rows that catch each (f-v06g).**
- M1, header check removed: `anIllegalHeaderSubjectIsRefusedAndNothingIsSent[1-6]`.
- M2a (U+007F allowed) and M2b (U+0100 and above allowed): `theHeaderPredicateAgreesWithTheJdkClientForEveryChar`.
- M3, second probe always passes: `aConstructorThatFails...`, `anAccessorThatFails...` and `aRecordBrokenForEverySubjectOpensTheBreaker`.
- M4, every `RuntimeException` from the exchange refused: `aFailureAfterSendingIsNotARefusal[1,2]`.
- M5, application message appended: `aRefusalSaysNothing...[2,3]`.

**CHANGELOG line (for 281).** "A declared HTTP-interface source now refuses, before sending, a subject that is not a legal header value (`SOURCE_HEADER_NOT_ALLOWED`) or that its request record rejects (`SOURCE_SUBJECT_NOT_ALLOWED`, new). Neither counts toward the circuit breaker."

**Open findings.**
- f-w9t5 (NOTE): a custom serializer that calls `reportBadDefinition` for one subject only is still a breaker-counted failure with nothing sent. It is a `PLAN.md` follow-up.
- f-v06g (NOTE): the evidence correction, applied above.
- f-bfmb (P3): the `docs/extending.md` guard sentence did not limit the header rule to the subject header. Fixed in the record commit.

