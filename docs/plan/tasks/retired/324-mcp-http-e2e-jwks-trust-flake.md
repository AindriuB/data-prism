# 324 — Give the integration tests' JWKS clients their own trust store, not the JVM's

**Repo:** `.`
**Release:** 0.9.0 (test-only; fixes the `known-flakes.md` row `McpHttpEndToEndTest`, filed 2026-12-18)
**Base branch:** `origin/main` once record PR #295 (`record/276-mcp-security-chain`) has merged, because that PR adds the `known-flakes.md` row this task closes
**Depends on:** none (276 merged at 60ff0fea)
**Wave:** 18, beside 278 (Owns are disjoint: 278 touches no path under `data-prism-integration-tests` and does not touch `known-flakes.md`)
**Owns:**
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/McpHttpEndToEndTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/PiiLogScanTest.java *(the `LinkHttpRun` trust and decoder set-up only)*
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/JwksTestServer.java *(new, only if both classes share it)*
- data-prism-integration-tests/src/main/java/io/github/aindriub/dataprism/example/http/SecurityConfig.java *(only if the decoder needs a hook there; the `filterChain` and `jwtCallerContextExtractor` beans stay as they are)*
- data-prism-integration-tests/pom.xml *(the comment at :105-108 only; the `link-scans` execution stays)*
- docs/plan/known-flakes.md *(the `McpHttpEndToEndTest` row's status cell only)*

## Goal
`McpHttpEndToEndTest` errors in CI now and then. 6 of its 8 tests fail with "Client failed to initialize" because the JWKS fetch over https to 127.0.0.1 fails PKIX validation (runs 50199345943 `build (21)` and 50266394949 `build (25)`; both passed on rerun). The suspected cause is that the test points the JVM-wide `javax.net.ssl.trustStore*` properties at its own certificate, which does nothing once an earlier test in the same JVM has built the default `SSLContext`. Give each JWKS client in the module a trust store of its own, so the result no longer depends on test order.

## Context
- McpHttpEndToEndTest.java:97-173 builds a throwaway PKCS12 key store and trust store with `keytool`, serves `/jwks` over `HttpsServer`, sets the three properties at :115-120 and restores them at :179-181. The app is `ResourceServerApplication`, and the JWKS URL is passed as `--spring.security.oauth2.resourceserver.jwt.jwk-set-uri`.
- PiiLogScanTest.java:1459-1541 (`LinkHttpRun.drive`) does the same at :1472-1477 and :1538-1540. `AuditFilePiiScanTest` and `AuditFieldDispositionTest` reuse `LinkHttpRun` unchanged. The grep in AC2 covers the whole module, so this copy is in scope too.
- pom.xml:105-141: the three link scans run in their own forks because of this hazard. After the fix the comment no longer gives the right reason. The forks stay: they also set TRACE loggers (:133-138).
- SecurityConfig.java:52-56: `jwtDecoder` is `@ConditionalOnMissingBean` and calls `JwtDecoderSupport.buildJwtDecoder(properties)`. That method (`data-prism-spring-boot-autoconfigure/.../jwt/JwtDecoderSupport.java:87-103`) takes no `RestOperations`, and it is outside this task's Owns.
- The precedent: AuditSinkFailureAbortsResponseTest.java:70-80 and :150-165 supply a `JwtDecoder` singleton from an initializer, over `SecurityConfig`'s back-off, and build an explicit `SSLContext` instead of the default.
- Shape (decided at filing; low stakes). The test registers a `JwtDecoder` built with `NimbusJwtDecoder.withJwkSetUri(<test JWKS URL>).restOperations(<RestTemplate over an SSLContext loaded from the test's PKCS12 trust store>)`. It gets the same validators as `JwtDecoderSupport.java:98-101`: timestamp, issuer `data-prism-example` and audience `data-prism-mcp`. The JWKS fetch stays real https. An in-process public key is not acceptable, because proving the JWKS path is this test's purpose. Registering the decoder through `SecurityConfig` instead is allowed if the Outcome says why.
- Back-off (276 AC, "`data-prism-integration-tests` passes unmodified"): the application's own `SecurityConfig.filterChain` and `ExampleIntegrationsConfiguration.privacyMetrics` (`MicrometerPrivacyMetrics`) must still be the beans in use, and the starter's `dataPrismCatchAllSecurityChain` must be absent. The starter's `dataPrismMcpSecurityChain` is present beside `filterChain` by 276's design: it never backs off (`PrivacyExtensionPoints.java:152-154`, PRIVACY_CRITICAL). Amended by the owner, 2026-12-18 (finding f-5kjt).
- Confirm the cause first with `systematic-debugging`. On the unchanged code, call `SSLContext.getDefault()` before `McpHttpEndToEndTest`'s `@BeforeAll` and watch its tests fail with PKIX. The Outcome records the command, the failure and the count. If that does not reproduce the failure, stop and report before you change anything. Do not assume 276 is the trigger.
- docs/plan/known-flakes.md: the `McpHttpEndToEndTest` row, status `open`, added by PR #295.

## Acceptance
- [ ] AC1 `McpHttpEndToEndTest`'s `@BeforeAll`, and `LinkHttpRun.drive`, each call `SSLContext.getDefault()` before they create any trust material or start the application, with no `javax.net.ssl.*` property set. All 8 `McpHttpEndToEndTest` tests and all 29 `PiiLogScanTest` tests pass.
- [ ] AC2 No file under `data-prism-integration-tests` sets, reads or restores a `javax.net.ssl.*` system property, either in Java or as a Surefire or `argLine` property.
- [ ] AC3 In `McpHttpEndToEndTest`'s context, the `SecurityFilterChain` beans are exactly `SecurityConfig`'s `filterChain` and the starter's `dataPrismMcpSecurityChain`. The `PrivacyMetrics` bean is a `MicrometerPrivacyMetrics`. There is no bean named `dataPrismCatchAllSecurityChain`. A new test asserts this.
- [ ] AC4 The JWKS key is fetched over https from the test's server, with trust loaded from the test's PKCS12 file. The decoder validates timestamp, issuer and audience as `JwtDecoderSupport.buildJwtDecoder` does.
- [ ] AC5 `./mvnw -B verify` passes from the repository root.
- [ ] AC6 The `known-flakes.md` row `McpHttpEndToEndTest` has status `fixed`. The cell names task 324, the cause as confirmed under Context, and the change. No other row changes.
- [ ] AC7 The Outcome records the reproduction from Context: the command, the PKIX failure and how many tests failed.

## Checks
- `mcp-e2e` test — AC1, AC3
  run: `./mvnw -B -pl data-prism-integration-tests -am verify`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*McpHttpEndToEndTest.xml`
  min-passing: 9  max-skipped: 0
- `link-scan` test — AC1
  run: `./mvnw -B -pl data-prism-integration-tests -am verify`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*PiiLogScanTest.xml`
  min-passing: 29  max-skipped: 0
- `no-jvm-trust-props` command — AC2
  run: `! rg -n 'System\.(set|get|clear)Property\(\s*"javax\.net\.ssl|restore\w*\(\s*"javax\.net\.ssl|-Djavax\.net\.ssl|<javax\.net\.ssl' data-prism-integration-tests`
- `full-verify` command — AC5
  run: `./mvnw -B verify`
- `jwks-decoder` read — AC4
  how: the decoder in the diff uses `restOperations(...)` over an `SSLContext` initialised from the test's trust store, keeps the https `/jwks` server, and sets `JwtTimestampValidator`, `JwtIssuerValidator` and an audience check. No in-process key is used.
- `flake-row` read — AC6
  how: the `known-flakes.md` diff changes only the `McpHttpEndToEndTest` row's status cell, to `fixed` with 324, the cause and the change.
- `repro-recorded` read — AC7
  how: this brief's Outcome names the command, the PKIX error and the failing count from the unchanged code.

## Out of scope
- Removing or merging the `link-scans` Surefire execution, or making the module robust under `-Dtest=` (`PLAN.md`, "Integration tests" follow-up).
- `JwtDecoderSupport` or anything else in `data-prism-spring-boot-autoconfigure`, including adding a `RestOperations` overload.
- The other tests that already build an explicit `SSLContext` (`AuditSinkFailureAbortsResponseTest`, `HttpParseErrorLeakTest`, `ConfiguredJsonNestedHttpTest` and others), and their comments.
- Other `known-flakes.md` rows, including the open `HttpParseErrorLeakTest` rows that 322 covers.
- `PLAN.md` and `HISTORY.md`: the scribe adds the PLAN line after #295 merges.

## Outcome (2026-12-18)
The reproduction ran on unchanged code with `SSLContext.getDefault()` added at the start of `@BeforeAll`: `./mvnw -B -q -pl data-prism-integration-tests -am verify -Dtest=McpHttpEndToEndTest -Dsurefire.failIfNoSpecifiedTests=false -DfailIfNoTests=false`. The JWKS fetch failed with `SSLHandshakeException: PKIX path building failed`, and surefire reported tests=8, errors=6. The cause is confirmed: the `javax.net.ssl.trustStore*` properties have no effect once the default `SSLContext` exists.

The JWKS clients in `McpHttpEndToEndTest` and `PiiLogScanTest`'s `LinkHttpRun` now use an `SSLContext` built from the test's own PKCS12 trust store (`JwksTestServer`), and no file in the module touches `javax.net.ssl.*` properties. After the change `McpHttpEndToEndTest` passes 9 of 9 and `PiiLogScanTest` 29 of 29 in the forked executions. The full `./mvnw -B verify` passed (its first run hit the known `HttpParseErrorLeakTest.paramsAbsentOrNull` flake at :274; the rerun was green). The `known-flakes.md` row is `fixed`.

Landed as merge `d03fae4b`, verified at `ba053952`. AC3 was amended by the owner (finding f-5kjt): the starter's MCP chain is present by design, so the test asserts that. The first branch commit subject, "PARTIAL: AC3 assertion deviates, full verify not run" (finding f-90jx), is stale: AC3 was amended and the full verify passed.

Follow-ups, none scheduled: f-j1ap, f-nmbh, f-cbbt (see `PLAN.md`).
