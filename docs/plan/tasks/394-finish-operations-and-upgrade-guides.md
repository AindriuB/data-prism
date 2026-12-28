# 394 — Finish the operations and upgrade guides

**Repo:** .
**Release:** 0.9.0
**Depends on:** 392, 398
**Owns:**
- docs/operations.md
- docs/migration-0.9.md *(created by 281)*
- docs/multiple-instances.md
- CHANGELOG.md *(`[Unreleased]` only)*

## Goal
The operations guide still carries a "Draft" box from 0.8, and its sizing advice rests on arithmetic. Finish it from the measured runs. Then follow the upgrade guide from a real 0.8.0 installation to the candidate, and correct what does not work as written.

## Context
Line numbers are at 1ca392c2.
- 281, 349, 358 and 359 write their own parts of both pages. This task checks the whole and does not repeat them.
- `docs/plan/perf/scale-0.9.md` and `soak-0.9.md` have the figures.
- From 281 to 384 many Outcomes carry a line for the changelog or the migration page. They are easy to lose.
- A 0.8 configuration stops starting for several reasons in 0.9: no `role-sources`, a retired JSON grammar, the moved JWT settings, empty values, unread settings.

## Acceptance
- [ ] AC1 The "Draft" box is gone. The guide covers: sizing the budget, batches and audit storage with measured figures and the machine they came from; what to watch; backup and restore of the audit trail; stop and restart; adding and removing a member; the key procedures by link.
- [ ] AC2 Each figure names its run. None is presented as a guarantee.
- [ ] AC3 The upgrade was done from the published 0.8.0 image to the candidate, once on a single node and once on three members, following the page alone. The Outcome lists each step that failed, and the page is corrected.
- [ ] AC4 Every startup refusal that a valid 0.8 configuration can now meet is in one table on the migration page, with the change to make.
- [ ] AC5 The Outcome lists each line that a 0.9 task left for the changelog or the migration page, and where it now stands. None is missing.
- [ ] AC6 The page says how to go back to 0.8.0, or that it is not possible and why.
- [ ] AC7 `mkdocs build --strict` and the `check_*.py` checks pass.

## Checks
- `upgrade` read — AC3, AC4
  how: the Outcome's transcript.
- `pages` read — AC1, AC2, AC5, AC6
  how: the pages against the Outcomes and the two evidence files.
- `site` command — AC7
  run: `DP_REQUIRE_NO_STUBS=true mkdocs build --strict`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The support policy and the supported-versions table, which come with 1.0.0.
