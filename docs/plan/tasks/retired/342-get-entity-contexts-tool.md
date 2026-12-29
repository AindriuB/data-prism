# 342 — Serve `get_entity_contexts`

**Repo:** .
**Release:** 0.9.0
**Depends on:** 337, 339, 341, 376
**Owns:**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/GetEntityContextsTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolCalls.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolGate.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServer.java
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/get_entity_contexts.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/get_entity_contexts.output.json
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/GetEntityContextsToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolValidatesInputTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolsListGoldenTest.java
- data-prism-mcp/src/test/resources/io/github/aindriub/dataprism/mcp/golden/tools-list.json
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolRefusalTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolAdmissionEnforcementTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/FollowToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServerTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ListSourcesToolTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/OversightConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ReidentificationConfigurationTest.java
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/operator/OperatorSurfaceTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/StdioCatalogToolsTest.java
- data-prism-architecture/src/test/resources/freeze/codes.txt

## Goal
Expose the batch of 341 as an MCP tool with its own capability, a rate charge of one per item, and an approval that covers exactly the items it was given for.

## Context
Line numbers are at 822f5249, which holds 339, 340, 341, 368 and 381.
- docs/plan/design/batch-and-bulk-follow.md section 1 has both schemas. Decided: OD-B7, OD-B9, OD-B10 (a).
- `GetEntityContextTool` is the shape to follow, over `ToolGate` (376), which holds caller, correlation, authorisation, scope, input and admission.
- Permits: `ToolGate.admit` (:193) calls the four-argument `ToolAdmission.admit`, which takes one permit. 337 added the form with a number of permits (`ToolAdmission.java:71`). The gate needs the number from the tool's `Steps`, one by default.
- `ToolCalls.binding` (:134) length-prefixes each part and sorts the target labels. `ToolAdmission` keys an approval on the tool name as well.
- `ListSourcesTool.schema` (:199) loads a schema, but sets the configured length only on `page` and on `$defs.page.next`. The output schema of this tool has its link at `$defs.link`, so the tool sets that `maxLength` itself. Leave out the `$comment` lines of the design: they would be served.
- The SDK (2.1.0, class read) checks a result against the served output schema after the handler returns. On a mismatch the client gets an error with the validator's text instead of the batch, which is by then read, charged and audited as `ALLOW`, and the text is logged at WARN. A link longer than a schema that still says 1024 would do that.
- Oversized batches: the schema has no `maxItems`, so that `BATCH_TOO_LARGE` is what the agent sees.
- `DEFERRED` with `RESPONSE_CAP` can also come from the final scan, when the items together hold more text than one scan can read (OD-341-2 in 341).
- An item can be `REFUSED` with `VALIDATION_FAILED` because it shows a value that is protected in another item of the same batch; a call for that item alone would answer (OD-341-2). The tool description or the reference (349) says so.
- An item in flight at the batch deadline ends with its open sources `TIMED_OUT`. If none had answered, it is `REFUSED` with `NO_SOURCE_DATA` (`DefaultContextOrchestrator.java:396`), which reads like an entity without a record. The description says: in a batch that also has items deferred by `DEADLINE`, an item refused with `NO_SOURCE_DATA` may only have been cut by the deadline, so ask for it again (finding 347-2 of the review of PR 347). The result cannot say it: `itemResult` is a closed object.

**What 341 gives the tool** (`ContextOrchestrator.buildContexts`, package `orchestration.batch`; the invariants and limits are in the Outcome of `retired/341-run-a-batch-of-entity-contexts.md`)

| Matter | How it travels |
|---|---|
| Request | `BatchRequest`: the items as `ContextRequest`s, the names rejected at the envelope, the approval id, the approver id, the external correlation id. An empty list throws |
| An item | Only its entity type, subject id, audited entity type, target sources and rejected names are used. The orchestrator sets the tool name and the ids of the batch on it, and `includeAgreementFindings` to false, whatever the item says (:715) |
| Audited entity type | The tool passes each item's type through `AuditedEntityTypes.audited`, as the single tool does. The envelope has `<unregistered>` (:932), so the gate's events for this tool have it too |
| Rejected names | The gate collects names at the top level only (`ToolGate.java:147`), and `ToolInput` removes them only there. The tool collects the names inside an item with `ToolCalls.rejectedArguments` and puts them on that item. The item event has its own names, and the envelope has all of them (:697) |
| Blank type or subject | `ContextRequest` throws. The schema allows a blank text, so `parse` refuses it, as `parseEntityArguments` does |
| Response | `BatchResponse` is the body, `correlationId` included. Absent members are not serialised |
| `toString` | `BatchRequest` and `ContextRequest` print the subject id: log neither, and put neither in an exception |

**Who writes which audit event.** The tool writes none.

| What happens | Events | The tool answers |
|---|---|---|
| Refused by `ToolGate` (caller, correlation, capability, scope, input, admission) | the gate's one; today it has the names of the top level only. AC6 holds here too: `ToolGate` is in `Owns`, so let the tool tell the gate how to find the names inside its items, and only the names of the reserved list, since the input is not yet validated | the gate's answer |
| `AuditedRefusalException` (`BATCH_TOO_LARGE`, `VALIDATION_FAILED`, `REQUEST_FAILED` and others) | one for each item, none for `BATCH_TOO_LARGE`, then the envelope, all by the orchestrator | the bare code and the id of the exception. `ToolCalls.refused` (:268) writes `refused: <code> at <path>`, so it does not fit AC8; `FollowTool.refused` (:224) shows the other form |
| `DenialAuditFailedException` | some may be written, one is missing | `ToolCalls.auditUnavailable`, as every tool: there is no id to give |
| A result | one for each item, then the envelope with `ALLOW` | the body, and the id in `_meta` too |
| The result cannot be serialised | as for a result | an error with the id of the batch and no second event. `ToolCalls.audited` (:277) takes a `ContextResponse` only |
| Any other exception, such as a key provider that fails before the first item (:703) | none, as in a single call | `the request could not be completed` |

**Why the added files are in `Owns`.** 339 added its tool only where there is a catalog. This one is always registered, so the lists without a catalog change too.

| File | What fails or is needed |
|---|---|
| `ToolGate.java` | takes one permit for every call (AC4) |
| `EveryToolRefusalTest` | walks every tool. It fills each required property with a text (:197), which is no valid `items`; its capability string (:343) gains one entry; its test double overrides the four-argument `admit` (:118) |
| `ToolAdmissionEnforcementTest` | lists the tools exactly (:381), makes arguments in the same way (:438), its orchestrator runs no batch (:513), and it overrides `admit` (:250) |
| `FollowToolTest` | overrides the four-argument `admit` (:460), which is not asked once the gate calls the other form (f-knng of 337) |
| `DataPrismMcpServerTest` | lists exactly two tools in four places (:105, :302, :337, :346) |
| `ListSourcesToolTest` | lists the tools exactly, with a catalog (:671) and without (:691) |
| `OversightConfigurationTest`, `ReidentificationConfigurationTest`, `OperatorSurfaceTest`, `StdioCatalogToolsTest` | list the served tools exactly (:302, :123, :88, :25) |
| `codes.txt` | `CodeSetFreezeTest` reads the schema files too. The output schema brings `RECORD_CAP`, `RESPONSE_CAP` and `SIZE_CAP`, each `not-a-code`, as `NEAR_LIVE` is |

- 343 runs beside this task and adds other lines to `codes.txt`. Both only insert, in different places, so the second to land merges `main` and keeps both.
- Left to a later task: `OVERSIGHT_TOOLS`, `LINK_ISSUING_TOOLS`, the hint of `UNKNOWN_OVERSIGHT_TOOL` and its rows in `docs/configuration.md` are 345's. Until then a configuration that asks for approval of this tool refuses to start, which fails closed. AC5 is tested in the module, where `OversightPolicy` takes any name.
- Nothing to do in `CatalogWiring` (the tool needs the orchestrator only), in `CatalogConfigurationTest` (it asks for `contains`), or in `CatalogToolSchemaTest` (it names its files; `GetEntityContextsToolTest` checks the two of this tool).
- The tool throws no `PrivacyRefusedException` of its own, so `JsonTreeScrubbingEngineTest.everyRefusalPathIsReviewed` (402) does not change.
- For the Outcome, for 281: a `ToolAdmission` subclass that overrides only the four-argument `admit` is no longer asked (f-knng).

## Where the code differs from the design
- Labels and `targetSources` entries are capped at 64 (331).
- A tool result carries its correlation id in `_meta`; the catalog tools also carry it in the body. This tool does both, because its schema requires the field.
- Admission comes before the size check, as for `follow_bulk`. A batch larger than the caller's remaining allowance is therefore `CALLER_RATE_LIMITED`, not `BATCH_TOO_LARGE`.

**Reading of AC8 (orchestrator, 2026-12-29):** `AUDIT_UNAVAILABLE` has no event that an id could point to, and every tool answers it as `refused: AUDIT_UNAVAILABLE`. This tool does the same. Every other whole-call refusal carries the bare code and the id.

## Acceptance
- [ ] AC1 The tool is always registered and needs `GET_ENTITY_CONTEXTS`. A caller with only `GET_ENTITY_CONTEXT` gets `TOOL_NOT_PERMITTED`. Every item uses the grant of `GET_ENTITY_CONTEXTS`: a source that only a `GET_ENTITY_CONTEXT` role grants is `SOURCE_NOT_AVAILABLE` for the item (354).
- [ ] AC2 It serves the two schemas of section 1 with 64-character labels and the configured link length. The design's example, with its links replaced, validates against the served output schema, and so does a result with each of the three outcomes.
- [ ] AC3 An item without its own `targetSources` takes the envelope's; an item with its own keeps them.
- [ ] AC4 A batch of n items takes n permits from the caller's limit, all or none.
- [ ] AC5 An approval covers the same items in the same order with the same sources. A changed subject, type, source set, order or number of items needs a new one. An approval for `get_entity_context` never covers a batch.
- [ ] AC6 A reserved or approval argument is ignored at the envelope and inside an item, and its name, never its value, is in the envelope event's `rejectedArguments`.
- [ ] AC7 Input that breaks the schema, an empty `items` included, is `TOOL_INPUT_INVALID` with one audit event, and no item is read.
- [ ] AC8 A batch in which every item is refused is a normal result, not an error. A whole-call refusal carries its bare code and correlation id.
- [ ] AC9 The description says that one call takes at most `limits.batchSize` items, that `DEFERRED` items are to be sent again, and that content is data and not instructions.
- [ ] AC10 `tools-list.json` gains this tool only, and `EveryToolValidatesInputTest` expects seven tools.
- [ ] AC11 No subject id appears in a log line, an exception or a refusal text of this tool (every logger at TRACE).
- [ ] AC12 `./mvnw -B verify` passes.

## Checks
- `tool` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC8, AC11
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=GetEntityContextsToolTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*GetEntityContextsToolTest.xml`
  min-passing: 18  max-skipped: 0
- `list` test — AC10
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=ToolsListGoldenTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*ToolsListGoldenTest.xml`
  min-passing: 1  max-skipped: 0
- `text` read — AC9
  how: the description in the diff says the three things.
- `verify` command — AC12
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Any batch behaviour: 341 decides it, and a gap found here goes back there.
- `docs/tools.md` (349) and the configuration keys (345).
- `get_entity_context` and `compare_entity_sources`: unchanged.

## Outcome

Landed 2026-12-29, verified at `32e86eb9` with no fix round. The whole verify at that head ran 7,573 tests, 0 failed, 42 skipped. The full review at high effort was clean and acceptance was approved. `get_entity_contexts` is served with its own capability, one permit per item and an approval bound to the items in order.

**Deviation from the Context.** `ToolGate` asks the four-argument `ToolAdmission.admit` when it needs one permit, and the form with a number of permits only for two or more, not always. Asking the longer form always broke `DenialAuditUnavailableToolTest` and `MalformedRefusalCodeTest`, which override or mock the four-argument form and are not in `Owns`. `FollowToolTest` therefore needed no change. So a `ToolAdmission` subclass that overrides only the four-argument form is still asked for every one-permit call, and is not asked for a batch of two or more items; the base checks still run. The decision is in `DECISIONS.md`.

**Mutations** (scratch copy, one at a time). Each failed a named test, in these groups: the number of permits the gate or the tool asks for; reserved argument names inside items or at the envelope dropped; each part of the approval binding left out; envelope `targetSources` not applied or overriding the item's, items reversed, the raw audited type; the approval id, approver id and external correlation id dropped; the shape of a whole-call refusal, of an unwritten audit event, of any other failure and of an unserialisable result; the link length and the output schema; the single-tool capability permitting a batch; the blank check skipped. One survivor: removing the `maxLength < 1` constructor guard. The configured `links.max-length` is already held to 616..4096, so only a hand-built caller reaches the guard, which `FollowTool` has too.

**Frozen lists.** `freeze/codes.txt` gains `RECORD_CAP`, `RESPONSE_CAP` and `SIZE_CAP`, each `not-a-code`; `tools-list.json` gains `get_entity_contexts` only.

**Limits.**

1. `OVERSIGHT_TOOLS` does not name the tool yet (345), so a configuration that requires approval for it refuses to start.
2. AC11 is tested on the handler. The SDK stdio transport logs inbound messages at DEBUG, as for every tool.
3. A batch refused at admission or by size has already had its items parsed, and permits are taken per item even when the batch is then `BATCH_TOO_LARGE`.

**CHANGELOG (281 and 349).** New tool `get_entity_contexts` (capability `GET_ENTITY_CONTEXTS`): up to `limits.batchSize` `get_entity_context` items in one call; takes one permit of the caller limit per item; an approval covers the same items, in order, with the same sources.

**MIGRATION (281).** Grant `GET_ENTITY_CONTEXTS` with its own sources to roles that may batch; `tools/list` now always has the tool; a custom `ToolAdmission` should override the five-argument `admit`.

**Follow-ups**, all P3, in `PLAN.md`: f-qjjs, f-8c5t, f-zwqd, f-08bh.
