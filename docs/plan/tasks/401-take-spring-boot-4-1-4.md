# 401 — Take Spring Boot 4.1.4

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- pom.xml *(`spring-boot.version`, the overrides of versions that Boot manages, and their comments)*
- load-test/pom.xml *(`spring-boot.version` only)*
- docs/extending.md *("The pom shape" only)*
- CHANGELOG.md *(`[Unreleased]`, Security only)*
- data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ServerSecurityBoundaryTest.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/McpSecurityAutoConfigurationTest.java

## Goal
The scheduled supply-chain run on `main` failed on 2026-12-28 (run 52230771380) on a critical advisory in `spring-boot-security` 4.1.1. Move Spring Boot from 4.1.1 to 4.1.4, the newest patch of the 4.1 line, and settle the overrides that 4.1.4 overtakes.

## Context
Line numbers are at 557ca3eb.
- GHSA-qrf8-rpgm-gx6r (CVE-2026-59414, 9.1): `EndpointRequest` and `PathRequest` may miss a path with a trailing slash. `spring-boot-security` 4.1.0 to 4.1.2, fixed in 4.1.3. GHSA-jvvm-h938-83p5 (`ELRequestMatcher`, a warning): `spring-security-web` 7.1.0 to 7.1.2, fixed in 7.1.3. No Java, YAML or docs file here uses the three classes: both our chains compare exact paths.
- Read from the published POMs, 2026-12-28. Boot 4.1.4 manages Spring Security 7.1.4, Framework 7.0.12, **Jackson 3.1.9 and Tomcat 11.0.30**. Our overrides (3.1.8 and 11.0.29) would lower both, and their comments say to remove them at 3.1.7 and 11.0.25. It still manages Hazelcast 5.5.0 (ours: 5.7.0), and Spring Security 7.1.4 still brings nimbus-jose-jwt 10.9.1 (ours: 10.10).
- `docs/extending.md:855-962` tells consumers to import Jackson 3.1.8 and to manage Tomcat 11.0.29. Its record of past builds (from "What has been checked") stays as it is, and so do `server.json:101`, `docs/migration-0.7.md` and the released changelog sections: they say what was true then.
- `McpSecurityAutoConfigurationTest` holds `/mcp/` as 401, but no health or actuator path with a trailing slash. `ServerSecurityBoundaryTest` holds none. 352 changes one other line in each file.

## OD-401-1: take the patch now
Decided, orchestrator, 2026-12-28; the owner may still change it. A critical advisory that reddens the weekly scan should not wait for the end of 0.9, where 390 would take it. Whether 0.8.1 is released for it is the owner's open question and not part of this task.

## Acceptance
- [ ] AC1 Neither advisory matches a coordinate in the resolved runtime tree of any published module or the server. The Outcome lists each coordinate with its version, as retired task 320 did, and names any other advisory on a coordinate whose version changed.
- [ ] AC2 The Jackson and Tomcat overrides are gone, with their properties and comments, and the tree resolves both at what Boot 4.1.4 manages or higher. The Outcome has one row for each override that stays: why it is needed, our version and Boot's. None is lower than Boot's, and each comment is true.
- [ ] AC3 With no token, GET on `/health/`, `/actuator/health/`, `/actuator/health/liveness/` and `/actuator/health/readiness/` answers 401, in the server and in the starter's own chain. In a scratch copy, an `exactPath` that ignores a trailing slash fails a named test of each.
- [ ] AC4 `docs/extending.md` shows 4.1.4 without the two overrides, says that an application on an older Boot BOM must raise it, and does not claim that 0.8.0 was built with 4.1.4 or that the new form was built if it was not. The changelog names both advisories and no longer says that Tomcat is managed at 11.0.29.
- [ ] AC5 No golden, characterisation or freeze file changes. If one would, stop and report.
- [ ] AC6 `./mvnw -B verify` and `load-test/run.sh --build-only` pass.

## Checks
- `server-paths` test — AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-server -am test -Dtest=ServerSecurityBoundaryTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-server/target/surefire-reports/TEST-*ServerSecurityBoundaryTest.xml`
  min-passing: one more than on `main` when the task starts  max-skipped: 0
- `starter-paths` test — AC3
  run: the same with `-pl data-prism-spring-boot-autoconfigure` and `-Dtest=McpSecurityAutoConfigurationTest`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*McpSecurityAutoConfigurationTest.xml`
  min-passing: four more than on `main` when the task starts  max-skipped: 0
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`, then the same limit on `load-test/run.sh --build-only`
- `read` read — AC1, AC2, AC4, AC5
  how: the diff and the Outcome.

## Running tests
- Resolve the new versions online once, before any offline run: the capped script without `-o`, with `-B -DskipTests package`, and `load-test/run.sh --build-only` under the same kind of limit. Never `install`. One Maven process at a time, always with a hard memory limit.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain. Mutations run in a scratch copy.

## Out of scope
- Every other update of the Dependabot group, and load-test's own Jackson and its moderate `reactor-core` advisories: 390. Spring Boot 4.2: OD-390-1.
- A 0.8.1 release, and closing or commenting on a Dependabot pull request.
