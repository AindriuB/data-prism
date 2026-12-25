# 358 — Document per-source authorisation, its migration and its limits

**Repo:** .
**Release:** 0.9.0
**Depends on:** 281, 354
**Owns:**
- docs/tools.md
- docs/architecture.md
- docs/protect-your-own-api.md
- docs/migration-0.9.md
- CHANGELOG.md
- server.json

## Goal
Every 0.8 deployment has to add `role-sources` before 0.9 starts, and a caller may then see fewer sources than before. Say so where an operator, a client author and an upgrader look.

## Context
Line numbers are at 8427d32d; 281 moves some of them.
- docs/plan/specs/2026-12-25-per-source-authorisation.md sections 3, 4 and 6 name what the pages must say. The Outcome of 354 and the merged code win over the spec.
- `docs/configuration.md` has its rows and its section on patterns already (350, 354). Link to them.
- `docs/tools.md`: the driver at :70 builds a two-argument `SecurityPolicy`, which no longer compiles; :514 says that a source that no rule matches is denied "from 0.9"; the grant section is at :690 to :725; the row for `NO_SOURCE_DATA` is at :777.
- `docs/protect-your-own-api.md:329` starts a server with a role and no pattern, which now refuses.
- `server.json` describes the variable of `roles` at :100, with a note on its spelling.
- 281 creates `docs/migration-0.9.md` and is the last editor of the other pages before this task. 349 adds the new tools after it.

## Acceptance
- [ ] AC1 `docs/tools.md` says that a caller may use a source through a tool only if one of its roles grants both; that two tools can therefore show different sources; and that a deployment cannot split tools and sources into two roles.
- [ ] AC2 It says that a link carries no grant: `follow` checks the target under its own, so a link can be refused as `LINK_INVALID`, also after a policy change.
- [ ] AC3 It says that a caller with fewer sources sees fewer inconsistency findings, with no marker, and that `EXPOSE_SOURCE_NAMES` from one role shows the real names of sources that another grants.
- [ ] AC4 The rows for `SOURCE_NOT_AVAILABLE` and `NO_SOURCE_DATA` say which one an untargeted call gets and when.
- [ ] AC5 `docs/architecture.md` has the decision, and what lies outside the check: what a key resolver queries, the source names in metric tags, and `ContextOrchestrator.describe`.
- [ ] AC6 `docs/migration-0.9.md` has a before and after of a policy, the refusal an unchanged one gets, the constructors that changed, the refused `SourceVisibility` bean and the changed code of AC4. It says that `"*"` keeps the 0.8 behaviour.
- [ ] AC7 `CHANGELOG.md` `[Unreleased]` has the feature under Added and the two breaking changes under Breaking.
- [ ] AC8 `server.json` has the variable for `role-sources` beside the one for `roles`, spelled as the test of 350 binds it, and stays valid JSON.
- [ ] AC9 Every policy and command on the owned pages starts with 0.9. The Outcome lists each, and each claim with the source line it was checked against.
- [ ] AC10 `mkdocs build --strict` passes. No page names an employer, a customer or the source of a requirement, or uses real data.

## Checks
- `site` command — AC10
  run: `DP_REQUIRE_NO_STUBS=true mkdocs build --strict`
- `json` command — AC8
  run: `jq -e '.packages[0].environmentVariables | map(.name) | index("DATAPRISM_SECURITYPOLICY_ROLESOURCES_INVESTIGATOR")' server.json`
- `pages` read — AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC9
  how: each statement is on its page and agrees with the source line the Outcome cites.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Any code change. A page that cannot be written truthfully is a finding.
- The new 0.9 tools (349), the audit pages (359), the getting-started guide and its template (282).
