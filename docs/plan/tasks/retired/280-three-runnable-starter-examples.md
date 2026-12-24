# 280 — Add three small runnable starter examples, built and tested in the reactor

**Repo:** `.`
**Release:** 0.9.0
**Base branch:** `origin/main` once 276, 277, 278, 279, 331, 332 and 334 have merged
**Depends on:** 279 (each example's refusal test shows the new refusal text), 331, 332 and 334 (they refuse source names, YAML and JSON paths that start today, so the examples are built against the final rules), 278 (`@DataPrismSource`, both routes), 277 (configured JSON sources in an embedded application; OD-277-1 decides the examples' dependencies), 276 (auto-configured chain, extractor and metrics, so the examples declare no such beans), 275 (the path grammar the YAML example uses), 273 (the defaults and derived settings the examples rely on). If the module-merge brief (PLAN.md:62) is filed, this task depends on it: both edit the root `pom.xml` and `data-prism-architecture/pom.xml`.
**Wave:** 20 (moved from 19 on 2026-10-24, with 276 and 278; 0.9 starter onboarding; filed 2026-10-23 from `docs/plan/specs/2026-10-23-starter-onboarding.md`)
**Decisions:** three apps, built and tested in CI on every PR against the reactor and never published, are owner decisions already made in the spec, section 4 (owner choice "a"). Reactor modules with `skipPublishing`, the directory names and the package root are decided at filing (below).
**Owns:**
- examples/starter-yaml/** *(new)*
- examples/starter-record/** *(new)*
- examples/starter-http-interface/** *(new)*
- pom.xml *(the `<modules>` list, three insertions only)*
- data-prism-architecture/pom.xml *(three test-scoped dependency insertions only)*
- data-prism-spring-boot-starter/pom.xml *(one dependency insertion only: OD-280-1)*
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ModuleGraph.java *(the module-path-to-artifact-id mapping only, if a module path under `examples/` needs one)*
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ArchitectureCoverageTest.java *(the module-path-to-artifact-id mapping only, if a module path under `examples/` needs one)*
- .github/workflows/publish-central.yml *(the comment at about :199-202 that counts the non-deployable modules, only)*

## Goal
Give a developer three tiny applications to copy, each one protected endpoint and nothing else: one that describes its API in YAML only, one with a `@DataPrismSource` record, and one with a `@DataPrismSource` Spring HTTP interface. Each runs from its own directory, depends only on the starter, and has a test that the normal reactor build (`./mvnw -B verify`, as `build.yml` runs it on every PR) executes. None is ever published to Central.

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, section 4 ("`examples/`") and section 5 (the Central file-count limit: examples are never published).
- Decided at filing (low stakes):
  - Each example is a reactor module listed in the root `pom.xml`, with the root as parent. It sets `maven.deploy.skip`, `skipPublishing`, `maven.source.skip`, `maven.javadoc.skip` and `gpg.skip` to `true`, as `data-prism-quickstart-fixtures/pom.xml:23-31` does.
  - Directories `examples/starter-yaml`, `examples/starter-record` and `examples/starter-http-interface`. Artifact ids `data-prism-example-starter-yaml`, `data-prism-example-starter-record` and `data-prism-example-starter-http-interface`.
  - Packages under `io.github.aindriub.dataprism.example..`, which `ArchitectureTest` (:469, :521-564) already treats as application code that nothing may depend on.
- `ArchitectureCoverageTest` and `ModuleGraph.declaredModules` (`ModuleGraph.java:57-65`) require every module with main code to be a dependency of `data-prism-architecture`. They compare module entries with artifact ids, so a module path under `examples/` needs a mapping. This is a shared exhaustiveness guard; extend it, do not exclude the examples from it.
- `.github/workflows/build.yml:35` runs `./mvnw -B verify` over the whole reactor, so no workflow change is needed for CI.
- OD-280-1 (owner decision, 2026-12-24, option (a)): `data-prism-spring-boot-starter` gains `org.springframework.boot:spring-boot-starter-micrometer-metrics` as a compile dependency, version from the Boot BOM, with a short comment. Without it a starter-only application refuses to start with `MISSING_METRICS_SINK`. It brings a `MeterRegistry` and not Actuator. No example adds a metrics dependency or a metrics bean. No refusal, default or validation rule changes.
- The two Java examples (`starter-record`, `starter-http-interface`) run `data-prism-processor` through `annotationProcessorPaths`, as `docs/extending.md` tells every adopter to do and `data-prism-integration-tests/pom.xml` does (decided 2026-12-24 in review, f-jz09). It is a build-time path entry, not a dependency. Their README build commands name `data-prism-processor` in `-pl`. `starter-yaml` has no annotated record and does not need it.
- What each example shows (one source and one endpoint each; invented neutral domain such as library loans; no owner domain; repository rule 3):
  - `starter-yaml`: a `json-sources:` file using 275's path grammar with one nested object and one array, plus `application.yaml`. No Java beyond the `@SpringBootApplication` class.
  - `starter-record`: one `@LlmExposedModel` record with `@DataPrismSource(name, path)`.
  - `starter-http-interface`: one interface with `@DataPrismSource` and a `@PostExchange` lookup.
  - Each `application.yaml` sets only the still-required settings (spec section 1) plus the source's base URL and timeout. It sets no defaulted property, and it marks every setting `# required` or `# optional` in a comment.
- Each example's test starts the application against an in-test upstream HTTP server and an in-test JWT issuer (JWKS over loopback, as the existing local fixtures allow). It calls `get_entity_context` over the real MCP HTTP transport, and asserts that the response is scrubbed and that no raw upstream value appears in the response or the captured log. The test may not replace any Data Prism bean: the point is that the auto-configuration does the work.
- Key material (found in the external review of PR #162): the HMAC key and the JWT signing key the examples' tests use are generated at test start (`SecureRandom`, and an in-memory RSA or EC key pair). They are handed to the application through the environment-variable reference or a temporary directory that the test deletes. No key, keystore, PEM or JWK is committed. 282's template shows key references only, never key material.
- 282 writes the getting-started guide around `starter-yaml`, and 283 generates the public template repository from it. Keep it free of anything that only works inside the reactor, apart from the parent pom.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Do not run `mvn install`.
- From the 2026-10-27 re-plan of 210 (owner decision 2; the client-allowlist part reverses the 2026-10-24 decision): from 0.8 a context with the starter refuses to start unless case authorisation and the client allowlist are each decided. That means a `CaseAuthorizer` bean or `dataprism.security-policy.case-authorisation: token-trusted` (else `MISSING_CASE_AUTHORIZER`), and a `ClientAllowlist` bean, `dataprism.security-policy.allowed-clients`, or `dataprism.security-policy.client-allowlist: unrestricted` (else `MISSING_CLIENT_ALLOWLIST`). Each of the three examples decides both, with a comment that a real deployment supplies a `CaseAuthorizer` and a list of clients; an example may use the explicit opt-outs.

## Acceptance
- [ ] Each example has `README.md` (run it, what it shows, which settings are required), `pom.xml`, `application.yaml`, the main class, the source declaration and one test class. The main code of each is under 60 lines, excluding comments.
- [ ] Each example's test passes in `./mvnw -B verify` from the repository root. Each also asserts one startup refusal: with the HMAC key reference removed, the refusal text names `dataprism.privacy.hmac-key.key-id`, an example and the docs URL (279).
- [ ] The starter depends on `spring-boot-starter-micrometer-metrics` (OD-280-1), and `dependency:tree` of `examples/starter-yaml` shows it through the starter and shows no `spring-boot-starter-actuator` or `spring-boot-actuator*`.
- [ ] No example declares a `SecurityFilterChain`, `JwtDecoder`, `McpTransportContextExtractor`, `PrivacyMetrics`, `IdentityResolver` or `DataSourceAdapter` bean. A grep in the Outcome shows this.
- [ ] `./mvnw -B -Prelease -DskipTests -Dgpg.skip package` stages no example artifact. The Outcome shows the staged artifact list, and the published count is unchanged from before this task.
- [ ] `ArchitectureCoverageTest` and `ArchitectureTest` pass with the three modules included in the imported graph.
- [ ] Each example's dependencies are the starter (plus the connector only if OD-277-1 is (b)) and test-scoped test libraries. `./mvnw -B -pl examples/starter-yaml dependency:tree` in the Outcome shows this.
- [ ] No key material is committed. One shared `KeyMaterialNotCommittedTest`, in `examples/starter-yaml`'s tests only (not copied into the other two), takes its scan root as a parameter: the system property `keymaterial.scan.root`, defaulting to the repository's `examples/` directory. It walks that root and asserts that it scanned more than zero files, so an empty or wrong root fails rather than passing. It fails on any file with a `.pem`, `.key`, `.p12`, `.jks` or `.jwk` extension, or whose content matches `-----BEGIN` or a JWK `"d":` private member. That scope covers `examples/starter-application-template.yaml` once 282 adds it. The test is shown to fail once with a planted PEM header in a recorded run.
- [ ] `./mvnw -B verify` passes.

## Out of scope
- The getting-started guide and the `application.yaml` template (282).
- The public template repository (283).
- Publishing any example, and any GitHub workflow beyond the one comment.
- A Docker image or Compose file for the examples.
- Public-API catalogues. The owner wants them later as separate repositories; this is recorded in PLAN.md "Someday".

## Outcome
Verified at `39e148b5e0eb3fcd783522cece77186fcbe04157` and merged into the record branch as `8357210a` on 2026-12-24. The pull request merges into `main` once CI and the external review pass (owner: "Merge if green on 280").

The repository has three reactor modules under `examples/` (`starter-yaml`, `starter-record`, `starter-http-interface`), each with one protected endpoint, a README and a test that starts the application against an in-test upstream and token issuer. None is published.

**The starter changed (OD-280-1).** The first build (`24e0454d`) failed all example tests with `MISSING_METRICS_SINK`, because the starter brought no Micrometer. `data-prism-spring-boot-starter/pom.xml:59-63` now depends on `spring-boot-starter-micrometer-metrics`, so every application on the starter gets a Micrometer registry and no Actuator.

**Each example supplies a key resolver.** The starter ships no `HmacKeyReferenceResolver`, so each application class declares one that reads an environment variable, `DATAPRISM_EXAMPLE_HMAC_KEY`.

**Checks.** At `39e148b5` the full verify, run in four parts, passed: 6,596 tests, 0 failed, 3 skipped (one soak not enabled, two needing a case-sensitive filesystem). The last full code review is clean and the acceptance check approved all nine criteria. There were two fix rounds.

**Evidence the criteria ask for.**
- Beans: a search of `examples/**/*.java` for `SecurityFilterChain`, `JwtDecoder`, `McpTransportContextExtractor`, `PrivacyMetrics`, `IdentityResolver` and `DataSourceAdapter` finds nothing.
- Dependencies: `dependency:tree` of `examples/starter-yaml` showed `data-prism-spring-boot-starter`, with `junit-jupiter` and `assertj` in test scope (`24e0454d`). At `da01838c` it showed `spring-boot-starter-micrometer-metrics:4.1.1` through the starter and no actuator artifact.
- Published artifacts (`24e0454d`): the `data-prism` parent, `annotations`, `processor`, `core`, `pseudonymisation`, `validation`, `security`, `orchestration`, `mcp`, `connectors-rest`, `hazelcast`, `reidentification`, `spring-boot-autoconfigure` and `spring-boot-starter`, the same as on `main`.
- `KeyMaterialNotCommittedTest` passes on `examples/`, fails on a planted PEM header and fails on an empty root.

**Limits of that evidence.** Nothing is staged at `package`, so "no example is staged for publishing" rests on `skipPublishing`, the attached jars (no example has a sources or javadoc jar) and an artifact list identical to `main`'s. The release `package` run was offline, so the SBOM step was not exercised.

**Decided in review, not by the owner.** The two Java examples run `data-prism-processor` (f-jz09), as `docs/extending.md` already tells adopters to.

**For 281.** The starter now brings the metrics starter, so the `MISSING_METRICS_SINK` texts at `docs/configuration.md:189` and `:1481`, the changelog and the migration notes need it.

**Follow-ups**, in `PLAN.md`: f-4e08, f-pex9, f-8n75 and f-fsmm (all P3).
