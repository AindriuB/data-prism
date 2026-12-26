# PLAN cut, 2026-12-26 (code review briefs)

Finished or superseded text moved verbatim from `docs/plan/PLAN.md` when 373 to 377 were added. Open items stayed there.

## Block 1: 0.8 plan (agreed 2026-10-20): introduction and landed waves

Waves 1 to 12 have landed (the table below carries one row for waves 1 to 11 and one for wave 12; the records are in `HISTORY-INDEX.md`). The re-plan of 2026-10-23 (owner decision (b), D-RM-1 (a) as amended above) deferred 224, 226, 229, 230, 231 and 264 past 1.0 (`tasks/deferred/`) and kept 225, 227 and 228; the owner cut nothing else from 0.8.0. The briefs carry their own dependencies, **Wave** lines and contract text under `docs/plan/tasks/`; the decisions made during waves 5 to 11 are in `DECISIONS.md`. The full pre-cut text, including the wave-landing records, the owner decisions of 2026-10-27 and the per-wave review notes, is in `archive/PLAN-2026-11-10.md:131-501`.

| Wave | Briefs |
|---|---|
| 1 to 11 | landed 2026-10-21 to 2026-11-09 (268, 218, 219, 238, 239, 243, 258, 259, 220, 221, 240, 222, 242, 265, 244, 257, 203, 206, 223, 241, 248, 269, 245, 267, 207, 210, 225, 271, 285, 288, 208, 227, 246, 262, 284, 289, 290, 211, 228, 247, 256, 292, 294, 249, 250, 251, 272, 287, 291, 296, 297, 298, 293, 299, 252, 254, 300, 253, 286, 301, 302). 295 was deferred past 0.8.0 (`tasks/deferred/295-ack-gated-tombstone-gc-for-the-pause-document.md`) and must be reissued against F1 to F5 of the 228 contract before pickup. Per-wave detail: `archive/PLAN-2026-11-10.md:141-151` and `HISTORY-INDEX.md` |
| 12 to 14b, 0.8.0 waves 1 and 2 | landed 2026-11-10 to 2026-11-16; the rows are in `archive/PLAN-2026-12-23-waves-12-to-0.8.0.md`. Still open from wave 13: 306 (links-enabled capture fixture, unscheduled; `tasks/306-links-enabled-capture-fixture.md`) |
| 15 (0.9) | 273, 274 (done 2026-12-16: 274 PR #286, `441a020d`; 273 PR #288, `7ed0984d`, `tasks/retired/273-*.md`; 0.9 starter onboarding, filed 2026-10-23; see "0.9 starter onboarding plan" below. 273's OD-273-3 (a) mechanism, rewritten 2026-10-26, is in `tasks/273-default-low-stakes-settings.md`; the pre-cut row is `archive/PLAN-2026-11-10.md:155`) |
| 16 to 19a (0.9) | landed 2026-12-17 to 2026-12-23: 275, 276, 277, 278, 279, 323, 325, 326, 327, 328, 329, 330 (`tasks/retired/`; `HISTORY-INDEX.md`) |
| 19c, 19d (0.9) | 331 to 335 done; 334 merged as PR #314 on 2026-12-24 (`tasks/retired/`) |
| 20 (0.9) | 280 done; merged as PR #315 (`8427d32d`) on 2026-12-24 |

## Block 2: 0.9 starter onboarding plan: landed tasks

- 273 to 279, 323 and 330 to 335 have landed (`HISTORY.md`). 329 gave the connector's startup refusals a code and a core type. 330 refuses two mislabelled declarations, 331 non-conforming source names and 332 scalar YAML anchors; 333 sends the path of `base-url`, and a source's `path`, as they are written; 334 refuses a JSON `path` that is not under `base-url`, and 335 passes the member port to Kubernetes discovery and refuses an override that differs from it. 279 made startup refusals name the property, an example and the doc anchor. 280 added three runnable examples. 281 updates the reference docs. 282 writes the getting-started guide and the `application.yaml` template. 283 is the public template repository.

## Block 3: Follow-ups from wave 7: done item

- Audit-sink interrupt bug: done as task 297 (PR #214, 2026-11-06; kept as history). Related, recorded in wave 6: 208's recognisers do not restore the interrupt flag, to protect the audit sink; 297 removed that reason, so see the wave-8 follow-up that reconsiders it.

## Block 4: Follow-ups from wave 8 (all settled)

Follow-ups from wave 8, each belonging to the task named (Lows unless said otherwise):

- Links for configured sources must be settled before 255; settled by 254's review as task 301 (wave 11).


## Block 5: Follow-ups from wave 3: closed item

- 255: supplying `LinkKeys`' held-key-id set and the health signal for a supplier that returns null or throws are done (`LinkKeyResolution.java:56`, `LinkKeysHealth.java:39-55`); no longer open.

## Block 6: External review of PR #154: closed item

- 261: `docs/audit.md` must list `REFUSED:LINK_ATTEMPTS_{LOCKED,OVER_LIMIT,CEILING,LIMITER_UNAVAILABLE,OPEN_FAILED}` (PR #157, the 269 revision) and `REFUSED:LINK_KEY_UNAVAILABLE`; it and `docs/tools.md` must list the retryable client code `LINK_CHECK_UNAVAILABLE` (OD-269-5). Closed 2026-10-23: recorded in 261's Context bullets (PR #158).

## Block 7: 0.8 backlog: done item (cluster-refusal retry)

- Done in 245: `OversightOperatorController.resume` now follows OD-08-14 (a), with a linked `DENY` when the apply fails.

## Block 8: 0.8 backlog: done item (233)

- Done in 244 (tools) and 245 (re-identification and operator): a denial whose audit write fails answers `AUDIT_UNAVAILABLE` and counts a metric. Original note: a denial whose audit write fails answers `AUDIT_UNAVAILABLE` and counts a metric, consistently across the re-identification, operator and tool paths. Today `ReidentificationService.refuse` and `refuseApproval` and the operator controller's `recordDenial` swallow the failed audit and still refuse. The 233 brief wrongly called the `AUDIT_UNAVAILABLE` answer existing behaviour; the owner waived that acceptance item.

## Block 9: 0.8 backlog: done item (232)

- Done in 235: `ReidentificationService` re-reads with `find` on an uncertain outcome before auditing DENY.

## Block 10: 279 follow-ups: closed item

- f-jx2x and f-k08q: closed by 335.

## Block 11: 279 follow-ups: fixed item

- A JSON source's `path` that is a full URL: fixed by 334, PR #314 (0.8.0 has the bug).

## Block 12: 279 follow-ups: closed item (333)

- f-9vkn (residual, D17) and f-nex6: closed by 333.

## Block 13: Contract register successor tasks: S2 done

- S2 (0.7, done): task 233 (OD-200-2 and OD-200-14), landed 2026-10-20.

## Block 14: Contract register successor tasks: S5 done

- S5 (done): the D-070-3 line in `PLAN.md` is corrected by the OD-200-1 decision, recorded 2026-10-20.

## Block 15: Found by the documentation audit of 2026-09-09: item that became tasks 12 and 13

- `ArchitectureTest.pseudonymisationIsDeterministic`'s missing `Instant.now()`
  check, and boundaries 2, 3, 5, 6 in `docs/architecture.md` having no
  enforcing test — see that file's boundaries section for the full
  enforcement audit — are now tasks 12 and 13 above, not free-floating items.

## Block 16: Found by task 10: item that became task 11

- The seventh cannot-fail assertion this survey found —
  `RestDataSourceAdapterHttpTest.java:97`'s bare
  `isInstanceOf(RuntimeException.class)`, the same vacuous form task 08
  removed from its neighbour — is now task 11 above, not a free-floating
  item. A survey of every test module found no other test asserting on a
  platform-specific exception type or message, so the cross-platform problem
  task 10 fixed appears confined to the one test it fixed.
