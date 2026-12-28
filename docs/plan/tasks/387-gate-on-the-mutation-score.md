# 387 — Turn the mutation run into a gate

**Repo:** .
**Release:** 0.9.0
**Depends on:** 348, 359, 386, 398
**Owns:**
- pom.xml *(the `mutation` profile only)*
- data-prism-core/pom.xml *(the floors)*
- data-prism-orchestration/pom.xml *(the floor)*
- .github/workflows/mutation.yml
- .github/workflows/release.yml *(one step)*
- CONTRIBUTING.md *("Mutation testing" only)*

## Goal
The roadmap asks for mutation testing that gates the privacy modules, link checks included. Today the weekly run fails on nothing. Set a floor for each part of the privacy code, and stop a release that is under one.

## Context
Line numbers are at 1ca392c2.
- The last eight weekly runs took 27 to 38 minutes each. On every pull request that would about double the wait, so the gate is weekly, on demand and at a release.
- One or two mutants depend on timing: the first local runs differed by one in 1,558.
- `release.yml` runs on the tag, and `publish-central.yml` publishes only once the GitHub release for the tag exists. A failing step before "Create GitHub Release" therefore blocks the publish.
- 398 has moved validation, pseudonymisation and security into core by then. `security` has never been in the mutation run, so its floor starts from the first measurement here. One score for core would hide them: the leak scanner has about 150 mutants beside nearly 4,000. The floors therefore go by package.
- The link code is in `core/link` and `orchestration/links`, so it is already in the run.

## OD-387-1 (decided, coordinator, 2026-12-27): when the gate runs, and its floors
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- It runs weekly, on demand and at a release. Rejected: on each pull request.
- There are five floors: the core packages (`core`, `audit`, `oversight`), `validation`, `pseudonymisation`, `security` and `orchestration`.
- A floor is the measured score, rounded down to a whole percent, minus one.
- A floor may be raised in any change. Lowering one needs the owner.

## Acceptance
- [ ] AC1 Each of the five parts has its floor beside its measured score and date. A part under its floor fails the `mutation` profile, also when the module as a whole is above it.
- [ ] AC2 The profile fails for a part in which PIT finds nothing to mutate. Today `failWhenNoMutations` is false.
- [ ] AC3 `mutation.yml` fails when a part is under its floor and still uploads the reports.
- [ ] AC4 `release.yml` runs the gate before it creates the GitHub release, within the job's time limit.
- [ ] AC5 The Outcome has a run that passes and, from a scratch copy with one test class removed, a run that fails.
- [ ] AC6 `CONTRIBUTING.md` says when the gate runs, what to do when it fails, and who may lower a floor.
- [ ] AC7 The normal build does not run PIT: `help:effective-pom` without the profile shows no `mutationCoverage`.

## Checks
- `gate` command — AC1, AC2
  run: `systemd-run --user --scope -q -p MemoryMax=10G -p MemorySwapMax=0 ./mvnw -B -Pmutation verify -pl data-prism-core,data-prism-orchestration -am`
- `read` read — AC3 to AC7
  how: the workflows, the page and the Outcome. `actionlint` exits 0 on both workflows.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- More modules. `hazelcast` and `reidentification` are candidates after 0.9.0.
