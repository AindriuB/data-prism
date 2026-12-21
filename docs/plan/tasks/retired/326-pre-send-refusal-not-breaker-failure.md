# 326 — Record a coded pre-send source refusal as a refusal, not an upstream failure

**Repo:** `.`
**Priority:** high (owner-approved 2026-12-18; must land before 0.9.0)
**Base branch:** `origin/main` once 278 and 323 have merged
**Depends on:** 278 (introduces the runtime `SOURCE_PATH_NOT_ALLOWED` and per-call `SOURCE_HEADER_NOT_ALLOWED` refusals; Owns overlap on `declared/**`, `freeze/codes.txt`, `spi-signatures.txt`, the register and `docs/extending.md`), 323 (Owns overlap on `freeze/codes.txt` and the register)
**Decisions:** the outcome is the owner's (2026-12-18, on 278 findings f-dk84 and f-45cr): a coded pre-send refusal is a refusal, carries its code in the fan-out detail and the audit, and never counts toward the breaker. Fail closed: no data from that source for that call; an uncoded exception stays a breaker-counted failure. D1 to D4 below are the planner's recommendations; follow them unless the orchestrator records otherwise.
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/SourceCallRefusedException.java *(new)*
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/DataSourceAdapter.java *(the `fetch` Javadoc only)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/spi/SourceCallRefusedExceptionTest.java *(new)*
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/SourceFanOut.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/SourceOutcome.java *(the `REFUSED` Javadoc only)*
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/SourceFanOutPreSendRefusalTest.java *(new)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/PreSendRefusalOrchestratorTest.java *(new)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/FollowPreSendRefusalTest.java *(new)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/OutboundHeaderGuard.java *(runtime throws only)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/declared/DeclaredSourceRefusal.java *(a runtime factory beside `of`)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/declared/RuntimeRefusalTypeTest.java *(new; an existing `declared/**` test only where it asserts the exact exception type)*
- data-prism-architecture/src/test/resources/freeze/codes.txt *(one insertion)*
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt *(the new type's lines only)*
- docs/plan/design/contract-register.md *(sections 2, 3.1, 3.5, 4.3 and 7.3 rows named below)*
- docs/extending.md *(the declared-source runtime refusal text and its Refusals paragraph, and the hand-written adapter failure contract)*
- docs/tools.md *(the `REFUSED` status row and the "A refused source is withheld" paragraph only)*
- docs/audit.md *(the `DENY:<code>` row only)*

## Goal
A source adapter can refuse a call before anything is sent (278's `SOURCE_PATH_NOT_ALLOWED` and per-call `SOURCE_HEADER_NOT_ALLOWED`, and 325's record-route refusal). Today the fan-out records that as an upstream `FAILED` with detail `IllegalStateException` and counts it toward the shared breaker. So a caller who repeats subject `..` can open a healthy source's breaker for everyone, and the code reaches neither the caller nor the audit, though the register, `codes.txt` and `docs/extending.md` say it does. Make a coded pre-send refusal a per-source refusal that carries its code, is audited, and is never a breaker verdict.

## Context
- **Today.** `SourceFanOut.completed` (`SourceFanOut.java:838-873`) turns every adapter exception into `FAILED` with the exception's simple name (`:867-870`) and `breaker=true` (`:872`). `SourceCircuitBreaker.record` (`SourceCircuitBreaker.java:117-134`) counts `FAILED`. It also **resets** the streak and closes an open breaker on any other status except `CIRCUIT_OPEN`, so recording the refusal as `REFUSED` would let a caller clear a failing source's breaker. The refusal must not reach `record` at all. `Resolution` (`:416-430`) and `failedBeforeStart` (`:825-830`) show the no-verdict shape: `breaker=false` hands a held trial back.
- **The throw sites (at 278's head daf4deb1).** `OutboundHeaderGuard.java:164` (path) and `:235-236` (headers) throw `DeclaredSourceRefusal.of(code, msg)`, a plain `IllegalStateException`. `HttpInterfaceDataSourceAdapter.java:63-64` rethrows a `RuntimeException` cause unwrapped. The probe at startup goes through the same guard. Its refusals are startup refusals and keep their form (`probeKeepsStartupCode`).
- **Where a refused source is surfaced.** `DefaultContextOrchestrator.scrubAndValidate` (`:563-623`) puts `<source>:<refused>` = `REFUSED:<code>` and `SourceOutcome.refused()` for a scrub or validation refusal. `buildContext` (`:282-296`) refuses the call when no tree is left: the scrub code first, then validation, else `NO_SOURCE_DATA`. The follow path (`:912-927`) takes `firstRefusal` from those two lists whenever an item is `REFUSED`. A `REFUSED` item with both lists empty would throw `IndexOutOfBoundsException` there, so it must learn the new case. The client sees `refused: <code> at <path>` (`ToolCalls.java:203-205`, `GetEntityContextTool.java:290`); the audit writes `DENY:<code>`.
- **The surface the docs promise.** Register §3.1 (surface: tool result text and audit `DENY:<code>`), the §3.1 row for `SOURCE_PATH_NOT_ALLOWED` and the §3.5 row for `SOURCE_HEADER_NOT_ALLOWED` (278 findings f-45cr, f-7y04, f-axyb), `docs/extending.md:86-104` at daf4deb1. `codes.txt:322` files `SOURCE_HEADER_NOT_ALLOWED` as `startup` only and `:334` files `SOURCE_PATH_NOT_ALLOWED` as `call`, though both leave by the same runtime path.
- **Precedent for an SPI exception.** `core/spi/KeyResolutionException.java`: final, a closed field, no payload in the message. It has a register §7.3 row (`contract-register.md:1159`).
- **Package rules.** `core.spi` must not depend on `core.engine` (`ArchitectureTest.java:1048-1055`), and the `core` subpackages are acyclic (`:1057-1065`). Use `RefusalCodes` (`core.refusal`) for the code check only if that adds no cycle. Otherwise repeat its pattern.
- Mutations run in a scratch copy, never in the shared worktree (`docs/conventions.md:322-343`). Build with `-am`. Fixtures are invented; domains in docs and comments are `.invalid` or `.example`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.

## Decisions (recommendation first)
| | Question | Recommended | Alternatives, and why not |
|---|---|---|---|
| D1 | The signal | (a) `public final class SourceCallRefusedException extends IllegalStateException` in `core.spi`, built from `(code, message)`. Its message is `code + ": " + message`, it has no cause, and `code()` returns the checked code. The fan-out tests the thrown exception's class exactly and reads `code()`, never the message. Only privacy-side adapter code can construct it. No upstream byte becomes a Java exception of a final type that the adapter did not throw itself. Extending `IllegalStateException` keeps 278's and 325's message-prefix assertions true. | (b) a marker interface in `core.spi`: any class can implement it, so it is looser. (c) parse the `CODE: ` prefix of any `IllegalStateException`: spoofable, since a converter or client message can carry upstream text, and it breaks the "type only" rule at `SourceFanOut.java:867-868`. (d) a new return value from `fetch`: breaks the SPI. |
| D2 | The per-source status | Reuse `REFUSED`, with detail = the code. The enum (`freeze/enums.txt:55`, `source-status-codes.txt`, register §2 "seven codes", D-070-3) is unchanged. `REFUSED` already means "Data Prism withheld this source; nothing of it is returned". | A new status such as `NOT_SENT` reopens the owner's seven-code wire contract. `FAILED` with `breaker=false` keeps a status that says the upstream answered with an error. |
| D3 | No tree left and a pre-send refusal | Refuse the call with that code at path `$`. Precedence: scrub, then validation, then pre-send, then `NO_SOURCE_DATA`. This puts the code in the tool result text, as §3.1 says. | Always `NO_SOURCE_DATA`: the code would then reach the audit disposition only. |
| D4 | Read budget and metrics | The read stays charged (`neverCalled=false`): a caller who repeats `..` spends its own budget. No `SOURCE_ERRORS` count, no latency sample. Counted in `dataprism.privacy.source.withheld` like any `REFUSED` source in a returned response. | A refund lets a caller probe for free. |

## Acceptance
- [ ] AC1 `SourceCallRefusedException` is public and final and extends `IllegalStateException`. `new SourceCallRefusedException("SOURCE_PATH_NOT_ALLOWED", "source loans refused")` has `code()` `SOURCE_PATH_NOT_ALLOWED`, message `SOURCE_PATH_NOT_ALLOWED: source loans refused` and a null cause. A null code throws `NullPointerException`. The codes `""`, `bad code`, `lower_case`, `9STARTS_DIGIT` and a 65-character token each throw `IllegalArgumentException`.
- [ ] AC2 In `SourceFanOut`, an adapter that throws `SourceCallRefusedException` with `SOURCE_PATH_NOT_ALLOWED` (and, in a second row, `SOURCE_HEADER_NOT_ALLOWED`) yields status `REFUSED`, detail exactly the code and no record. `SOURCE_ERRORS` is not incremented.
- [ ] AC3 With breaker threshold N: 3N consecutive pre-send refusals leave the breaker closed, and the next call reaches the adapter. N-1 failures, then a refusal, then one failure open the breaker: the refusal neither counts nor resets the streak. In half-open, a trial call that is refused hands the trial back. The breaker stays half-open (not closed), and the next call is admitted as the trial.
- [ ] AC4 Spoofing fails closed. An adapter that throws a plain `IllegalStateException("SOURCE_PATH_NOT_ALLOWED: x")` is `FAILED` with detail `IllegalStateException`, and N of them open the breaker. A `RuntimeException` whose cause is a `SourceCallRefusedException` is also `FAILED` and counted.
- [ ] AC5 `get_entity_context` over two sources, one refused before sending and one answering, returns the answer. The refused source has status `REFUSED`. The audit is `ALLOW`, with `sourceSystems` holding `<a>:REFUSED`, the disposition `<a>:<refused>` = `REFUSED:SOURCE_PATH_NOT_ALLOWED`, and no other disposition for `<a>`. `dataprism.privacy.source.withheld` is incremented once.
- [ ] AC6 When the refused source is the only source, the call is refused with `PrivacyRefusedException` code `SOURCE_PATH_NOT_ALLOWED` (in another row `SOURCE_HEADER_NOT_ALLOWED`) at path `$`, and the audit is `DENY:<code>` with the disposition of AC5. The same holds when the other source is `NO_DATA`. When the other source's scrub refuses, the scrub code wins. A sentinel string in the exception message appears in none of the refusal, the audit event and the captured log.
- [ ] AC7 A follow whose read is refused before sending records the item `REFUSED`, with its `<refused>` key = `REFUSED:<code>`. When no item answered, the follow is refused with that code, and never with `REQUEST_FAILED` or an `IndexOutOfBoundsException`. A one-to-many follow with one refused item and one answered item returns the answered item.
- [ ] AC8 Through a real declared HTTP interface over loopback (base-url `http://127.0.0.1:<port>/api`), `fetch` with subject `..` throws exactly `SourceCallRefusedException` with `code()` `SOURCE_PATH_NOT_ALLOWED`. A per-call header refusal (278's `GuardedCallsTest.closureRefused` shape) throws exactly `SourceCallRefusedException` with `SOURCE_HEADER_NOT_ALLOWED`. The server receives no request in either case. A probe refusal at startup is not a `SourceCallRefusedException`.
- [ ] AC9 `freeze/codes.txt` gains only `call SOURCE_HEADER_NOT_ALLOWED` and keeps its `startup` line. `spi-signatures.txt` gains only the new type's lines. `CodeSetFreezeTest` and `SpiSignaturesFreezeTest` pass.
- [ ] AC10 The register states the runtime surface of both codes in §3.1 rows, with Docs `yes`: the source is `REFUSED` with `REFUSED:<code>`, the call is refused with the code only when no tree is left, and the breaker is not told. The §3.5 `SOURCE_HEADER_NOT_ALLOWED` row points to that §3.1 row. The §2 `REFUSED` row and the §4.3 `<source>:<refused>` row cover a refusal before sending. §7.3 has a shipped 0.9.0 row for the type. `docs/extending.md`, `docs/tools.md` and `docs/audit.md` say the same, and `docs/extending.md` tells a hand-written adapter to throw the type to refuse a call before sending. The `SourceOutcome.REFUSED` and `DataSourceAdapter.fetch` Javadoc state it.
- [ ] AC11 Red first and non-vacuous. The AC2 to AC8 rows fail on the base without the fix (AC1 does not compile there). In a scratch copy, each mutation fails at least one named row. M1: the type branch in `completed` removed, so the refusal is again a breaker-counted `FAILED` (AC2, AC3). M2: `REFUSED` kept but `breaker=true`, so it is recorded and resets the streak (AC3). M3: detection by the `CODE: ` message prefix of any `IllegalStateException` (AC4). M4: the follow path ignores pre-send refusals (AC7). M5: the runtime guard throws a plain `IllegalStateException` (AC8).
- [ ] AC12 `./mvnw -B -pl data-prism-core,data-prism-orchestration,data-prism-connectors-rest,data-prism-architecture -am verify` passes, then `./mvnw -B verify`.

## Checks
- `type-unit` test — AC1
  run: `./mvnw -B -pl data-prism-core test -Dtest=SourceCallRefusedExceptionTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*SourceCallRefusedExceptionTest.xml`
  min-passing: 7  max-skipped: 0
- `fan-out-and-orchestrator` test — AC2, AC3, AC4, AC5, AC6, AC7
  run: `./mvnw -B -pl data-prism-orchestration -am test -Dtest='SourceFanOutPreSendRefusalTest,PreSendRefusalOrchestratorTest,FollowPreSendRefusalTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*PreSendRefusal*Test.xml`
  min-passing: 15  max-skipped: 0
  (AC2 2, AC3 3, AC4 2, AC5 1, AC6 5, AC7 2.)
- `guard-type` test — AC8
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=RuntimeRefusalTypeTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*RuntimeRefusalTypeTest.xml`
  min-passing: 3  max-skipped: 0
- `freeze` test — AC9
  run: `./mvnw -B -pl data-prism-architecture -am test -Dtest='CodeSetFreezeTest,SpiSignaturesFreezeTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*FreezeTest.xml`
  min-passing: 2  max-skipped: 0
- `freeze-diff` read — AC9
  how: `codes.txt` and `spi-signatures.txt` diffs are insertions only, of exactly the lines AC9 names.
- `register-and-docs` read — AC10
  how: the reviewer reads the register rows, the three doc passages and the two Javadoc blocks in the diff against AC10 and D1 to D4.
- `red-first-and-mutations` read — AC11
  how: the Outcome shows the new rows failing before the fix and M1 to M5 each failing a named row; the reviewer re-runs M1 in a clone.
- `module-verify` command — AC12
  run: `./mvnw -B -pl data-prism-core,data-prism-orchestration,data-prism-connectors-rest,data-prism-architecture -am verify`
- `full-verify` command — AC12
  run: `./mvnw -B verify`

## Out of scope
- `RestDataSourceAdapter`, `SourcePathCheck` and the record route: 325 adds that refusal and throws this type (325 depends on 326).
- Startup refusals and their exception type, `RefusalGuide` and the failure analyser (279).
- A log line for the refusal. The owner's choice names the fan-out detail and the audit. No log line may carry the exception message.
- A new `SourceOutcome.Status` value, a change to the breaker's own rules, and refunding the read budget.
- `CHANGELOG.md` and `docs/configuration.md` (281, 323). Name the CHANGELOG line in the Outcome for 281.
- 278's open P3 and STYLE findings other than the register rows AC10 names.

## Outcome
Landed 2026-12-19 as merge `7688922b`, verified at `8477099287f5badab37e452727d9b1c8d5bc1ccc` (acceptance pass, code review clean, test pass). The owner accepted D1 to D4 as recommended (rig note n-13bh). A source adapter that throws `SourceCallRefusedException` is now a per-source `REFUSED` with its code as detail, audited as `<source>:<refused>` = `REFUSED:<code>`, and never reaches `SourceCircuitBreaker.record`. When no tree is left the call is refused with that code at path `$`, after scrub and validation. The declared runtime guard throws the type for `SOURCE_PATH_NOT_ALLOWED` and per-call `SOURCE_HEADER_NOT_ALLOWED`. `freeze/codes.txt` gained `call SOURCE_HEADER_NOT_ALLOWED`. Finding f-9pe8 (two uncoded pre-send failures that still count toward the breaker) goes to 327; 326 landed as briefed (n-v4mt).

**Red first (AC11, finding f-d44v).** With only the new type added to base 254f881c, 18 of the 21 AC2 to AC8 rows fail. The 3 that pass are guard rows, because AC4 and the AC8 probe clause require base behaviour to stay: `aPlainIllegalStateExceptionWithACodePrefixIsStillAFailureAndCounts`, `anExceptionCausedByTheTypeIsStillAFailureAndCounts` and `aProbeRefusalAtStartupIsNotTheType`. Each of the three fails under its own mutation, so none is vacuous. M1 to M5 each failed their named rows, seen by the implementer and again by the acceptance reviewer, in scratch copies.

**For 281.** Suggested CHANGELOG line: "A source adapter's pre-send refusal (`SOURCE_PATH_NOT_ALLOWED`, `SOURCE_HEADER_NOT_ALLOWED`) is now a per-source `REFUSED` with its code, audited, and never counts toward the circuit breaker." Owner decision, 2026-12-19: no breaker behaviour change in 0.9.0; 281 corrects the docs (every shipped wiring uses `SourceCircuitBreaker.disabled()`). Finding f-n706 is in 281.

**Open findings.** f-4svw, f-wjsb, f-3wkr (P3), f-b685, f-ecav (NOTE): listed in `PLAN.md`, "326 follow-ups".

**Flakes seen in the verify.** `PiiLogScanTest.linkSurfaceLeaksNothingIntoTheLog` once (`Expecting empty but was: ["456"]`), and the integration-tests Surefire fork exit once after 246 tests passed. Both passed on rerun and the owner accepted them as unrelated to 326 (n-gz7v). Both are in `docs/plan/known-flakes.md`, with the follow-ups in 322.
