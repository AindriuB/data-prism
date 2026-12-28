# 390 — Bring the dependencies up to date for the release candidate

**Repo:** .
**Release:** 0.9.0
**Depends on:** 387, 388, 398
**Owns:**
- pom.xml *(versions only)*
- load-test/pom.xml *(versions only)*
- .github/workflows/*.yml *(action versions only)*
- docs-site/requirements.txt
- docs-site/hooks/check_site.py *(the version comment and allowlist only)*

## Goal
Four Dependabot pull requests are open: #322 (Maven, 15 updates), #307 (Actions), #276 (docs site) and #247 (load test). Decide each update before the runs of 392, so that what is measured is what ships.

## Context
Line numbers are at 1ca392c2.
- #322 is red on both build legs (2026-12-27). It mixes patches (Tomcat 11.0.30, nimbus-jose-jwt 10.11.1) with minor steps: Spring Boot 4.1.1 to 4.2.1, the MCP SDK 2.1.0 to 2.2.1 and Jackson 3.1.8 to 3.3.1.
- 401 took Spring Boot 4.1.4 forward for GHSA-qrf8-rpgm-gx6r (2026-12-28), and with it removes the Jackson and Tomcat overrides that 4.1.4 overtakes. Read those versions from `main`, not from this brief.
- The code leans on SDK behaviour that a minor step can change: the inbound parsing guard (237-4), stdio handling and the served schemas. `pom.xml` explains the Jackson override and the Tomcat floor. The Tomcat comment is out of date (`:84-88` says 11.0.25).
- `upgrade-checks.yml` has the Hazelcast spikes for an upgrade.
- 320 is the pattern for the advisory check: the resolved runtime tree, coordinate by coordinate.
- #276 needs the "Material 9.7.7" comment in `pages.yml` and `check_site.py` changed with it.

## OD-390-1 (decided, coordinator, 2026-12-27): which updates to take
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
Take the patches, and any update that closes an advisory. Leave the minor steps of Spring Boot, the MCP SDK, Jackson and Hazelcast for a task of their own after 0.9.0, unless an advisory or the end of support of the present line forces one. A new framework line days before a release candidate is the larger risk.

## Acceptance
- [ ] AC1 The Outcome has one row for each update of the four pull requests: taken, or left with the reason.
- [ ] AC2 It gives the end of support of the Spring Boot, MCP SDK, Jackson and Hazelcast lines in use, each with its source and the date it was read.
- [ ] AC3 No advisory matches the resolved runtime tree of the ten published modules and the server, or the owner has accepted it by name.
- [ ] AC4 No golden, characterisation or freeze file changes.
- [ ] AC5 `./mvnw -B verify` passes with `-Ddataprism.spikes=true`, and so do the docs build and `load-test/run.sh --build-only`.
- [ ] AC6 The comments beside changed versions are true.

## Checks
- `verify` command — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify -Ddataprism.spikes=true`
- `read` read — AC1, AC2, AC3, AC4, AC6
  how: the diff and the Outcome.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Closing or commenting on the Dependabot pull requests, which needs the owner's yes.
