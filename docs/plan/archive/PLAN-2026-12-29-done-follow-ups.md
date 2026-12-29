# PLAN cut, 2026-12-29 (done follow-ups)

Done items and landed wave rows moved verbatim from `docs/plan/PLAN.md` when 380 and 383 were recorded. Open items stayed there.

## Block 1: releases 0.7.0 to 0.8.0 (open work intro)

0.7.0 is released (2026-10-20); see `HISTORY.md`, "0.7.0 released". Every 0.7.0 task has landed on `main`. 0.8.0 is released (tag `v0.8.0` at `78f326f1`, 2026-11-15; Maven Central, the ghcr image and the MCP registry, with both advisories published 2026-11-16); see `HISTORY.md`, "321 and 263: 0.8.0 released". The 0.8 plan below is kept for its follow-ups. 0.7.1 is released (2026-10-22, tag `v0.7.1` at `256d5e16`; Central, ghcr image and MCP registry); see "0.7.0 and 0.7.1: released" below and `HISTORY.md`.

## Block 2: landed wave rows of the 0.9 features table

| Wave | Tasks |
|---|---|
| F and 1, landed 2026-12-26 | 336, 338, 350, 364, 373 to 378 |
| 2 | 351, 352, 353, 355, 372, 400, 401 (landed 2026-12-28) |
| 3 | 354, alone (landed 2026-12-28) |
| 3a | 379, alone (landed 2026-12-28) |

## Block 3: 401, 379, 380 and 378, done

- 401, landed 2026-12-28: Spring Boot 4.1.4. The scheduled supply-chain run of 2026-12-28 (52230771380) failed on GHSA-qrf8-rpgm-gx6r; `main` has the fix, and the next scheduled run shows it.
- 379 landed 2026-12-28, so 380 and 383 are off hold on it and 402 waits for 381 only.
- 380: show in `identity` only the record's own compared values, since it can show another person's pseudonym (f-e58j, f-611k, f-7p94). Must land before 0.9.0; OD-380-1 decided (a) by the coordinator.
- 351, 379 and 380 overlap in files pairwise, so they run one after another: waves 2, 3, 3a (379) and 3b (380), approved by the owner on 2026-12-27 once pull request 326 is merged. 379 also edits `ArchitectureTest`, as 371 does; 380 overlaps 340, 341, 343, 348 and 356.
- 378 landed 2026-12-26 and fixes the P2 f-fhzh of 373.

## Block 4: migration decisions, written into `docs/migration-0.8.md`

Owner decisions that change behaviour and belong in `docs/migration-0.8.md`: the cutover is non-rolling and refuses `UNSEALED_CLUSTER_STATE` when no other verified 0.8 member is present (cached state is fetched again, pending approvals must be requested again); every serving 0.8 member fences 0.7 members by keeping key `all` = TRUE in `dataprism.oversight` (residuals: anyone on the network can delete the fence until it is re-asserted, and plain-Java embedders using `ToolAdmission.none()` are not fenced); `dataprism.limits.scope-read-budget` stays 100 but now counts source reads; the new defaults are `request-timeout` `PT10S` and `scope-total-read-budget` 50,000; `SKIPPED_OVER_LIMIT` is removed before the 0.9 freeze (Breaking in `CHANGELOG.md` when built); a missing shared link limiter refuses with `MISSING_SHARED_LINK_LIMITER`, which in 1.0 refuses links and page links on every `tcp-ip` or `kubernetes` member (264 deferred). Per-instance weakening of the link limiter is excluded. Added 2026-10-23 (owner decision (b)): a `tcp-ip` or `kubernetes` member needs `dataprism.hazelcast.trusted-network: true` and a private `member.interface` (284), and a plain-Java joining member needs the same declaration (287).

## Block 5: follow-ups from wave 7, done item

- Audit-sink interrupt bug: done (297); the open question on 208's recognisers is under "Untasked security follow-ups" (archive:308).

## Block 6: Hazelcast defects fixed in task 202

  - approval consumption relies on `IMap.lock`, which is unsafe under split brain (`HazelcastApprovalStore.java:151-165`, `:193`), fixed in task 202;
  - locks have no timeout (`HazelcastScopeBudget.java:44`, `HazelcastCallerRateLimiter.java:32`, `HazelcastApprovalStore.java:59`, `:90`, `:151`, `:193`), fixed in task 202;

## Block 7: byte cap, landed as 383

- Byte cap (OD-291-2 (b), `DECISIONS.md:158`): briefed as 383. On landing, add the byte cap to the docs' memory clause; the clause stays, since neither cap is a memory limit.

## Block 8: branch protection on `main`, resolved

  - Resolved 2026-09-09: `main` is protected and requires the `build` check (`docs/workflow.md`, Phase 4).

## Added when 342 was recorded: landed wave rows 3a to 3c

| Wave | Tasks |
|---|---|
| 3a | 402 (landed 2026-12-29) |
| 3b | 380, alone (landed 2026-12-29) |
| 3c | 381 (landed 2026-12-29), 382 (landed 2026-12-29), 383 (landed 2026-12-29), 384 (landed 2026-12-28), 385 (landed 2026-12-28) |

## Added when 342 was recorded: done items

- 341, outside review of PR 347: both findings are settled in the briefs (347-1 is a limit that 349 states, 347-2 is in the description of 342).
- Speed: 369 to 372, all landed (372 on 2026-12-28, the others on 2026-12-29).
- A changed result: 382 (landed 2026-12-29) adds the status of each source to `compare_entity_sources`. It closes the usage review of D-RM-13 (a).
- 354: a second security review at high effort on 2026-12-28 found that the source grant holds (a differential test, 19,656 calls over 120 random estates), with no P1; its two P2 were 402 (landed 2026-12-29). From that date security-related reviews run at high effort (owner).
- Paging: 336, 338, 340 (all landed).
