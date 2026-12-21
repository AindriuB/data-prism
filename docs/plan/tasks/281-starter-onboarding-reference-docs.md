# 281 — Update the reference docs: mandatory versus optional, the path grammar, the 0.9 migration notes and the changelog

**Repo:** `.`
**Release:** 0.9.0
**Base branch:** `origin/main` once 273, 275, 276, 277, 278, 279 and 280 have merged
**Depends on:** 279 (both edit `docs/configuration.md`; 279's startup-refusal anchors are linked from here), 273, 275, 276, 277, 278 and 280 (their Outcomes carry the text this task publishes; 280's says what the examples are and that they are not published), 213 and 261 (0.8: the last editors of `CHANGELOG.md`, `mkdocs.yml` and `docs/migration-0.8.md`)
**Wave:** 21 (moved from 19 on 2026-10-24: after the external review of PR #162 because it cites 280's Outcome, then with 276 and 278; 0.9 starter onboarding; filed 2026-10-23 from `docs/plan/specs/2026-10-23-starter-onboarding.md`)
**Owns:**
- docs/configuration.md *(the group table at about :119-148, the property reference at about :150-225, and the JSON section at about :709-795)*
- docs/migration-0.9.md *(new)*
- docs/architecture.md *(the configured-JSON grammar paragraph at about :105-125, and the breaker mention in the Concurrency paragraph at about :136-137)*
- mkdocs.yml *(`nav` and `llmstxt` insertions for `migration-0.9.md` only)*
- CHANGELOG.md *(`[Unreleased]` only)*
- docs/tools.md *(finding f-n706 only: the `NO_SOURCE_DATA` row, the introduction of "Scrub and validation refusals", and rows for the missing source-refusal codes; and, for the breaker item below, the `CIRCUIT_OPEN` row)*
- docs/extending.md *(breaker item below only: one note where the breaker is first mentioned, at about :41)*
- docs/operations.md *(finding f-n706 only: the `dataprism.privacy.source.withheld` row at about :150)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/ConfigurationMetadataDocumentedTest.java *(only if the split table needs a parser change; the test's rules must not weaken)*

## Goal
Bring the reference documentation into line with what 273 to 279 changed, from their Outcomes, in one pass. Split `docs/configuration.md`'s "Required" into truly mandatory settings (the security decisions with no default) and optional ones (defaulted, derived, or not needed). Replace the JSON grammar section with the restricted JSONPath grammar and the embedded-starter case. Write the 0.9 migration notes and the `[Unreleased]` changelog entries.

## Context
- docs/plan/specs/2026-10-23-starter-onboarding.md, sections 1, 2 and 4 ("split the Required column into true mandatory versus optional").
- The Outcomes of 273 to 279, under the headings that name this task ("For 281", "for 281's migration notes and CHANGELOG"). Each new default, derivation, auto-configured bean, the grammar, the starter's new dependency (OD-277-1), `@DataPrismSource`, the refusal format, and the decided outcomes of OD-273-1, OD-273-2, OD-275-1, OD-276-1 and OD-277-1.
- docs/configuration.md:121-123: "`Required` means required in every protected HTTP deployment unless a row says otherwise". This sentence is the ambiguity to remove. The mandatory set after 273 is exactly: the HMAC key reference, the caller-claim mappings, the security policy, the audit sink, case authorisation (210), the JWT issuer, keys and audience (now given through Spring's properties), and the writer id unless `spring.application.name` is set. `dataprism.identity.resolver` is mandatory only with two or more sources (OD-273-3 (a)). Check this list against the code. If a row disagrees, the code wins and the Outcome says so.
- `ConfigurationMetadataDocumentedTest` parses tables whose first header is `Property` and compares any `Default` column with the metadata. Keep both working. If a new `Mandatory` column needs a parser change, it must not weaken an existing check.
- docs/migration-0.8.md: the page shape to follow. The migration page covers each breaking change with before and after: OD-273-2 (a) if chosen, the JSON grammar under OD-275-1, and the exception-type change of 279.
- The configured-JSON section (`docs/configuration.md:709-722`) says the mode is opted into with `-Dloader.path` and is never part of the base server. Keep that for the server, and add the embedded-starter case as 277 decides.
- docs/conventions.md: British spelling, and plain prose without marketing words.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file.
- From the 2026-10-27 re-plan of 210 (owner decision 2; the client-allowlist part reverses the 2026-10-24 decision): from 0.8 a context with the starter refuses to start unless case authorisation and the client allowlist are each decided. That means a `CaseAuthorizer` bean or `dataprism.security-policy.case-authorisation: token-trusted` (else `MISSING_CASE_AUTHORIZER`), and a `ClientAllowlist` bean, `dataprism.security-policy.allowed-clients`, or `dataprism.security-policy.client-allowlist: unrestricted` (else `MISSING_CLIENT_ALLOWLIST`). The reference docs list both decisions among what a starter application must configure, and point to `docs/configuration.md` for them (210 documents them there).

## Acceptance
- [ ] The group table and the property reference each say, per key, whether it is mandatory (no default; startup refuses without it) or optional, with its default or derivation. A short paragraph above the tables lists the mandatory set in one place.
- [ ] Every mandatory row is checked against the code by a refusal test that already exists: 273's still-required test, whose rows include the JWT issuer, the JWT audience and the writer id. The Outcome maps each row to its test.
- [ ] The JSON section states the restricted JSONPath grammar: what is allowed, what is refused and with which codes, the exactly-one-path coverage rule, `subject-json-path` and chainable fields, and how to use it from the starter and from the server. `docs/architecture.md`'s grammar paragraph matches it.
- [ ] `docs/migration-0.9.md` exists, is in `mkdocs.yml` `nav` and `llmstxt`, and has a before-and-after example for each breaking change, including the retired `MISSING_CLUSTER_TOPOLOGY` and the new rule that cluster settings need an explicit `topology: embedded` (273).
- [ ] The topology reference and the migration page state the cost of the single-node default: replicas with no `dataprism.hazelcast` settings each run alone, so read budgets, link limits and pseudonym state are per replica, not shared. They also name 273's startup WARN for Kubernetes.
- [ ] `CHANGELOG.md` `[Unreleased]` has Added, Changed, Removed (`MISSING_CLUSTER_TOPOLOGY`) and Breaking entries for 273 to 280, including that the examples are not published. Added includes the public `DefaultContextOrchestrator.sourceCount()` (`@since 0.9`, from 273's "Public API added in 0.9"). Changed includes the rules that, with a defaulted resolver, a custom `ContextOrchestrator` refuses startup, and so does a context with no `ContextOrchestrator` at all ("no ContextOrchestrator found (usually: no data source is configured)"), until a resolver or an explicit `pass-through` is configured.
- [ ] `ConfigurationMetadataDocumentedTest` passes. `mkdocs build --strict` passes, if the docs build is part of CI (`pages.yml`); otherwise the Outcome shows a local strict build.
- [ ] Finding f-n706 (from 326) is closed. In `docs/tools.md`, the `NO_SOURCE_DATA` row (about :777) and the "Scrub and validation refusals" introduction (about :783-785) say that, when no source returned a record, the call carries the first scrub refusal's code, else the first validation refusal's, else the first code of a source refused before sending. The code tables there have a row for `SOURCE_PATH_NOT_ALLOWED`, `SOURCE_HEADER_NOT_ALLOWED` and the `call` code 327 adds. The `REFUSED` row at about `:157` also says `SOURCE_PATH_NOT_ALLOWED` covers the record route and configured JSON sources (f-d4xs, from 325). `docs/operations.md`'s `dataprism.privacy.source.withheld` row (about :150) says it also counts a source refused before sending. Each statement is checked against `DefaultContextOrchestrator`.
- [ ] The docs describe the circuit breaker as it ships (owner decision, 2026-12-19: no behaviour change in 0.9.0). The `CIRCUIT_OPEN` row in `docs/tools.md`, the Concurrency paragraph in `docs/architecture.md` and one note in `docs/extending.md` say that every shipped wiring uses `SourceCircuitBreaker.disabled()`, that no property turns a breaker on, and that `CIRCUIT_OPEN` is therefore seen only where an embedder builds `SourceFanOut` with its own breaker. The `docs/extending.md` note also says that such a breaker is shared by all callers and counts timeouts and every upstream error except a 404, so a caller who repeats a subject the source rejects can open it; a refusal before sending (326) does not count. `docs/migration-0.8.md:296-297` already says it is disabled.
- [ ] `CHANGELOG.md` `[Unreleased]` has 325's line (its Outcome, "For the scribe and 281"): "A REST source request whose path has a whole `.` or `..` segment, including its `%2E` forms, is now refused before sending with `SOURCE_PATH_NOT_ALLOWED` on the record route and on configured JSON sources, as declared interface sources already were."
- [ ] No owned page states a default or a required setting that the code contradicts. The Outcome lists the claims checked and the source line for each.

## Out of scope
- The getting-started guide and the `application.yaml` template (282).
- `docs/extending.md` apart from the breaker note in Owns (278 owns the rest) and `docs/protect-your-own-api.md` (275 owns it).
- The startup-refusal index section of `docs/configuration.md` (279).
- Any code change, apart from the parser change allowed above.
