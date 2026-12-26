# 377 — Give the server container enough time to finish its running calls when it stops

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- compose.yaml
- docker/multi-instance/kubernetes.yaml
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/MultiInstanceManifestTest.java

## Goal
A stopping server refuses new calls and lets the running ones finish (362). `docker stop` kills the container after 10 seconds, and a running call can need longer, so it can be cut off, and its audit event with it. Give the server 45 seconds in the shipped Compose and Kubernetes files.

## Context
Line numbers are at 9677afd4.
- The server waits up to `spring.lifecycle.timeout-per-shutdown-phase`, 30 seconds by default, for running calls. The Kubernetes default grace period is also 30 seconds, which leaves nothing for the rest of the stop. 45 seconds covers both.
- An idle server still stops at once, so a longer limit costs nothing in normal use.
- `server` is in `compose.yaml:97`. `docker/multi-instance/compose.yaml` takes `server-a` and `server-b` from it with `extends`, so it needs no change of its own.
- The `Deployment` is in `docker/multi-instance/kubernetes.yaml`; the setting goes beside `automountServiceAccountToken`.
- `MultiInstanceManifestTest` already parses the manifest.

## Acceptance
- [ ] AC1 `server` in `compose.yaml` has `stop_grace_period: 45s`. The other services are unchanged.
- [ ] AC2 The pod template in `kubernetes.yaml` has `terminationGracePeriodSeconds: 45`.
- [ ] AC3 A short comment at each says what the time is for, and that it must stay above `spring.lifecycle.timeout-per-shutdown-phase`. When `dataprism.limits.request-timeout` is raised past that timeout, the timeout has to be raised too, and then this value.
- [ ] AC4 A test reads both files and fails when either value is missing or not above 30 seconds.
- [ ] AC5 `docker compose -f docker/multi-instance/compose.yaml config` shows 45 seconds on `server-a` and `server-b`. The command needs dummy values for `DATAPRISM_CLUSTER_KEY_MATERIAL` and `DATAPRISM_NAME_KEY_MATERIAL`. The Outcome gives only the two `stop_grace_period` lines, or says that the check was not run.
- [ ] AC6 `./mvnw -B verify` passes.

## Checks
- `manifests` test — AC1, AC2, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests -am test -Dtest=MultiInstanceManifestTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*MultiInstanceManifestTest.xml`
  min-passing: 7  max-skipped: 0
- `text` read — AC3, AC5
  how: the comments say the two things; the Outcome has the output or the reason.
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `docs/operations.md`: 349 has the sentence.
- The soak and smoke Compose files, and any change to the server's own stop.
- An application that mounts its own `dataPrismMcpServlet` (f-h7vd).

## Outcome

Landed on 2026-12-26 as merge `1dcfbd8b`, verified at `dd871f44`. `server` in `compose.yaml` has `stop_grace_period: 45s` and the Kubernetes pod template has `terminationGracePeriodSeconds: 45`, each with a comment, and `MultiInstanceManifestTest` holds both above 30 seconds.

**Verification.** A full `verify` in four parts: 6,620 tests, 0 failed, 42 skipped. Code review clean.

**AC5.** The merged multi-instance configuration shows, as the implementer reported:

```
server-a: stop_grace_period: 45s
server-b: stop_grace_period: 45s
```
