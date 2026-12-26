# 366 — Run eight Hazelcast spikes on an upgrade, weekly and at release, not on every pull request

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q03AdministrationSpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q04SerializationFilterSpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q06DuplicateUuidSpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q08EntryProcessorBackupSpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q09MemberLocalStateSpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q10LockedKeySpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q11MergedEventSpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/Q13ManagementCenterProtocolSpikeTest.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/spike/package-info.java
- .github/workflows/upgrade-checks.yml
- .github/workflows/release.yml
- CONTRIBUTING.md

## Goal
Eight spike classes pin how Hazelcast itself behaves. They take about 142 seconds of every CI job, and their answer can change only with the Hazelcast version, which is pinned, or with the JDK. Take them out of the normal build and run them when either can have changed. The owner decided this on 2026-12-25.

## Context
Line numbers are at 8427d32d.
- The eight: Q03, Q04, Q06, Q08, Q09, Q10, Q11 and Q13. Q01, Q02, Q05 and Q07 stay in the normal build; they take about 3 seconds.
- `Q02LogLineSpikeTest` asserts the literal `5.7.0`, so a version bump fails the normal build. That is the reminder to run the rest.
- `LinkTimingSoakTest` :26-27 shows the pattern: `@Tag` plus `@EnabledIfSystemProperty`.
- `pom.xml:77` holds the Hazelcast version. `mutation.yml` is a weekly workflow to copy the shape from; `release.yml:29` runs the release build.
- `action-refs.yml` refuses an action reference that is not a full version tag or a SHA.
- `load-test/run.sh --build-only` builds the load-test harness and runs its 23 test classes. No push or pull request runs them.
- `spike/package-info.java:145` says that Data Prism does not set trusted interfaces. It does (`PrivacyCluster.java:1254`).

## Acceptance
- [ ] AC1 A plain `./mvnw verify` skips the eight classes and runs the other four. The skipped classes show as skipped, with a reason that names the property.
- [ ] AC2 `-Ddataprism.spikes=true` runs all twelve, and all pass.
- [ ] AC3 `upgrade-checks.yml` runs the spikes on JDK 21 and 25: weekly, by hand, and on a pull request that changes the root `pom.xml` or the workflow itself. It has read-only permissions and uses no secret.
- [ ] AC4 The release build runs the eight. A failure there fails the release.
- [ ] AC5 The weekly run also runs `load-test/run.sh --build-only`.
- [ ] AC6 `CONTRIBUTING.md` says in three lines at most when the spikes run and how to run them. The wrong sentence in `package-info.java` is corrected.
- [ ] AC7 In a scratch copy, a changed `hazelcast.version` fails `Q02` in the plain build. If the other version is not available offline, change the literal in `Q02` instead and say so.
- [ ] AC8 `.github/scripts/check-action-refs.sh` and `./mvnw -B verify` pass.

## Checks
- `spikes` test — AC2
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=*SpikeTest -Ddataprism.spikes=true -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 51  max-skipped: 0
- `plain` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=*SpikeTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 12  max-skipped: 40
- `workflows` read — AC3, AC4, AC5, AC6, AC7
  how: the triggers, the paths filter, the permissions and the property are in the diff; the Outcome has the failing test of AC7.
- `action-refs` command — AC8
  run: `.github/scripts/check-action-refs.sh`
- `verify` command — AC8
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- A required check for the new workflow, and any change to `ci-gate`.
- Making the spikes faster, or deleting one.
- `publish-central.yml`: 347 owns it. If the release run there also builds the tests, say so in the Outcome.

## Outcome

Landed on 2026-12-26 as merge `8ed9b83e`, verified at `6c5f71e8`. The eight spikes Q03, Q04, Q06, Q08, Q09, Q10, Q11 and Q13 now need `-Ddataprism.spikes=true`, which the new `upgrade-checks.yml` and `release.yml` set. A plain run of the spike classes is 12 passed and 39 skipped; with the property it is 51 passed.

**Verification.** A full `verify` at `6c5f71e8` in four parts: 6,596 tests, 0 failed, 42 skipped, of which 39 are the eight spike classes. The code review was clean in the first round.

**Evidence** (AC7). In a scratch copy with `hazelcast.version` 5.5.0, `Q02LogLineSpikeTest.aLogLineCarriesTheAddressThenTheClusterNameThenTheVersionEachInBrackets` fails in the plain build.

**Limits.**

- `upgrade-checks.yml` has not run on GitHub yet. The pull request that records this is its first run, for the spikes only. The weekly load-test job has not run anywhere.
- `publish-central.yml` also builds the tests, without the property, so it skips the eight; 347 owns that file. Its publish job needs the GitHub release that `release.yml` creates, so a spike failure there still blocks a publish.
- f-4rmk (P3): `CONTRIBUTING.md:76` and the header of `upgrade-checks.yml` overstate why the checks run; they also run weekly.
- f-nykj: a pull request that edits only a spike class or its helpers compiles the eight and runs none of them.
