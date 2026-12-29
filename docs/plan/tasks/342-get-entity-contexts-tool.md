# 342 — Serve `get_entity_contexts`

**Repo:** .
**Release:** 0.9.0
**Depends on:** 337, 339, 341, 376
**Owns:**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/GetEntityContextsTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolCalls.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServer.java
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/get_entity_contexts.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/get_entity_contexts.output.json
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/GetEntityContextsToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolValidatesInputTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolsListGoldenTest.java
- data-prism-mcp/src/test/resources/io/github/aindriub/dataprism/mcp/golden/tools-list.json

## Goal
Expose the batch of 341 as an MCP tool with its own capability, a rate charge of one per item, and an approval that covers exactly the items it was given for.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md section 1 has both schemas. Decided: OD-B7, OD-B9, OD-B10 (a).
- `GetEntityContextTool` is the shape to follow, over `ToolGate` (376), which holds caller, correlation, authorisation, scope, input and admission. Every refusal is audited once.
- `ToolCalls.binding` length-prefixes each part and sorts the target labels, and `ToolCalls.admit` calls `ToolAdmission.admit`; 337 adds the form with a number of permits.
- `ListSourcesTool.schema` loads a schema and sets the served link length.
- Oversized batches: the schema has no `maxItems`, so that `BATCH_TOO_LARGE` is what the agent sees.
- `DEFERRED` with `RESPONSE_CAP` can also come from the final scan, when the items together hold more text than one scan can read (OD-341-2 in 341).
- An item can be `REFUSED` with `VALIDATION_FAILED` because it shows a value that is protected in another item of the same batch; a call for that item alone would answer (OD-341-2). The tool description or the reference (349) says so.

## Where the code differs from the design
- Labels and `targetSources` entries are capped at 64 (331).
- A tool result carries its correlation id in `_meta`; the catalog tools also carry it in the body. This tool does both, because its schema requires the field.
- Admission comes before the size check, as for `follow_bulk`. A batch larger than the caller's remaining allowance is therefore `CALLER_RATE_LIMITED`, not `BATCH_TOO_LARGE`.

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
