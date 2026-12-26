# 376 — Give every MCP tool one shared gate, so that a new tool cannot leave out a step

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolGate.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ToolCalls.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/GetEntityContextTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/CompareEntitySourcesTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/FollowTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/ListSourcesTool.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DescribeSourceTool.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/EveryToolRefusalTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ToolGateArchitectureTest.java
- docs/conventions.md

## Goal
Every tool call goes through the same steps before it does any work: find the caller, authorise, resolve the scope, check the input, admit, and audit a refusal once. Those steps are written out four times, and 19 of the 22 commits that touched `CompareEntitySourcesTool` had to change another tool as well. Put them in one place before 339, 342 and 344 add three more tools. No behaviour changes.

## Context
Line numbers are at 9677afd4.
- The copies: `GetEntityContextTool` (:208-372), `CompareEntitySourcesTool` (:208-437), `FollowTool` (:187-328), and `CatalogTool` in `ListSourcesTool.java` (:235-481), which the two catalog tools share. `CompareEntitySourcesTool.java:75` says that no common base exists.
- `ToolCalls` holds the parts that are already shared: rejected arguments, admission, binding, and the refusal results.
- `EveryToolValidatesInputTest` walks `DataPrismMcpServer.Wiring.specifications()`, so a new tool is covered with no edit. Follow it. Only that test walks every tool: `DenialAuditUnavailableToolTest` builds two.

## Contract
`ToolGate` is package-private and used by composition, not inherited. A tool gives it a name, a capability, its input check and parser, and the entity type to audit. It also gives two functions of the resolved contexts, which the gate calls after the scope and before admission: the whole binding string, and optionally the `names` value. The gate answers with either an admitted call or a finished refusal. Only an admitted call carries the session on to the tool's own work.

The bindings are not alike: the entity tools bind entity type, subject and target sources, and the others bind the tool name and one value. Keep each exactly as it is, because an approval already granted covers one binding.

| Step, in this order | Refused with |
|---|---|
| open the logging scope for the correlation id; note rejected argument names | |
| caller from the transport, else the development caller | `NO_AUTHENTICATED_CALLER` |
| check and parse the input, and hold the result | |
| required correlation id | `EXTERNAL_CORRELATION_ID_REQUIRED` or `_INVALID` |
| authorise the capability | the decision's code |
| resolve the scope | the resolver's code |
| act on the held input result | `TOOL_INPUT_INVALID` |
| admission | the admission code, with the approval id |
| count `MCP_REQUESTS`, and hand over the admitted call | |

Every refusal counts `MCP_DENIED`, writes one audit event and returns its correlation id. If that write fails, the answer is `AUDIT_UNAVAILABLE`.

The differences between the tools are kept, and the tool states each one:

| Difference | Tools |
|---|---|
| input that breaks the schema goes on as an unreadable link, to be counted | `follow`; `list_sources` with a `page` |
| audited entity type of a refusal, with and without a caller | each tool keeps its own |
| `names` in the audit event of an admission refusal, read before admission | the catalog tools |

One thing may change: the log line for a failed audit write may come from `ToolGate` and not from the tool. `docs/conventions.md` (:73-77) names two tools as its place, so update that entry.

## Acceptance
- [ ] AC1 The steps of the first table exist once in `data-prism-mcp`. `GetEntityContextTool` and `CompareEntitySourcesTool` also share one input schema and one parser.
- [ ] AC2 No existing test in the repository is in the diff, `tools-list.json` included, and all of them pass.
- [ ] AC3 `EveryToolRefusalTest` takes every tool from `Wiring.specifications()` through: no caller, correlation id missing, correlation id invalid, capability missing, scope refused, admission refused, admission throwing, and the audit write failing. For each it asserts the client's text; one audit event with its `DENY:` decision, tool name, entity type, `names` and approval id (none when the write fails); `MCP_DENIED` up by one and `MCP_REQUESTS` unchanged, and `DENIAL_AUDIT_UNAVAILABLE` when the write fails; and that no orchestrator method, `listSources` or `describeSource` was called. The expected entity type and `names` are written out for each of the five tools. The arguments are made from each tool's required properties, so a tool added later is picked up with no edit, and the test fails and names it when the made arguments do not pass its schema.
- [ ] AC4 The binding that reaches admission is the same string as before for each of the five tools, pinned by a test.
- [ ] AC5 Both tests are written first and pass on the unchanged tools; the Outcome gives that run.
- [ ] AC6 An architecture rule lets only `ToolGate` and its nested classes, within `data-prism-mcp`, call `AuthorizationService.authorize`, `ScopeResolver.resolve` and `ToolAdmission.admit`, or refer to them. It fails for a fixture that calls one of them, and it asserts that `ToolGate` is found calling all three.
- [ ] AC7 The public constructors of the tools and the factories of `DataPrismMcpServer` are unchanged, and `DataPrismMcpServer.java` is not in the diff.
- [ ] AC8 In a scratch copy each mutation fails a named test: authorisation skipped in the gate; `TOOL_INPUT_INVALID` answered before authorisation; an audit failure answered with the refusal's own code; admission skipped.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
- `every-tool` test — AC3, AC4, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=EveryToolRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*EveryToolRefusalTest.xml`
  min-passing: 9  max-skipped: 0
- `rule` test — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-architecture -am test -Dtest=ToolGateArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*ToolGateArchitectureTest.xml`
  min-passing: 3  max-skipped: 0
- `shape` read — AC1, AC2, AC7, AC8
  how: the diff holds one copy of the steps and none of the files AC2 and AC7 exclude; the Outcome names the test each mutation failed.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- What a tool does once admitted: how the entity tools map orchestrator failures, and how the catalog tools audit their outcome.
- Fewer constructors on the tools or the server, and named audit entries.
- A difference between the tools that looks like a mistake: keep it, and report it in the Outcome.

## Outcome

Landed on 2026-12-26 as merge `bd5eb1b0`, verified at `7b1c8e4e`. The gate steps of the five tools exist once, in `ToolGate`, and an architecture rule keeps `authorize`, `resolve` and `admit` there. `ToolGate` also logs a failed write of a denial audit.

**Verification.** A full `verify` in four parts: 6,642 tests, 0 failed, 42 skipped. No existing test changed.

**Written first (AC5).** `EveryToolRefusalTest` at `ad4b9db9`, with the tools unchanged: 19 run, 0 failed, 0 skipped.

**Mutations**, each in a scratch copy, in `EveryToolRefusalTest`:

| Mutation | Failed tests |
|---|---|
| authorisation replaced by allow-all | `refusalIsAuditedOnce` (`CAPABILITY_MISSING`), `invalidInputIsRefusedAfterAuthorisation`, `bindingsAreUnchanged` |
| `TOOL_INPUT_INVALID` answered before authorisation | `invalidInputIsRefusedAfterAuthorisation` |
| an audit failure answered with the refusal's own code | `failedAuditWriteIsAuditUnavailable` (all seven refusals) |
| admission skipped | `refusalIsAuditedOnce`, `failedAuditWriteIsAuditUnavailable`, `bindingsAreUnchanged`, `unreadableNamesAreLeftOut` |

Removing only the `allowed()` check survives, because `ScopeResolver` refuses a denied decision itself.

**Kept differences that look like mistakes.** `describe_source` audits invalid input with an empty `entityType` where the others use `<unregistered>`. `follow` audits `<unregistered>` with a caller and empty without one. With no caller and no argument, `entityType` is `<unregistered>` for the entity tools and empty for the others.

**Existing gap.** A runtime exception from `authorize`, or one other than `SecurityRefusedException` from `resolve`, leaves `ToolGate` with no audit event.

**For 281.** Nothing: no behaviour changes for a caller.

**Limits.** f-bq9p, f-tjm1 and f-x0s5 (P3) are a Javadoc link that no longer resolves, a misleading comment on `ToolCalls.error` and a missing blank line. f-sfgn (NOTE): a class in the package could still build an `Admitted`; none does.
