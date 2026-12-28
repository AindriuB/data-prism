# 392 — Run the 0.9 evidence: 5,000 items, the soak and the cluster faults

**Repo:** .
**Release:** 0.9.0
**Depends on:** 385, 388, 389, 390, 391, 399
**Owns:**
- docs/plan/perf/soak-0.9.md *(new)*
- docs/plan/perf/scale-0.9.md *(new)*
- docs/plan/perf/soak-0.8.md *(the successor table only)*
- load-test/baselines/0.9/** *(new; result files only)*

## Goal
Show that the release candidate carries what the roadmap promises: 100, 300 and 500 sources, thousands of items in one investigation, and a cluster that behaves as documented when members fail. 0.8.0 shipped with most of this not run.

## Context
Line numbers are at 1ca392c2.
- The soak host is the one of the 0.8 soak. The owner accepted it, and its figures are not quiet-host figures.
- `docs/plan/perf/soak-0.8.md` has the criteria and the tables to fill. 385 makes them measurable, 388 adds the scale scenarios.
- The inputs that 0.8 left to the owner can all be made for a test: cluster and name keys with `openssl rand`, the health and operator tokens from the quickstart issuer, a pause through the operator surface.
- The three-member stack has one fixture source, so a 500-source row for three members cannot be run. Say so. Do not leave it as a gap.
- On a member that joins others, links are refused. The three-member run therefore has no `follow`, no paging and no `follow_bulk`.

## OD-392-1 (decided, coordinator, 2026-12-27): who makes the inputs
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
The keys and tokens that 0.8 left to the owner are throwaway test values, so the agent that runs the tests makes them.

## The runs
| Run | Length | Decides |
|---|---|---|
| R1 single node, 100 sources, links on | 8 h | AC2 of 0.8, all six criteria |
| R2 three members | 4 h | the same, without links |
| R3 5,000 items by batch, at 100, 300 and 500 sources | until done | every item has an outcome; budget exact; audit volume |
| R4 5,000 links by bulk, at the same sizes | until done | counts add up; budget exact |
| R5 one collection of 5,000 records, page by page | until done | every record once |
| R6 `sources-100`, `-300` and a 500-source single-node call | minutes | comparison with `baseline-0.7-quiet.md`, on this host |
| R7 startup probes; kill and restart; kill an owner and its backup; roll all; partition with a pause | about 2 h | AC3, AC5 and the partition row of AC7 |
| R8 cluster key and name key change | about 30 min | AC6 |
| R9 `link-timing.sh` | minutes | AC10 |

## Acceptance
- [ ] AC1 The pass criteria are in the two files, committed, before the first run starts. They are not changed afterwards. A criterion that fails is reported as failed.
- [ ] AC2 Every run used one commit of `main`, a clean tree and images from one snapshot. The files name it.
- [ ] AC3 R1 to R9 each have a result against each of their criteria: pass, fail or not measurable, with the figure.
- [ ] AC4 R3 to R5 replace the estimates in section 6 of the batch design: bytes for each audit event, wall time, reads. The file says which default, if any, cannot carry 5,000 items.
- [ ] AC5 No member logs a "Resolving class ... is not allowed" line in any run, and no subject id is in a result, a log excerpt or either file.
- [ ] AC6 The files hold counts and findings only: no host name, address, user name, key or token. The machine is described by its specification.
- [ ] AC7 Each successor row of `soak-0.8.md` names the task that closed it, or 397.
- [ ] AC8 A failure that is a product fault becomes a finding with its severity. A P1 or P2 stops the release, and the affected runs are repeated after the fix.

## Checks
- `evidence` read — AC1 to AC8
  how: the two files against the raw results, by a reviewer who did not run them.

## Running it
- Watch each run and stop it early when a criterion has already failed. Do not run two at once.
- Pull the load-balancer image first, and set a free subnet (385).
- Put a memory limit on the harness. Stop only the containers you started. Remove the throwaway keys at the end.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.

## Out of scope
- The hostile member, the skewed clock and the packet captures: 397.
- Tuning a default. A change to one is the owner's decision before the cut.
