# 397 — Run the cluster against a hostile member, a skewed clock and a packet capture

**Repo:** .
**Release:** 0.9.x, required before 1.0.0
**Depends on:** 392, 395
**Owns:**
- load-test/soak/**
- load-test/src/main/java/io/github/aindriub/dataprism/loadtest/hostile/** *(new)*
- docs/plan/perf/soak-0.9.md *(created by 392; the AC7 and AC8 tables only)*

## Goal
The last rows of the 0.8 soak that have never run: a member that floods the cluster with tampered entries, a member whose clock is wrong, and a capture of the member port. They need tools that the repository does not have. The claims they check are already on `docs/multiple-instances.md`, and JVM tests cover the logic, so they may follow 0.9.0, but not 1.0.0.

## Context
Line numbers are at 1ca392c2.
- `fault-hostile-member.sh` wants `TAMPER_FLOOD_CMD`, and `fault-clock-skew.sh` wants `FAKETIME_LIB`. Neither exists.
- In 1.0, approvals and counters cross the member port in the clear, and the docs say so. The capture must show them. It must not show a subject id.
- Open findings on these scripts, from PR 243: 243-15, -17, -26, -30, -31, -35 and -36.
- This is a tool that attacks our own test cluster. It runs on loopback or on the overlay's own network, and refuses any other address.

## OD-397-1 (decided, coordinator, 2026-12-27): when these runs are made
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- **Chosen:** after 0.9.0 and before 1.0.0. They need new tools, and check claims that JVM tests already cover.
- Rejected: before 0.9.0.

## Acceptance
- [ ] AC1 A small Hazelcast client in the harness writes tampered and foreign entries at a set rate. It refuses an address outside the overlay's subnet. It is not in any published artifact.
- [ ] AC2 During the flood, member CPU stays bounded, readiness goes DOWN under `refuse`, no tampered value reaches an answer, and the cluster recovers when the member leaves.
- [ ] AC3 With one clock 90 seconds ahead, and then behind, the pause lease and `expiresAt` stay within the tolerance of the cluster design. The skew comes from a derived test image. The script puts the clock back.
- [ ] AC4 The capture shows no subject id, and the page's statement of what is in the clear matches what it shows. The capture file is deleted after counting.
- [ ] AC5 The seven script findings are closed.
- [ ] AC6 The tables are filled with counts and findings only. A claim on the page that does not hold is corrected or becomes a finding.

## Checks
- `harness` command — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 load-test/run.sh --build-only`
- `evidence` read — AC2 to AC6
  how: the tables against the summaries.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Defending a cluster on an untrusted network, which is deferred past 1.0.
