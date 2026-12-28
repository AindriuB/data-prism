# 388 — Add load scenarios for an investigation of 5,000 items

**Repo:** .
**Release:** 0.9.0
**Depends on:** 345, 348, 385
**Owns:**
- load-test/** *(not `load-test/baselines/**`)*
- .github/workflows/load-test.yml

## Goal
The design asks for a run of 5,000 items by batch and by bulk at 100, 300 and 500 sources (`design/batch-and-bulk-follow.md` section 8, item 28), and 1.0 promises that evidence. The harness knows neither tool. Teach it both, and the reading of a long collection page by page.

## Context
Line numbers are at 1ca392c2.
- "At 500 sources" is the size of the estate. One call still asks at most `max-sources` sources, 8 by default, so the scenarios name 8 targets for each item. That gives 40,000 reads, which fits the default `scope-total-read-budget` of 50,000.
- Batches: 16 items by default, 64 at the ceiling. That is 313 or 79 calls.
- Bulk: at most 100 links in a call, so at least 50 calls. The links come from the batch answers, as an agent gets them. A group link (348) covers a collection page.
- Paging reads the origin again for each page. At 60 records a page, 5,000 records take 84 reads of one subject, and the default budget for one subject is 100.
- Section 6 of the design estimates the audit volume: about 5.9 KB for a typical item. The run replaces the estimate.
- `sources-300.json` raises `max-sources` to 300, which measures one very wide call. Keep it. It is another question.

## Acceptance
- [ ] AC1 The mix knows `getEntityContexts`, `followBulk`, `followBulkGroup` and `followPage`. A scenario can also name a fixed number of items instead of a duration, and then ends when each item has an outcome.
- [ ] AC2 The driver sends `DEFERRED` items again, gives up after a stated number of rounds, and reports the items left.
- [ ] AC3 There are scenario files for batch and for bulk at 100, 300 and 500 sources with 5,000 items each, on default limits, and one that pages through a collection of 5,000 records.
- [ ] AC4 A result has: items by outcome and code; calls and rounds; wall time; latency for each tool; reads made and the budget block of 385; audit events and bytes, in total and for each item.
- [ ] AC5 The driver checks its own sums. The outcomes add up to the items asked. The counts of a bulk answer add up to its `requested`. The paged records are all there, once each. A difference makes the run fail.
- [ ] AC6 A run needs no real data and writes no subject id, link or label into the result.
- [ ] AC7 A shortened run of each kind (100 items, 8 sources) passes, and the Outcome has its figures.
- [ ] AC8 `load-test/README.md` describes the scenarios and the new result fields.

## Checks
- `harness` command — AC1, AC2, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 load-test/run.sh --build-only`
- `read` read — AC3, AC4, AC6, AC7, AC8
  how: the files, the README and the Outcome.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The full runs and what they show: 392.
- Any change to a default. A default that cannot carry 5,000 items is a finding for 392.
