# 325 — Refuse a REST source request whose path has a dot segment

**Repo:** `.`
**Priority:** high (security, owner-approved 2026-12-18)
**Base branch:** `origin/main` once 278 and 326 have merged
**Depends on:** 278 (introduces `SOURCE_PATH_NOT_ALLOWED` in `freeze/codes.txt` and the register, and the same rule on the interface route, finding f-f5xg; this task reuses the code and adds no new one), 326 (adds `core.spi.SourceCallRefusedException`, which extends `IllegalStateException`. Throw it for the refusal, not a plain `IllegalStateException`, so the source is `REFUSED` for that call and not counted toward the breaker. This replaces "so the source is `FAILED`" in Context and the breaker line in Out of scope. Owns overlap on `docs/extending.md`)
**Decisions:** the rule and the code are the owner's, made on f-f5xg for 278's interface route: refuse any request whose raw path differs from its normalised path (dot segments anywhere, percent-encoded forms included), before anything is sent, with `SOURCE_PATH_NOT_ALLOWED`. This task applies it to `RestDataSourceAdapter`. Where the check lives is the planner's, below.
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/RestDataSourceAdapter.java *(the check before the call, and its class and `uriFor` Javadoc)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/SourcePathCheck.java *(new, package-private)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/SourcePathCheckTest.java *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/RestDataSourceAdapterDotSegmentTest.java *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/recordroute/** *(new)*
- docs/extending.md *(only the record-route sentence near :40 that says a subject cannot escape; correct it to state the dot-segment refusal, f-2tqz)*

## Goal
`RestDataSourceAdapter` sends a subject of `.` or `..` to the upstream as a dot segment, so a client-supplied subject can reach a different resource under `base-url`. Make the adapter refuse, before anything is sent, any request whose path contains a dot segment, with the runtime code `SOURCE_PATH_NOT_ALLOWED` that 278 introduces. That closes the gap on the `@DataPrismSource` record route and on configured JSON sources, which both fetch through this adapter.

## Context
- **The gap.** `RestDataSourceAdapter.java:61-63` expands the path template with the subject as a URI variable. Spring strictly encodes it but leaves the unreserved `.` alone. Under `https://api.example.invalid/api` with `/loans/{subject}/history`, subject `..` gives raw path `/api/loans/../history`, which an RFC 3986 upstream serves as `/api/history`; with `/loans/{subject}`, it serves `/api/`. `fetch` (`:76-93`) sends that URI as is. The class Javadoc (`:17-21`) and `uriFor`'s (`:56-59`) say traversal cannot escape; that is true for `/` but not for a whole-segment `.` or `..`.
- **Released.** `RestDataSourceAdapter` is in every release from `v0.1.0` to `v0.8.0` (first added in 8d2dcab4, S5). `uriFor` is the same in `v0.1.0`, and the file is byte-identical between `v0.8.0` and `main`. In 0.8.0 it is reached by configured JSON sources (`ConfiguredJsonDataSourceAdapter.java:39` delegates every fetch to it) and by any application that builds it directly (it is public, with a public constructor). The `@DataPrismSource` record route is not released: it arrives with 278 in 0.9. 0.8.0 users of configured JSON sources are exposed today. The owner declined a 0.8.1 patch release (note n-fmfz, 2026-12-18): the fix ships with the next minor.
- **The rule (owner, f-f5xg).** Split the raw path of the final request URI on `/`. Decode `%2E` and `%2e` to `.` in each segment. If any segment is then exactly `.` or `..`, refuse. A segment that only contains dots among other characters (`...`, `.hidden`, `a.b`, `..a`) is not a dot segment. Do not implement the rule as `uri.normalize()` comparison: `java.net.URI.normalize` leaves a leading `..` in place, so `/..` (template `/{subject}`, base-url with no path) would pass.
- **Where the check runs.** In `fetch`, on the URI `uriFor` returns, before `client.get()`. Nothing is sent and no connection is opened for a refused call. The refusal is an `IllegalStateException` whose message starts `SOURCE_PATH_NOT_ALLOWED: ` and names the source, never the subject, the path or the base-url (278's `DeclaredSourceRefusal.of` form). It propagates to the fan-out like any other source error, so the source is `FAILED` for that call, as 278 does for its interface-route refusal.
- **Reuse of 278's check.** 278 places its check in `connectors.rest.declared` (package-private, in 278's Owns), and `declared` depends on `connectors.rest`, not the reverse. Read what 278 merged. If its predicate is reachable from `connectors.rest` without a dependency on `declared`, call it. Otherwise put the predicate in `SourcePathCheck` here, with the same verdicts on the rows below, and name the duplication in the Outcome as a follow-up (278's guard could call `SourcePathCheck` once it is visible to `declared`).
- **Record route.** 278's `DeclaredSourcesRegistrar` builds the record route as `new RestDataSourceAdapter(source, client, type)` (`DeclaredSourcesRegistrar.java:249` at f812c31f). This task changes no file in `declared/**`. Its record-route test lives in `recordroute/**` and boots the route through Spring as an application does (the connector's `spring.factories` initialisers and the auto-configuration packages; `declared/**` test helpers are package-private and 278's). If 278's merged guard already refuses this case on the record route, say so in the Outcome: that row is then not red before this task's fix.
- Pattern to follow: `RestDataSourceAdapterHttpTest.java:38-76` (JDK `HttpServer` on loopback, recording raw paths); `ConfiguredJsonDataSourceAdapterHttpTest.java:64-72` (building a configured JSON adapter). Give the base-url a path prefix (`http://127.0.0.1:<port>/api`), or the climb stays inside the server's root and a test cannot tell the difference.
- Mutations run in a scratch copy, never in the shared worktree (`docs/conventions.md:322-343`). Build with `-am`.
- Fixture values are invented; domains in docs and comments are `.invalid` or `.example`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## Acceptance
- [ ] AC1 `SourcePathCheck` (or 278's predicate, if reused) refuses each of these raw paths: `/api/loans/../history`, `/api/loans/./history`, `/api/loans/..`, `/api/loans/.`, `/..`, `/.`, `/api/loans/%2E%2E/history`, `/api/loans/.%2e/history`, `/api/loans/%2e/history`, `/api/%2E%2E`. It accepts each of: `/api/loans/L-1/history`, `/api/loans/.../history`, `/api/loans/.hidden`, `/api/loans/a.b`, `/api/loans/..a`, `/api/loans/a..`, `/api/loans/%252E%252E/history`, `/api/loans/..%2F..%2Fadmin`. One test case per row.
- [ ] AC2 Over the wire, a `RestDataSourceAdapter` with base-url `http://127.0.0.1:<port>/api` refuses subjects `.` and `..` under template `/loans/{subject}/history` and under `/loans/{subject}`, and one with base-url `http://127.0.0.1:<port>` refuses subject `..` under `/{subject}`. Each refusal's message starts with `SOURCE_PATH_NOT_ALLOWED: `, and the in-test server receives no request.
- [ ] AC3 Over the wire, under base-url `http://127.0.0.1:<port>/api` and template `/loans/{subject}/history`, subjects `...`, `.hidden`, `a.b`, `%2E%2E` and `../../admin` are each served: the server receives one request whose raw path starts with `/api/loans/` and has exactly one segment between `/api/loans/` and `/history`.
- [ ] AC4 A refusal's message names the source and contains neither the request's raw path nor `history`, `127.0.0.1` nor the base-url path. Nothing the adapter logs for a refused call contains the raw path.
- [ ] AC5 A `ConfiguredJsonDataSourceAdapter` under the same base-url and template refuses subject `..` with `SOURCE_PATH_NOT_ALLOWED` and sends nothing; the same adapter serves subject `L-1`.
- [ ] AC6 Record route: a `@DataPrismSource(name = "loans", path = "/loans/{subject}/history")` record with `dataprism.sources.loans.base-url` set to `http://127.0.0.1:<port>/api`, booted through Spring, refuses subject `..` with `SOURCE_PATH_NOT_ALLOWED` and the server receives no request; subject `L-1` is served.
- [ ] AC7 Red first and non-vacuous. The AC1 refused rows and the AC2, AC5 rows fail on the tree without the fix. Each of these mutations, in a scratch copy, fails at least one row: removing the check from `fetch`; checking `!uri.normalize().equals(uri)` instead of segments; not decoding `%2E`; treating any segment that contains `..` as a dot segment. The Outcome lists each with the failing rows.
- [ ] AC8 No new code: `freeze/codes.txt` is unchanged, and `CodeSetFreezeTest` passes. The class Javadoc and `uriFor`'s Javadoc state that a whole-segment `.` or `..` is refused with `SOURCE_PATH_NOT_ALLOWED`.
- [ ] AC9 `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.

## Checks
- `dot-segment-tests` test — AC1, AC2, AC3, AC4, AC5, AC6
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest='SourcePathCheckTest,RestDataSourceAdapter*Test,io.github.aindriub.dataprism.connectors.rest.recordroute.*Test' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*.xml`
  min-passing: 37  max-skipped: 0
  (18 AC1 rows, 5 AC2 rows, 5 AC3 rows, 1 AC4, 2 AC5, 2 AC6, and `RestDataSourceAdapterHttpTest`'s 4.)
- `red-first-and-mutations` read — AC7
  how: the Outcome shows the new tests failing at a commit before the fix (or on `main` with the tests applied), and the four mutations each failing a named row; the reviewer re-runs one mutation in a clone.
- `codes-unchanged` command — AC8
  run: `git diff --exit-code origin/main...HEAD -- data-prism-architecture/src/test/resources/freeze/codes.txt`
- `javadoc` read — AC8
  how: the reviewer reads the two Javadoc blocks in the diff.
- `module-verify` command — AC9
  run: `./mvnw -B -pl data-prism-connectors-rest,data-prism-architecture -am verify`
- `full-verify` command — AC9
  run: `./mvnw -B verify`

## Out of scope
- Any file in `declared/**`, `docs/extending.md`, `docs/configuration.md`, `CHANGELOG.md` and `docs/plan/design/contract-register.md` (278, 279, 281 and 323 own them). Name in the Outcome, for the scribe and 281: the register row for `SOURCE_PATH_NOT_ALLOWED` should say it also covers the record route and configured JSON sources; the CHANGELOG line for the fix.
- A startup refusal for a `base-url` or `path` that itself contains a dot segment. Such a source refuses every call at runtime under this rule, which fails closed; a startup check is a follow-up.
- Whether this refusal should count against the source's circuit breaker. It counts as any source error does, as on 278's interface route; changing that is a separate decision.
- The 0.8.1 backport and release.
- Changes to `RestDataSourceAdapterHttpTest.java`; its four tests must stay green unchanged.

## Outcome
Landed 2026-12-21 as merge `4a01ed36`, verified at `721af6da6d729bfdb4364d19c247cf7174805d10` (acceptance pass e-2k2h, code review clean, test pass e-hfdr: `dot-segment-tests` 37 passed, 0 skipped; full verify BUILD SUCCESS). The branch's top commit and `2eeb1a61` are empty PARTIAL commits and stay in history. `RestDataSourceAdapter.fetch` now refuses, before anything is sent, a request whose path has a whole `.` or `..` segment, `%2E` forms included, with `SOURCE_PATH_NOT_ALLOWED` thrown as `SourceCallRefusedException` (326), so the source is `REFUSED` and the breaker is not told. This covers the `@DataPrismSource` record route and configured JSON sources. No new code: `freeze/codes.txt` is unchanged. The predicate is `SourcePathCheck` in `connectors.rest`, because 278's guard is package-private in `declared`. The 0.8 exposure of configured JSON sources ships fixed in 0.9 (no 0.8.1, note n-fmfz).

**Rounds: 2.** Round 1 fixed f-qs4c by splitting two tests so the `dot-segment-tests` check reaches its minimum of 37. The first acceptance review asked for this Outcome (f-42qb, AC7). The owner settled that on 2026-12-21 with no code change (n-jz32): AC7's evidence is written here from the recorded evidence in note n-mbgw.

**AC7, red first and mutations (from n-mbgw).** Red first: the tests were committed at `b9614fe7` before the fix. 10 of 10 `SourcePathCheckTest` refused rows and 7 `RestDataSourceAdapterDotSegmentTest` rows failed (5 refused-subject rows, the leak row, the configured-JSON row); the accepted rows passed. The acceptance reviewer, on the pre-fix tree with the tests applied, saw 18 of 37 fail, including every AC1 refused row, every AC2 row, the AC5 refusal and the AC6 record-route refusal. So 278 did not already cover the record route. Mutations, each in a scratch copy, seen by the implementer and again by the acceptance reviewer:
1. Check removed from `fetch`: `RestDataSourceAdapterDotSegmentTest.refusesADotSegmentSubject` (5 rows), `refusalLeaksNothing`, `configuredJsonSourceRefuses` and `RecordRouteDotSegmentTest.refusesDotSegment` fail.
2. `normalize()` comparison: the `SourcePathCheckTest.refusesADotSegment` rows and `RestDataSourceAdapterDotSegmentTest.refusesADotSegmentSubject[5]` (`/{subject}`, no base path, subject `..`) fail. The second acceptance reviewer re-ran this mutation in a fresh clone, and 6 of 37 failed as n-mbgw says (eval e-2k2h).
3. No `%2E` decoding: `SourcePathCheckTest.refusesADotSegment[7-10]` (the `%2E` and `%2e` rows) fail.
4. Any segment containing `..` refused: `SourcePathCheckTest.acceptsAnythingElse[2,5,6,8]` (`...`, `..a`, `a..`, `..%2F..%2Fadmin`), `RestDataSourceAdapterDotSegmentTest.servesAnythingElseAsOneSegment[1,5]` and `traversalDoesNotEscapeOverTheWire` fail.

**For the scribe and 281.**
- Register: the `SOURCE_PATH_NOT_ALLOWED` row (`contract-register.md:284`) and the `REFUSED` row at `docs/tools.md:157` name only the declared interface route. They should say the code also covers the record route and configured JSON sources (f-d4xs). 281 owns `docs/tools.md` and takes that row; the register has no owner, so its row is a `PLAN.md` follow-up.
- Suggested CHANGELOG line for 281: "A REST source request whose path has a whole `.` or `..` segment, including its `%2E` forms, is now refused before sending with `SOURCE_PATH_NOT_ALLOWED` on the record route and on configured JSON sources, as declared interface sources already were."

**Open findings.**
- f-2nny: `SourcePathCheck.hasDotSegment` duplicates `declared/OutboundHeaderGuard.hasDotSegment`, as the brief's Context (`:24`) allowed. 278's guard could call `SourcePathCheck`.
- f-mwkn: the AC4 log check never sets the logger level, so a debug-level leak could pass if an earlier test raised the level.
- f-psxf: the brief's Out of scope (`:59`) lists `docs/extending.md`, while Owns (`:14`) grants the record-route sentence. The Owns line governed and the sentence was corrected. This retired file's scope lines are left as filed.
- f-d4xs: see "For the scribe and 281".
