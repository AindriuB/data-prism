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

## Outcome
Landed 2026-12-28, verified at `11ab9006`. The whole verify ran 6,880 tests with 0 failed and 42 skipped at `de48f76a`; one XML comment changed after it, and the narrow checks passed at the head. One fix round (a comment that gave a wrong reason), then a clean review, and acceptance approved. Spring Boot is 4.1.4, which brings Spring Security 7.1.4, Framework 7.0.12, Jackson 3.1.9 and Tomcat 11.0.30.

AC1: on 2026-12-28 no reviewed advisory, including GHSA-qrf8-rpgm-gx6r and GHSA-jvvm-h938-83p5, matched any coordinate in the runtime trees of the 13 published modules and the server. No coordinate left the tree, and no old version of a changed coordinate had an advisory other than the two named below the table. The trees of `557ca3eb` were compared with the branch.

| Group | Artifacts | Version | Was |
|---|---|---|---|
| ch.qos.logback | logback-classic, logback-core | 1.5.38 | same |
| com.ethlo.time | itu | 1.14.0 | same |
| com.fasterxml.jackson.core | jackson-annotations | 2.21 | same |
| com.fasterxml | classmate | 1.7.3 | same |
| com.hazelcast | hazelcast | 5.7.0 | same |
| com.networknt | json-schema-validator | 3.0.6 | same |
| com.nimbusds | nimbus-jose-jwt | 10.10 | same |
| commons-logging | commons-logging | 1.3.6 | same |
| io.micrometer | micrometer-commons, micrometer-core, micrometer-jakarta9, micrometer-observation | 1.17.4 | 1.17.1 |
| io.modelcontextprotocol.sdk | mcp-core, mcp-json-jackson3 | 2.1.0 | same |
| io.projectreactor | reactor-core | 3.8.10 | 3.8.7 |
| jakarta.annotation | jakarta.annotation-api | 3.0.0 | same |
| jakarta.validation | jakarta.validation-api | 3.1.1 | same |
| org.apache.logging.log4j | log4j-api, log4j-to-slf4j | 2.25.6 | 2.25.5 |
| org.apache.tomcat.embed | tomcat-embed-core, tomcat-embed-el, tomcat-embed-websocket | 11.0.30 | 11.0.29 |
| org.hdrhistogram | HdrHistogram | 2.2.2 | same |
| org.hibernate.validator | hibernate-validator | 9.1.6.Final | 9.1.3.Final |
| org.jboss.logging | jboss-logging | 3.6.3.Final | same |
| org.jspecify | jspecify | 1.0.1 | same |
| org.reactivestreams | reactive-streams | 1.0.4 | same |
| org.slf4j | jul-to-slf4j, slf4j-api | 2.0.20 | 2.0.18 |
| org.snakeyaml | snakeyaml-engine | 3.0.1 | same |
| org.springframework.boot | spring-boot, spring-boot-actuator, spring-boot-actuator-autoconfigure, spring-boot-autoconfigure, spring-boot-health, spring-boot-http-converter, spring-boot-jackson, spring-boot-micrometer-metrics, spring-boot-micrometer-observation, spring-boot-security, spring-boot-security-oauth2-resource-server, spring-boot-servlet, spring-boot-starter, spring-boot-starter-actuator, spring-boot-starter-jackson, spring-boot-starter-logging, spring-boot-starter-micrometer-metrics, spring-boot-starter-oauth2-resource-server, spring-boot-starter-security, spring-boot-starter-tomcat, spring-boot-starter-tomcat-runtime, spring-boot-starter-validation, spring-boot-starter-webmvc, spring-boot-tomcat, spring-boot-validation, spring-boot-web-server, spring-boot-webmvc | 4.1.4 | 4.1.1 |
| org.springframework.security | spring-security-config, spring-security-core, spring-security-crypto, spring-security-oauth2-core, spring-security-oauth2-jose, spring-security-oauth2-resource-server, spring-security-web | 7.1.4 | 7.1.1 |
| org.springframework | spring-aop, spring-beans, spring-context, spring-core, spring-expression, spring-web, spring-webmvc | 7.0.12 | 7.0.9 |
| org.yaml | snakeyaml | 2.6 | same |
| tools.jackson.core | jackson-core, jackson-databind | 3.1.9 | 3.1.8 |
| tools.jackson.dataformat | jackson-dataformat-yaml | 3.1.9 | 3.1.8 |

The only advisories on an old version were GHSA-qrf8-rpgm-gx6r (critical) on `spring-boot-security` 4.1.1 and GHSA-jvvm-h938-83p5 (medium) on `spring-security-web` 7.1.1.

AC2: the Jackson and Tomcat overrides are gone. Two overrides stay:

| Override | Ours | Boot 4.1.4 | Why it is needed |
|---|---|---|---|
| com.hazelcast:hazelcast | 5.7.0 | 5.5.0 | We ship and test 5.7.0; without the entry Boot's BOM takes it back. |
| com.nimbusds:nimbus-jose-jwt | 10.10 | not managed; spring-security-oauth2-jose 7.1.4 brings 10.9.1 | The server and the quickstart issuer resolve one version (D-139-C). |

AC3: the server class runs 12 tests (one more) and the starter class 58 (four more). In a scratch copy, an `exactPath` that ignores a trailing slash failed the default-chain rows 16 to 19 of `McpSecurityAutoConfigurationTest` and `ServerSecurityBoundaryTest.healthAndActuatorPathsWithATrailingSlashAreNotPublic` (at `/health/`, the only public path of the server chain).

AC4: the consumer snippet of `docs/extending.md` in its 4.1.4 form was not built, and the file says so. AC5: no golden or freeze file is in the diff. AC6: online and offline package and `load-test/run.sh --build-only` passed. `load-test` keeps its own Jackson 3.1.8 pin, which is 390's.

Follow-up f-czbq (NOTE): `docs/extending.md:896` compiles a 0.8.0 adapter against a newer `spring-web` than the 0.8.0 server runs, and does not say so.
