# 359 — Document the audit-entry cap, set the shipper limit, and prove the cap over HTTP

**Repo:** .
**Release:** 0.9.0
**Depends on:** 357, 358
**Owns:**
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/AuditEntryLimitHttpTest.java
- examples/log-shipping/filebeat.yml
- docs/audit.md
- docs/operations.md
- docs/log-shipping.md
- docs/tools.md
- docs/migration-0.9.md
- CHANGELOG.md

## Goal
A call can now fail because its audit entry is too large. An operator has to be able to size `max-sources` against the cap, and to set the log shipper so that it does not cut what the cap lets through. Say so, and prove the whole path once through the real server.

## Context
Line numbers are at 8427d32d; 281 and 358 move some of them.
- docs/plan/specs/2026-12-25-audit-entry-size.md sections 1, 3 and 4. Decided: OD-AS-1 (a), OD-AS-2 (a). The Outcomes of 355 to 357 and the code win over the spec.
- The sizes in the spec's table are estimates. Either measure or call them estimates.
- Filebeat keeps the first `message_max_bytes` of an event, 10 MB by default, and drops the rest. The JSON copy escapes every character that is not ASCII and can reach three times the native size, so a 4 MB entry can pass that default.
- `docs/audit.md`: the values of `policyDecision` are at :267, the disposition keys at :303, record version 3 at :666. `docs/operations.md`: the metric table is at :143.
- For the test: the smallest cap is 1 MB. Generated configured JSON sources reach it, for example eight sources of 1,000 fields with names of 100 characters. Raise `dataprism.limits.max-response-size`, or `RESPONSE_TOO_LARGE` comes first.

## Acceptance
- [ ] AC1 End to end: the auto-configured server runs with a `hash-chained` sink and `max-entry-size` at 1 MB. A `get_entity_context` over the cap answers `AUDIT_ENTRY_TOO_LARGE` with a correlation id and no field value. The audit file holds one entry with that id and the marker, and no field key. A smaller call after it is answered and audited, and the offline verifier accepts the file.
- [ ] AC2 `docs/audit.md` has the cap, the reduced entry, what is lost from it, the decision value and the key `entry`. It says that a minor release after 1.0 may add a record version, and that every older record still verifies.
- [ ] AC3 `docs/operations.md` has the formula for the size of an entry, how to weigh `max-sources` against the cap, the metric, and that a refused call keeps its reads charged and its approval used.
- [ ] AC4 `docs/log-shipping.md` and `filebeat.yml` set `message_max_bytes` to at least three times the default cap, and tell an operator who raises the cap to raise it too.
- [ ] AC5 `docs/tools.md` has a row for `AUDIT_ENTRY_TOO_LARGE`: who sees it, that a retry of the same call fails again, and what to ask for instead.
- [ ] AC6 `docs/migration-0.9.md` and `CHANGELOG.md` `[Unreleased]` name the new refusal, the key and its default.
- [ ] AC7 The pages do not claim that the cap bounds the listeners' queue. Every size on them is measured, with the command in the Outcome, or called an estimate.
- [ ] AC8 `mkdocs build --strict` passes, and `filebeat.yml` parses with `yaml.safe_load`.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
- `http` test — AC1
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-integration-tests,data-prism-processor -am test -Dtest=AuditEntryLimitHttpTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-integration-tests/target/surefire-reports/TEST-*AuditEntryLimitHttpTest.xml`
  min-passing: 2  max-skipped: 0
- `site` command — AC8
  run: `DP_REQUIRE_NO_STUBS=true mkdocs build --strict`
- `yaml` command — AC8
  run: `python3 -c "import yaml; yaml.safe_load(open('examples/log-shipping/filebeat.yml'))"`
- `pages` read — AC2, AC3, AC4, AC5, AC6, AC7
  how: each statement is on its page and agrees with the source line the Outcome cites.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `docs/audit.md:357` says that a call that cannot be audited answers `AUDIT_UNAVAILABLE`. For an allowed call that is not so. It waits on an open owner decision.
- The offline verifier's memory use. The audit rows of the batch and bulk tools: 349.
