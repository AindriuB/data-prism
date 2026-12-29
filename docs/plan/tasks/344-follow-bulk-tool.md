# 344 — Serve `follow_bulk` with an explicit list of links

**Repo:** .
**Release:** 0.9.0
**Depends on:** 342, 343
**Owns:**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/FollowBulkTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServer.java
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/follow_bulk.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/follow_bulk.output.json
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/FollowBulkToolTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolValidatesInputTest.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/ToolsListGoldenTest.java
- data-prism-mcp/src/test/resources/io/github/aindriub/dataprism/mcp/golden/tools-list.json

## Goal
Expose the bulk follow of 343 as an MCP tool that takes a list of links and returns counts per target and drill-in links, with its own capability and a rate charge of one per link.

## Context
Line numbers are at 8427d32d.
- Before the start, bring `Owns` in line as was done for 342: every test that lists the served tools breaks with a new one (`EveryToolRefusalTest`, `ToolAdmissionEnforcementTest`, `DataPrismMcpServerTest`, `ListSourcesToolTest`, `OversightConfigurationTest`, `ReidentificationConfigurationTest`, `OperatorSurfaceTest`, `StdioCatalogToolsTest`; check each).
- docs/plan/design/batch-and-bulk-follow.md section 5 has both schemas. Decided: OD-B7, OD-B10 (a), OD-B14 (c). This task builds the `links` form. 348 adds `group`, which waits on an owner decision about its name.
- 343 added `targetCounts.truncatedLinks` (optional integer, at least 1), and `item` is absent for a `REFUSED` item and for a link that a follow refuses whole. The schema of section 5 says both.
- `FollowTool` is the shape to follow, over `ToolGate` (376). An unreadable `link` there reaches the gate as a forged one (task 300), so that it cannot be told from one. Here every readable part of the list is still checked.
- `ToolInput` validates in the handler. `EveryToolValidatesInputTest` accepts `DENY:TOOL_INPUT_INVALID` or `DENY:LINK_INVALID` for a broken property.
- `mcp` may not depend on `core.link` or on `orchestration.links` (`LinkArchitectureTest`, `KeyResolverArchitectureTest`).

## Acceptance
- [ ] AC1 The tool is registered exactly when `follow` is (links on) and needs `FOLLOW_BULK`. A caller with only `FOLLOW` gets `TOOL_NOT_PERMITTED`. Targets are checked under the grant of `FOLLOW_BULK`: a link to a source that only a `FOLLOW` role grants is counted in `invalidLinks` (354).
- [ ] AC2 Input: `links` (required, at least one) and `exceptionStatuses`, as in section 5 without `group` and the `oneOf`, each link's `maxLength` being the configured one. There is no `maxItems`, so that `BULK_TOO_LARGE` is what the agent sees. Output: the schema of section 5. The design's example, with its links replaced, validates against it.
- [ ] AC3 A list entry that is a string but breaks the link pattern or length goes to the gate as an unreadable link: it is counted in `invalidLinks` and by the limiter, and the other links are still followed.
- [ ] AC4 `links` that is absent, empty, not a list, or holds something other than a string, or a malformed `exceptionStatuses`, is `TOOL_INPUT_INVALID` with one audit event and nothing read.
- [ ] AC5 n links take n permits from the caller's limit, all or none.
- [ ] AC6 An approval covers the same links in the same order with the same `exceptionStatuses`, and nothing else. The binding is fingerprinted with the scope's key; no token reaches the approval record.
- [ ] AC7 Reserved and approval arguments are ignored and their names audited on the envelope.
- [ ] AC8 `BULK_TOO_LARGE`, `LINK_ATTEMPTS_EXHAUSTED` and `LINK_CHECK_UNAVAILABLE` reach the client as bare codes with the correlation id. A bulk in which every link failed is a normal result.
- [ ] AC9 The description says that the tool returns only statuses and counts, that a returned link goes to `follow`, and that at most a fixed number of links is taken per call.
- [ ] AC10 `tools-list.json` gains this tool only, and `EveryToolValidatesInputTest` expects eight tools.
- [ ] AC11 No token appears in a log line, an exception or a refusal text of this tool (every logger at TRACE).
- [ ] AC12 `./mvnw -B verify` passes.

## Checks
- `tool` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC8, AC11
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=FollowBulkToolTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*FollowBulkToolTest.xml`
  min-passing: 16  max-skipped: 0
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
- Any bulk behaviour: 343 decides it, and a gap found here goes back there.
- The `group` input (348), `docs/tools.md` (349), the configuration keys (345).
