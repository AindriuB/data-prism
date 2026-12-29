# 344 — Serve `follow_bulk` with an explicit list of links

**Repo:** .
**Release:** 0.9.0
**Depends on:** 342, 343
**Owns:**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/FollowBulkTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolCalls.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServer.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/GetEntityContextsTool.java
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/follow_bulk.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/follow_bulk.output.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/get_entity_contexts.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/get_entity_contexts.output.json
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/FollowBulkToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/GetEntityContextsToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolValidatesInputTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolRefusalTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolAdmissionEnforcementTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServerTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolsListGoldenTest.java
- data-prism-mcp/src/test/resources/io/github/aindriub/dataprism/mcp/golden/tools-list.json
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/ToolAdmission.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/ToolAdmissionTest.java

## Goal
Expose the bulk follow of 343 as an MCP tool that takes a list of links and returns counts per target and drill-in links, with its own capability and a rate charge of one per link. Also close the follow-ups of 342, which are in the same files.

## Context
Read at 0583141c (`main`) and 4d16ee28 (343). Find a place by its name.
- docs/plan/design/batch-and-bulk-follow.md section 5 has both schemas. Decided: OD-B7, OD-B10 (a), OD-B14 (c). This task builds the `links` form. 348 adds `group`, which waits on an owner decision about its name.
- `GetEntityContextsTool` is the shape to follow for a tool of many items: `permits`, the bare refusal code, the output schema, the link length. `FollowTool` is the shape for an unreadable link, which goes to the gate as a forged one (task 300). Here every readable link of the list is still followed.
- `ToolInput` checks the whole input against the schema, so one broken link makes the call invalid and `Steps.onInvalid` decides. Tell the cases of AC3 and AC4 apart there: with each string that breaks the link rules replaced by a valid one, does the input pass? An empty string goes on as `!`, as in `FollowTool`; any other goes on as it is.
- `ToolCalls` holds the binding helpers. Bind the context once, then the links in order, then `exceptionStatuses` sorted, with absent and present told apart, as `batchBinding` does for sources.
- The SDK checks a result against the served output schema after the handler returns, when the call is already read and audited. So the `maxLength` of `$defs.exception.properties.link` must be the configured one too.
- `mcp` may not depend on `core.link` or on `orchestration.links` (`LinkArchitectureTest`, `KeyResolverArchitectureTest`). Only `ToolGate` may call `admit` (`ToolGateArchitectureTest`).

**Where the served schema differs from section 5** (343 amended the design; f-3r6n)

| Place | Here |
|---|---|
| `$defs.targetCounts` | gains `truncatedLinks`, an integer of at least 1, not required: followed one-to-many links with more keys than were read. It is in no sum |
| `$defs.exception.item` | the position in the `items` that a `follow` of the link returns. Absent for a direct link, for a `REFUSED` item, and for a link that a follow refuses |
| Descriptions | none names a group link or a decision id such as `(OD-B15)`: clients see them |

**What 343 gives the tool** (`ContextOrchestrator.followBulk`, package `orchestration.bulk`)

| Matter | How it travels |
|---|---|
| Request | `BulkFollowRequest`: the links as sent, the statuses asked for, the approval id, the approver id, the rejected names, the external correlation id. An empty list throws |
| Statuses | empty means every status but `ANSWERED`. An unknown one matches nothing and is no error |
| Repeated link | followed and counted each time. It takes a permit each time |
| Response | `BulkFollowResponse` is the body, `correlationId` included. Absent members are not serialised. `targets` and `exceptions` are always there, and can be empty |
| `toString` | the request and a drill-in show no token. The response record is not to be logged |

**Who writes which audit event.** The tool writes none.

| What happens | Events | The tool answers |
|---|---|---|
| Refused by `ToolGate` | the gate's one, entity type `<unregistered>` | the gate's answer |
| `AuditedRefusalException` at the lock check or the size check: `LINK_ATTEMPTS_EXHAUSTED`, `LINK_CHECK_UNAVAILABLE`, `BULK_TOO_LARGE` | the envelope only | the bare code and the id of the exception |
| The same during verification, and `LINK_INVALID` when the gate cannot open links at all | one for each link looked at, then the envelope | the same; `LINK_INVALID` is a bare code here, not the text of `follow` |
| The same for `AUDIT_ENTRY_TOO_LARGE` or `REQUEST_FAILED` | by the orchestrator | the same |
| `DenialAuditFailedException` | one is missing | `ToolCalls.auditUnavailable`, with no id, as every tool |
| A result | one for each link in input order, then the envelope | the body, and the id in `_meta` too |
| The result cannot be serialised | as for a result | an error with the id of the call, and no second event |
| Any other exception | none | `the request could not be completed` |

**Which lists change.** The tool exists only with links on. Every exact list of a server without links stays as it is: `ListSourcesToolTest`, `OversightConfigurationTest`, `ReidentificationConfigurationTest`, `OperatorSurfaceTest`, `StdioCatalogToolsTest` and the lists in `DataPrismMcpServerTest`. (Read, not run.)

| File | What is needed |
|---|---|
| `EveryToolValidatesInputTest` | `ALL` gains `FOLLOW_BULK`; the list and the display name say eight |
| `EveryToolRefusalTest` | `links` needs a list in the made arguments; `EXPECTED`, the capability string and the bindings gain the tool |
| `ToolAdmissionEnforcementTest` | lists the tools exactly; `links` needs a list; its orchestrator answers no bulk |
| `DataPrismMcpServerTest` | `transportAndBothToolsShareOneMapper` gains this tool |
| `codes.txt` | nothing: 343 added its codes and `FOLLOW_BULK`, and the schema words with an underscore are listed. If a text brings a new one, reword the text: 345 owns that file |

- Left to 345: `OVERSIGHT_TOOLS`, the hints and `docs/configuration.md`. Until then a configuration that asks for approval of this tool refuses to start. AC6 is tested in the module.
- No page under `docs/` changes: 349 has `docs/tools.md`, and 281 has the changelog and `docs/extending.md`.

## OD-344-1 (settled as (a) with this brief, 2026-12-29; the owner may still change it): a `ToolAdmission` subclass that overrides only the four-argument `admit` (349-1, f-knng)
`ToolGate` asks the four-argument form for one permit and the five-argument form for more. Such a subclass is therefore skipped for a batch or a bulk of two or more: its own refusal is lost, which fails open.
- **(a), chosen:** the base five-argument `admit` refuses `OVERSIGHT_UNAVAILABLE` when `permits` is 2 or more and any class between the object and `ToolAdmission` overrides the four-argument form without overriding the five-argument one in the same class. It does so before the pause check, the limiter and the approvals, so nothing is used up. If the class cannot be inspected, it refuses too. One WARN for each instance says which form to override. A call with one permit is as before. The check is in the base class, so it also holds behind a proxy, one that delegates and one that is a generated subclass.
- (b) Refuse such a subclass when `ToolOptions` is built: it stops a server that never sends two items, and the test doubles that override one form.
- (c) Ask the four-argument form once for each permit: n approvals, and not all or none.
- (d) Say it in the Javadoc only: it still fails open.

Limit: a class that overrides the five-argument form and never calls `super` decides for itself, also for a subclass of it.

Amended 2026-12-29 after the first review (f-6ked, f-sydp; orchestrator). The rule was "overrides the four-argument form below its last override of the five-argument one". It let two cases through: a five-argument override that calls `super` below a parent that overrides only the four-argument form, and a generated subclass that overrides both forms by calling `super`. The new rule refuses more and admits nothing that the old one refused.

## Acceptance
- [ ] AC1 The tool is registered exactly when `follow` is (links on) and needs `FOLLOW_BULK`. A caller with only `FOLLOW` gets `TOOL_NOT_PERMITTED`. Targets are checked under the grant of `FOLLOW_BULK`: a link to a source that only a `FOLLOW` role grants is counted in `invalidLinks` (354).
- [ ] AC2 Input: `links` (required, at least one) and `exceptionStatuses`, as in section 5 without `group` and the `oneOf`, each link's `maxLength` being the configured one. There is no `maxItems`, so that `BULK_TOO_LARGE` is what the agent sees. Output: the schema of section 5 with the differences of the table above. The design's example, with its links replaced, validates against it, and so do a result with `truncatedLinks`, one with a `REFUSED` exception without `item`, one in which every link is invalid, and one with a link of the configured length above 1024.
- [ ] AC3 A list entry that is a string but breaks the link pattern or length goes to the gate as an unreadable link: it is counted in `invalidLinks` and by the limiter, and the other links are still followed, each at its own `index`.
- [ ] AC4 `links` that is absent, empty, not a list, or holds something other than a string, or a malformed `exceptionStatuses`, also beside an unreadable link, is `TOOL_INPUT_INVALID` with one audit event and nothing read.
- [ ] AC5 n links take n permits from the caller's limit, all or none. Unreadable and repeated links count.
- [ ] AC6 An approval covers the same links in the same order with the same `exceptionStatuses`, and nothing else. The binding is fingerprinted with the scope's key; no token reaches the approval record.
- [ ] AC7 Reserved and approval arguments are ignored and their names audited on the envelope.
- [ ] AC8 `BULK_TOO_LARGE`, `LINK_ATTEMPTS_EXHAUSTED` and `LINK_CHECK_UNAVAILABLE`, and every other whole-call refusal with an event, reach the client as bare codes with the correlation id. A bulk in which every link failed is a normal result. The other rows of the event table have a test each.
- [ ] AC9 The description says that the tool returns only statuses and counts, that a returned link goes to `follow`, and that at most a fixed number of links is taken per call.
- [ ] AC10 `tools-list.json` gains this tool only, apart from the texts of AC15, and `EveryToolValidatesInputTest` expects eight tools.
- [ ] AC11 No token appears in a log line, an exception or a refusal text of this tool (every logger at TRACE).
- [ ] AC12 `./mvnw -B verify` passes.
- [ ] AC13 (OD-344-1) With an admission that overrides only the four-argument form, a batch of two items and a bulk of two links each answer `OVERSIGHT_UNAVAILABLE` with one `DENY` event; no permit is used and nothing runs. One item and one link still ask it. The same holds for a subclass of it that overrides the five-argument form, or both, and calls `super`. A subclass that overrides both forms, or only the longer one, is asked for both sizes. The Javadoc of both forms says it. `spi-signatures.txt` does not change.
- [ ] AC14 (f-qjjs) The Javadoc of every public overload of `stdio` and `streamableHttp` says that the link length bounds the links in results too, and must equal the `links.max-length` of the orchestrator. The overloads without the argument name the value that they use.
- [ ] AC15 (f-8c5t, 349-2) No served text holds `(OD-`, which a test checks over all tools. The descriptions of both tools, and those of `items` and `links`, say that each item or link takes one permit of the caller's limit, so that `CALLER_RATE_LIMITED` may need a smaller call.
- [ ] AC16 (f-zwqd, f-08bh) `theDescription` of `GetEntityContextsToolTest` fails when the words on sending `DEFERRED` items again are taken out. `git diff --check` is clean over `ToolAdmissionEnforcementTest`, and its blank line before `buildContexts` has no spaces.

## Checks
- `tool` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC8, AC11, AC13, AC15
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=FollowBulkToolTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*FollowBulkToolTest.xml`
  min-passing: 20  max-skipped: 0
- `batch` test — AC13, AC16 (22 tests at 0583141c)
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=GetEntityContextsToolTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*GetEntityContextsToolTest.xml`
  min-passing: 23  max-skipped: 0
- `admission` test — AC13 (27 test methods at 0583141c)
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-security -am test -Dtest=ToolAdmissionTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*ToolAdmissionTest.xml`
  min-passing: 30  max-skipped: 0
- `list` test — AC10
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=ToolsListGoldenTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*ToolsListGoldenTest.xml`
  min-passing: 1  max-skipped: 0
- `text` read — AC9, AC14, AC15, AC16
  how: the descriptions and the Javadoc in the diff say these things.
- `verify` command — AC12
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Any bulk behaviour: 343 decides it, and a gap found here goes back there. That includes several equal exceptions for the `REFUSED` items of one link (f-7edp, before 389).
- The `group` input (348), `docs/tools.md` (349), the configuration keys (345).
- For the Outcome: the changelog and migration lines for 281, with OD-344-1 among them (a custom `ToolAdmission` overrides the five-argument form), and the limits for 349.

## Outcome

Landed 2026-12-29, verified at `9add5275ee2bb73eaf1e3dcca4cc4312c775d7e6`. The whole `./mvnw -B verify` passed at that commit, in parts: 7829 tests, 0 failures, 0 errors, 42 skipped, and all 73 Hazelcast classes ran. The full review at high effort that closed the task was clean after one fix round, and acceptance was approved.

`follow_bulk` is served when links are on, under `FOLLOW_BULK`, one permit per link, and `ToolAdmission` refuses several permits where an override of the short `admit` would be skipped. The changes are in `FollowBulkTool` (new), `ToolCalls`, `DataPrismMcpServer`, `GetEntityContextsTool`, the `follow_bulk` and `get_entity_contexts` schemas, seven test classes and `tools-list.json` in `data-prism-mcp`, and in `ToolAdmission` and its test in `data-prism-security`.

### Rule of OD-344-1 as landed
Two or more permits are refused when any class between the object and `ToolAdmission` overrides the four-argument `admit` without the five-argument one in the same class. The WARN names that class. The first build refused only where the four-argument form was overridden below the last override of the five-argument one (f-6ked, f-sydp). The pinned test `theLongFormOverriddenBelowTheShortOneMayHandOnToTheBaseClass` now expects the refusal and is renamed `aLongFormHandingOnBelowAShortOnlyParentRefusesSeveralPermits`; no other existing assertion changed.

### Invariants
- An unreadable link is never opened as anything but what was sent, an empty one as `!`.
- A broken entry is repaired only to check the rest of the input, and anything else broken refuses the call.
- The served link length on input and output is the configured one.
- A call of 2 or more permits never passes a class that would skip its own short override, and is refused before pause, limiter and approvals.

### Mutations (scratch copy, one at a time; each killed)

| Group | What was mutated |
|---|---|
| `ToolAdmission` guard | the permit threshold, the guard removed or moved after the pause check, the class walk (where it stops, which classes and methods it looks at), an uninspectable class, a `LinkageError`, the WARN |
| Rule of round 1 | stop at the first long override, leaf class only, same-class condition ignored, a long override anywhere excuses, bridge methods counted |
| `FollowBulkTool` | capability, permits, binding of statuses, the repair of broken links and its revalidation, what is passed to the orchestrator, refusal texts and failures, the configured length, blank entity types |
| Binding, server, schemas, text | count, links, absent marker, sorting, context, source grant; registration, default length, listing; required members of the schemas; the resend words and `(OD-` |

The first run had two survivors, a long form calling `super` below a short-only parent and a zero link length; tests were added and both are killed. Not tested, argued: redaction of `Bulk.toString` (a private record that nothing formats), and removing the second break in the class walk is equivalent.

`ToolAdmissionTest` was seen red before the code. The tool tests were written before the tool but not run against a missing class, so the mutations are what shows that they can fail.

### Frozen lists
Nothing was added. `codes.txt` and `spi-signatures.txt` are unchanged (141 architecture tests green). No new `PrivacyRefusedException`. In the golden file `tools-list.json`, `follow_bulk` is added and the `items` and `batchSize` descriptions changed (AC15).

### Limits for 349
1. A `follow_bulk` call takes only links from `_links`; a page `next` link is counted invalid.
2. The description cannot name the ceiling, only that there is one.
3. `DEFERRED` and `SCOPE_READ_BUDGET` links have no exception entry, so the client cannot tell which of its links they were.
4. OD-344-1: a class that overrides both forms and never calls `super` decides for itself, also for a subclass.
5. A class that overrides both forms itself is asked through the five-argument one, so a refusal it puts only in its four-argument form, with the five-argument one calling `super`, is not asked for 2 or more (AC13 asks such a class for both sizes).
6. Until 345, approval of `follow_bulk` cannot be configured (startup refuses).

### Lines for 281
- Changelog, Added: the `follow_bulk` tool (links on, capability `FOLLOW_BULK`, one permit per link).
- Changelog, Changed: descriptions of `get_entity_contexts` say that each item takes one permit.
- Changelog, Changed (migration): in a custom `ToolAdmission`, every class that overrides `admit(caller, tool, scopeId, bindingFingerprint)` must also override `admit(caller, tool, scopeId, bindingFingerprint, permits)` in the same class; otherwise any call of 2 or more permits is refused `OVERSIGHT_UNAVAILABLE`, with one WARN that names the class.
- Upgrade: grant `FOLLOW_BULK` to a role that must use `follow_bulk`.

### Follow-ups
- f-yndm (P3): in two overloads the paragraph on the link length stands after `@param options`, so Javadoc shows it there.
- f-pg5m (note): two tests of AC8 do not assert that the tool adds no audit event.
