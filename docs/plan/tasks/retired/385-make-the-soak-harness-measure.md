# 385 — Make the soak harness measure what the 0.8 run could not

**Repo:** .
**Release:** 0.9.0
**Depends on:** 353
**Owns:**
- load-test/** *(not `load-test/baselines/**`)*
- docker/multi-instance/compose.yaml

## Goal
The 0.8 soak did not pass as written, because five of its criteria could not be read from what it recorded. This task closes eight of the nine successor rows of `docs/plan/perf/soak-0.8.md` (AC9). The ninth, the runs that were not made, is 392 and 397. Without them the 0.9 run would end the same way.

## Context
Line numbers are at 1ca392c2, under `load-test/src/main/java/io/github/aindriub/dataprism/loadtest/` unless a path is given.

| Row of soak-0.8.md | Where it comes from |
|---|---|
| Labels and links outlive a scope rotation | `MixedCalls.State` (:63) keeps them, and `absorb` replaces labels only on success |
| Raw results and refusals by operation were lost | `ResultWriter`; the raw files were not kept |
| AC2.4: no budget figure | nothing in the result compares reads made with the budget. `SyntheticSources.Served` already counts the calls of each source |
| AC2.1: no member heap | the member image is a JRE without `jcmd` |
| AC2.3: target mode writes no source statuses | `ResultWriter.document` leaves them out when `target` is set, although the driver parses them |
| AC2.6: single node has no "Resolving class" count | only `soak/common.sh` counts it, for members |
| Hour-6 thread spike | the interval rows cannot say what ran in the sample |
| Fixed cluster subnet | `soak/compose.soak.yaml` and `docker/multi-instance/compose.yaml:66` repeat 172.28.57 in the subnet, the join lists, the member interface and each fixed address |
| Load-balancer image not pulled | `common.sh` runs `up` with `--pull never` |

## OD-385-1 (decided, coordinator, 2026-12-27): how the harness measures
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- **Budget by behaviour.** The server exposes no budget counter, and none is added for a test. The reads of one subject in one scope that the sources served must never pass the budget, and the first refusal must come exactly when the next call would pass it.
  Rejected: a counter in the server.
- **Member heap from the GC log.** The overlay sets `-Xlog:gc` through `JAVA_TOOL_OPTIONS`, and a script reads the heap after each collection. The image does not change.
- **One prefix.** The subnet becomes one variable, with today's value as its default.

## Acceptance
- [ ] AC1 When the scope number changes, a worker drops its labels, links and page link before its next call. A test with a rotation in the middle sends none of the old ones.
- [ ] AC2 A result has refusal codes for each operation, in every interval and in total. The run keeps the raw result file under a name that a later run does not overwrite.
- [ ] AC3 A result has a `budget` block: the budget, the most reads any subject had in one scope, and the subjects refused too early or too late. For the harness server the reads come from the synthetic sources. For a target they come from the answered calls, and the block says so.
- [ ] AC4 A target result has the source statuses that the calls returned.
- [ ] AC5 The harness result has the count of "Resolving class ... is not allowed" lines of its own server, or `unknown` when the log cannot be read. It is never 0 for a log that was not read.
- [ ] AC6 A script prints, for each member and hour, the heap after collection. It was run once against the overlay.
- [ ] AC7 Each interval row says which operations were in flight at its sample and which scope number was live.
- [ ] AC8 With the variable unset, `docker compose config` of both files is byte for byte as before, apart from the `JAVA_TOOL_OPTIONS` lines that the heap log adds to the overlay. With another prefix, no 172.28.57 address is left in either. The three-member overlay starts on it.
- [ ] AC9 `soak/README.md` has the pull step for the load balancer, the variable, and no claim that the owner must supply the keys or the health token. It says how to make each throwaway value.
- [ ] AC10 `SKIPPED_OVER_LIMIT` is gone from the status list, the tests and `load-test/README.md` (row 14b (d), moved from 322). The committed baselines keep it.
- [ ] AC11 `load-test/run.sh --build-only` passes, and `load-test/run.sh load-test/scenarios/sources-8.json` writes a result with every new field.

## Checks
- `harness` command — AC1, AC2, AC3, AC4, AC5, AC7, AC10, AC11
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 load-test/run.sh --build-only`
- `overlay` read — AC6, AC8
  how: the Outcome has the output of the heap script and of the two `config` comparisons.
- `read` read — AC9
  how: the diff.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- Use a Compose project name and a subnet of your own. Stop only the containers you started.

## Out of scope
- The batch, bulk and paging scenarios: 388.
- A tamper-flood tool and a skewed clock: 397.
- The other script and harness Lows of PR 243 and PR 254 in `PLAN.md`.

## Outcome

Landed 2026-12-28, verified at `5a1042a4faa87991bb1d8f49ff1819dd9459bf43`. A result now has refusal codes for each operation, a `budget` block, the source statuses of a target run, the count of class-resolution refusals of the harness server, and, in each interval row, the operations in flight and the live scope. A worker drops its labels, links and page link when the scope changes. `soak/heap-after-gc.sh` prints each member's heap after collection, and `DATAPRISM_CLUSTER_SUBNET_PREFIX` moves the cluster subnet of the multi-instance Compose files. This closes eight of the nine successor rows of `docs/plan/perf/soak-0.8.md`; the runs that were not made are 392 and 397. No soak has been run again.

The budget is judged by behaviour. The harness resolver tells the synthetic sources of each call it gets, so the resolver charge is measured and not estimated (`budget.resolverCalls`). A target whose mix has a follow gets no verdict, and `budget.notJudged` says why.

Checks: 225 harness tests at the head, 0 failed, 0 skipped, and `sources-8` run there with a complete budget block. No whole verify was run, because the branch leaves the reactor's modules alone. A tester ran the three-member overlay, the heap script and AC8 at `b2838eab`, and nothing they rest on changed after it: every member logged `Members {size:3`, 480 of 480 calls were made, nothing was accused, and the heap script exited 0 with 43 to 45 MiB as the most after a collection. With the subnet variable unset, the base file's `docker compose config` is identical to `main`'s and the overlay's differs only in the `JAVA_TOOL_OPTIONS` lines; with another prefix neither holds a 172.28.57 address. Four code reviews, three fix rounds, the last review clean. Acceptance was approved.

A real `soak-single-node` run with the scope total lowered to 6,000 for 150 s made 5,973 reads and 27 resolver calls in the scope and 371 refusals, one not judged, and no subject was refused early or late.

Mutations in scratch copies, each over all 225 tests or over the named class:

| Mutation | Failing test |
|---|---|
| `ledger.started(1, ...)` | `HarnessBudgetWiringTest.readsAfterARotationCountInTheNewScope` |
| targeted and translated calls count no reads, and a follow is not charged to the link subject | `MixedCallsTest.eachCallSaysWhatItReadsAndAFollowDrawsOnTheSubjectOfItsLink` |
| `ledger::served`, `read.accept`, `ledger.started` or the observer wiring removed (at `b2838eab`) | `HarnessBudgetWiringTest` |

`BudgetLedgerFuzzTest` is seeded, runs 1,500 times for each mix (also run once at 15,000), never accuses a correct server, and reports a server with no subject limit, no scope total or an uncharged resolver.

Limits of the budget verdict:

- Each of the three server defects is seen by at least one shipped scenario and not by every one. No subject limit: `failure-read-budget` and the three-member run, not `soak-single-node`. No scope total: `soak-single-node`, not the three-member run. Resolver not charged: `soak-single-node` only.
- A 0 says nothing about a limit that the run never reached.
- A target whose mix has a follow gets no verdict.
- A lost resolver report could make a later refusal look early.
- A resolver that is charged and not called (pool full or deadline passed, answered `RESOLVER_FAILED`) cannot make a server look late.
- After an unanswered call or a refusal for another reason, a budget refusal counts as justified only if the budget was already spent to the last read.
- The ledger's three-member figures come from a model and a two-minute run, not from a soak.

Found and not fixed: the packaged server answers `/actuator/health/readiness` with 403 to a valid token (397), and the overlay refused 105 calls with `OVERSIGHT_UNAVAILABLE` in its first 40 seconds (look before 392). Both are in `PLAN.md`.

Changelog: none, the change is in `load-test/` and one Compose file. An earlier implementer note proposed a line that names the subnet variable; the last note says none.

Open follow-ups, in `PLAN.md`: f-0gw2, f-21qv, f-67xe, f-h2xm, f-qncb (P3), f-c16s and f-70c0 (NOTE).
