# 349 — Document the batch, paging, bulk and entity-model tools, and bring the register up to date

**Repo:** .
**Release:** 0.9.0
**Depends on:** 281, 339, 340, 342, 344, 345, 347, 348, 358, 359
**Owns:**
- docs/tools.md
- docs/audit.md
- docs/operations.md
- docs/architecture.md
- docs/migration-0.9.md
- CHANGELOG.md
- docs/plan/design/contract-register.md

## Goal
Every name these tasks add is frozen at 0.9.0 and has to be on a page a user reads. Write the tool reference, the audit rows, the sizing advice, the migration notes and the changelog from the merged code, in one pass, and mark the register rows as shipped.

## Context
- The Outcomes of 336 to 348 and the merged code. Where a design document and the code differ, the code wins.
- docs/plan/design/contract-register.md section 15 lists, for each kind of name, what must be documented and what pins it.
- `docs/tools.md` still has `describe_entity_model` under "Not yet built". Its other tool sections are the shape to follow: arguments, result fields, errors, one worked example.
- Boundary with 306: that task owns the captured `_links` and `follow` examples and the note that they are not captured. It runs after this one. This task adds the new parts of those sections and leaves the existing shapes alone.
- Worked examples come from a run of `examples/parcel-trace` (347), with its invented data. State the command.
- `docs/configuration.md` has its rows already (345, 348).
- From 362, for `docs/operations.md`: "A stop refuses new MCP requests, lets running calls finish within spring.lifecycle.timeout-per-shutdown-phase (30s by default) and then closes the MCP streams, so give the container a stop grace period longer than your longest request (docker stop allows 10s by default)." Check it against f-h7vd: an application that mounts its own `dataPrismMcpServlet` still waits out the timeout.
- From 362, for `CHANGELOG.md` `[Unreleased]`: the server no longer waits 30s to stop while an MCP client is connected, and `HttpTransport.refuseAndAwaitIdle(Runnable)` is a new public method.

## Acceptance
- [ ] AC1 `docs/tools.md` has a section for each of `get_entity_contexts`, `follow_bulk` and `describe_entity_model`: capability, arguments, result fields, codes, one example from a run. "Not yet built" names only what is not built.
- [ ] AC2 It explains `_truncated` and `_page`, says plainly that a client which ignores `_truncated` has a partial answer, and says that nothing is cut while links are off, or for a caller without `FOLLOW` (OD-345-1).
- [ ] AC3 It says how a client treats an `outcome`, `deferredBy` or count key it does not know, and that `DEFERRED` items are sent again. It says that a batch can also be deferred because its text is more than one scan can read, and that an item can be refused because it shows a value that is protected in another item of the same batch, which a call for that item alone would answer (OD-341-2). It names one limit of a batch and a bulk call: a source that does not react when its call is cancelled can hold all shared calls, so that later items or links are deferred although their other sources are healthy; asking again gets through (347-1).
- [ ] AC4 Every code in `freeze/codes.txt` that 336 to 348 added is on a page, with who sees it.
- [ ] AC5 `docs/audit.md` has the envelope and item events of a batch and a bulk call, both `*_DEFERRED` decisions, the new `catalog` and `link` reasons, and which events have an empty subject and why.
- [ ] AC6 `docs/operations.md` has the read-budget formula (items times sources per item), what a batch and a bulk call take from the caller's rate limit, the rule that `follow_bulk` is approval-gated with `follow`, and the new metrics.
- [ ] AC7 `docs/migration-0.9.md` says that one over-large source is now refused alone where 0.8 refused the call, how the per-source caps act with links on and off, and that three capabilities have to be granted before the tools can be used.
- [ ] AC8 `CHANGELOG.md` `[Unreleased]` has entries for the three tools, collection paging, the new keys and codes, and the changed refusal.
- [ ] AC9 `docs/tools.md` links to the parcel example, and `docs/operations.md` does from its section on links.
- [ ] AC10 In the register, each name built here is `shipped` with its source line, each proposed name not built is removed or says why, and the differences the briefs record are in section 12.
- [ ] AC11 The Outcome lists each claim checked against the code with its source line. No page names an employer, a customer or the source of a requirement, or uses real data.
- [ ] AC12 `mkdocs build --strict` passes, and so do the freeze tests, which read the register.

## Checks
The counts for existing classes start from their test methods at 8427d32d, or from the task that adds the class.
- `site` command — AC12
  run: `DP_REQUIRE_NO_STUBS=true mkdocs build --strict`
- `freeze` test — AC12
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-architecture -am test -Dtest='io/github/aindriub/dataprism/architecture/freeze/*Test' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*FreezeTest.xml`
  min-passing: 13  max-skipped: 0
- `pages` read — AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC8, AC9, AC10, AC11
  how: each statement is on its page and agrees with the source line the Outcome cites.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Any code or schema change. A page that cannot be written truthfully is a finding.
- Per-source authorisation by role and audit-entry size: their own tasks document them.
- `README.md` and `docs/index.md`, which 282 owns, and the onboarding pages (281, 282) and the captured `follow` examples (306).
