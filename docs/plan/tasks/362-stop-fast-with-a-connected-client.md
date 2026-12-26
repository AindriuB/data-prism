# 362 — Stop the server promptly while an MCP client is connected

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/operator/StopWithConnectedClientTest.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/McpTransportWiring.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/McpStreamShutdown.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/McpStreamShutdownTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/bean-inventory/**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/HttpInboundGuard.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServer.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/HttpInboundGuardTest.java

## Goal
From the code, a server that still has an MCP client connected takes 30 seconds to stop. `docker stop` kills after 10 by default and Kubernetes after 30, so the process can die before Hazelcast leaves cleanly and before the audit `SHUTDOWN` checkpoint is written. First confirm it with a test. Only if the test fails on the unchanged code, end idle MCP streams before the web server waits for them, without cutting a tool call that is running.

## Context
Line numbers are at 8427d32d.
- The evidence so far is in test logs, not from a deliberate reproduction: `Shutdown phase 2147482623 ends with 1 bean still running after timeout of 30000ms: [webServerGracefulShutdown]`, 186 times in 80 sampled CI jobs, always in the server tests. Those tests close their client asynchronously and sometimes lose the race.
- `McpTransportWiring.java:106` closes the MCP server as a bean destroy method, which runs after every lifecycle phase. Spring Boot's graceful web server stop is phase `SmartLifecycle.DEFAULT_PHASE - 1024`. A `SmartLifecycle` in a higher phase stops before it.
- From the bytecode of SDK 2.1.0, `McpStreamableServerSession.close()` closes every open stream of the session, response streams included. Closing the transport earlier is therefore not enough by itself: it would cut calls in flight.
- Every HTTP request passes through `HttpInboundGuard.service` (:83), so that is where a request in flight can be counted. The listening stream is the client's `GET`; a tool call is a `POST`.
- `OperatorHarness.mcpClient` returns a connected client, and `OperatorHarness.close` closes the context.
- `docs/audit.md:997` describes the `SHUTDOWN` checkpoint.

## Contract
| Moment | Behaviour |
|---|---|
| stop begins | new MCP requests are refused, as the SDK refuses them while closing |
| calls in flight | each finishes and its answer reaches the client, for as long as Spring's own shutdown timeout allows |
| no call left | listening streams are closed and the web server stops at once |
| timeout reached | as today: the remaining work is cut and the process stops |

## Acceptance
- [ ] AC1 The new test, written first and run on the unchanged code: a client is connected with its listening stream open, the context is closed, and the time is measured. The Outcome records it. **If it is under 10 seconds, stop here and report: the premise is wrong, and nothing else is built.**
- [ ] AC2 After the change the same stop takes under 5 seconds, and no `still running after timeout` line is logged.
- [ ] AC3 With the file audit sink and a client connected, the `SHUTDOWN` checkpoint is in the audit file after the stop, and the chain verifies.
- [ ] AC4 A tool call that is inside a source adapter when the stop begins completes: its answer reaches the client, and it is audited once. The test holds the adapter on a latch, not a sleep.
- [ ] AC5 A request that arrives after the stop began is refused and reaches no source.
- [ ] AC6 A call that never finishes does not hold the stop past Spring's configured phase timeout. The test sets a short one.
- [ ] AC7 A context without the HTTP transport, and one with no client, start and stop as before.
- [ ] AC8 No test shortens `spring.lifecycle.timeout-per-shutdown-phase` to hide the wait, except AC6's.
- [ ] AC9 In a scratch copy each mutation fails a named test: the lifecycle in a phase after the web server's; streams closed without waiting for calls in flight.
- [ ] AC10 `./mvnw -B verify` passes. The Outcome gives the time of the server module before and after, and the count of `still running after timeout` lines in its reports.

## Checks
- `stop` test — AC1, AC2, AC3, AC4, AC5, AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-server -am test -Dtest=StopWithConnectedClientTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-server/target/surefire-reports/TEST-*.xml`
  min-passing: 5  max-skipped: 0
- `wiring` test — AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=McpStreamShutdownTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*.xml`
  min-passing: 3  max-skipped: 0
- `evidence` read — AC1, AC8, AC9
  how: the Outcome has the time measured on the unchanged code and names the failing test of each mutation.
- `verify` command — AC10
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `server.shutdown=immediate`, or a shorter default timeout: either would cut running calls.
- A `stop_grace_period` or `terminationGracePeriodSeconds` in the compose and Kubernetes files. If a call can still need more than 10 seconds, say so in the Outcome and leave the choice to the owner.
- The docs line for `docs/operations.md`: 349 owns that file. Give the sentence in the Outcome.
