# 391 — Verify more MCP clients, and bring the client guides up to date

**Repo:** .
**Release:** 0.9.0
**Depends on:** 344, 348, 349
**Owns:**
- docs/agents/README.md
- docs/agents/stdio.md
- docs/agents/remote-http.md
- examples/agent-config/**

## Goal
The guides cover one client, Claude Code CLI 2.1.271, and describe a server with exactly two tools. The roadmap wants other clients verified in 0.9. Do it before the freeze: a client that cannot read one of our schemas would force a change to a frozen one.

## Context
Line numbers are at 1ca392c2.
- `docs/agents/README.md` says "two tools, each with the same two-field input schema", and `remote-http.md:85` says "exactly two". By now there are eight, `follow` and `follow_bulk` only with links on.
- The served schemas use draft 2020-12 with `$defs`, `dependentRequired` and patterns. Some clients rewrite or reject such schemas.
- A graphical client cannot be driven on the build host. The guide says plainly that none was verified. Keep that rule.
- The Compose quickstart and `examples/agent-config/remote-http/smoke-test.sh` are the set-up to use.

## OD-391-1 (decided, coordinator, 2026-12-27): which clients to verify
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
Verify these four, all without a screen: the current Claude Code CLI, the MCP Inspector in command-line mode, the official Python SDK and the official TypeScript SDK. "Verified" means that it connected with a token, listed every tool with its schemas, and got a correct answer from one call to each.

## Acceptance
- [ ] AC1 For each client the Outcome has the version, the date, the commands and the result for each tool, over HTTP with links on.
- [ ] AC2 Each client also shows a refusal as an error with its code, and accepts a result that has `_truncated`.
- [ ] AC3 A client that alters or rejects a schema is a finding, with the schema construct that causes it. It goes to the owner before 389 closes.
- [ ] AC4 The guides name the verified clients with versions, list the tools as they are, and have a checked-in script for each client. No script holds a token.
- [ ] AC5 The guides say what was not verified, graphical clients included.
- [ ] AC6 `docker/smoke` and `smoke-test.sh` still pass, and `mkdocs build --strict` passes.

## Checks
- `clients` read — AC1, AC2, AC3
  how: the Outcome's transcript for each client.
- `site` command — AC6
  run: `DP_REQUIRE_NO_STUBS=true mkdocs build --strict`
- `read` read — AC4, AC5
  how: the pages and the scripts.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- A package fetched for this goes into a scratch directory, never into the repository or the user's global installs.

## Out of scope
- How well a model uses the tools. That is for the pilot.
- Any schema change.
