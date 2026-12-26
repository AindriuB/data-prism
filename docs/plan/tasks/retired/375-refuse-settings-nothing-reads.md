# 375 — Refuse three settings that do nothing, and say who reads the source credentials

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismPropertiesValidator.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/HazelcastProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/AuditProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/MetricsProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/SourceProperties.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/UnreadSettingsRefusalTest.java
- docs/configuration.md
- docs/audit.md
- docs/plan/design/contract-register.md

## Goal
Some published settings pass startup and are then read by no production code. An operator can set a short identity-cache lifetime, or mTLS references for a source, and get neither. Refuse the three that can never have an effect. Say plainly that Data Prism does not read the source credential references, because a deployment's own adapter may.

## Context
Line numbers are at 9677afd4.
- `protectedDeployment()` in the validator checks the three settings (:750, :757, :763) for a blank or non-positive value only, and not at all in stdio fixture mode.
- The identity cache takes its lifetime from the scope (`CachingSyntheticValueSource.java:230-233`). The unread setting was first noted on 2026-09-14.
- `validateSources` (:864) checks only the shape of `mtls.*` and `service-credential-reference`. A `@DataPrismSource` source already refuses them with `UNSUPPORTED_SOURCE_SETTING`.
- `docs/configuration.md:146` says startup refuses an "unresolved mTLS reference". Nothing resolves one.
- `dataprism.privacy.hmac-key.value` is the precedent: a bound key whose row reads "Refused if set".
- `RefusalGuideCoverageTest` ties the hints to the code index in `docs/configuration.md`. `PropertyNamesFrozenTest` pins the property list.

## Contract
| Key | From 0.9 | Code (existing) |
|---|---|---|
| `dataprism.hazelcast.identity-cache-ttl` | any value refuses startup | `INVALID_HAZELCAST_TTL` |
| `dataprism.audit.credential-reference` | any value refuses startup | `INVALID_AUDIT_REFERENCE` |
| `dataprism.metrics.registry-reference` | any value refuses startup | `INVALID_METRICS_REFERENCE` |
| `dataprism.sources.<name>.mtls.*`, `service-credential-reference` | bound and shape-checked as today | unchanged |

The keys stay bound, so the operator sees the coded refusal and not a binding error. The message says that Data Prism does not read the key and to remove it, and never quotes the value. The three checks move out of `protectedDeployment()`, which stdio fixture mode skips.

## Acceptance
- [ ] AC1 Each of the first three keys, set to a value that 0.8 accepted, refuses startup with its code, over HTTP and in stdio fixture mode. The text names the key, says to remove it, and does not contain the configured value.
- [ ] AC2 The values 0.8 refused (blank, zero, negative) are still refused with the same code.
- [ ] AC3 With none of them set, a protected deployment starts as before. Existing tests change only where they set one of the three keys, and the Outcome lists them.
- [ ] AC4 A source with both `mtls` references, or a `service-credential-reference`, still starts, and one without the other is still `INVALID_SOURCE_MTLS`.
- [ ] AC5 `docs/configuration.md`: the three rows read "Refused if set", with the reason; the rows and the summary of `dataprism.sources` say that Data Prism does not read the credential references and gives the source no client certificate, and that only the deployment's own adapter can act on them; the "unresolved mTLS reference" claim is gone; the example deployment says the same beside its `mtls` block. `docs/audit.md` drops its sentence about `credential-reference`.
- [ ] AC6 In `RefusalGuide` and in the code index of `docs/configuration.md`, the entries of the three codes say that the key is refused if set, and the example is to remove it. Today the entry for `INVALID_HAZELCAST_TTL` tells the operator to set `10m`. These statements in `docs/configuration.md` are corrected too: the credential reference that "must not be blank" (:598), the non-positive TTL in the `dataprism.hazelcast` summary (:142), the "approved mTLS/service credential references" (:149), and the hint and index row of `INVALID_SOURCE_MTLS` (:1413), which suggest that setting both references presents a certificate.
- [ ] AC7 The Javadoc of each property in the table says the same as its row, because it becomes the text an IDE shows.
- [ ] AC8 `codes.txt` and `frozen-property-names.txt` are not in the diff.
- [ ] AC9 `contract-register.md` marks the three keys as refused from 0.9, and has rows for `RecordView` (type, `core/spi`, from 373) and `INVALID_CASE` (call refusal, from 374).
- [ ] AC10 `./mvnw -B verify` passes.

## Checks
- `refused` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=UnreadSettingsRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*UnreadSettingsRefusalTest.xml`
  min-passing: 11  max-skipped: 0
- `text` read — AC5, AC6, AC7, AC8, AC9
  how: the pages, the hints, the Javadoc and the register say what the criteria ask; the two lists are not in the diff.
- `verify` command — AC10
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Reading the source credential references. That is a feature with a design of its own.
- Splitting the validator, and any other check in it.
- The changelog and migration lines: put them in the Outcome for 281. A 0.8 configuration that sets one of the three keys no longer starts, and removing the key changes nothing.

## Outcome

Landed on 2026-12-26 as merge `fd8f6f2d`, verified at `fa7efd07`. From 0.9, `dataprism.hazelcast.identity-cache-ttl`, `dataprism.audit.credential-reference` and `dataprism.metrics.registry-reference` refuse startup if set, in every mode. The pages, hints, Javadoc and register say so, and say that Data Prism does not read the source credential references.

**Verification.** A full `verify` in four parts: 6,636 tests, 0 failed, 42 skipped (39 opt-in spikes, 1 opt-in timing test, 2 that need a case-sensitive file system). Code review clean. No existing test changed (AC3).

**For 281.** Changelog: from 0.9 `dataprism.hazelcast.identity-cache-ttl`, `dataprism.audit.credential-reference` and `dataprism.metrics.registry-reference` refuse startup if set (`INVALID_HAZELCAST_TTL`, `INVALID_AUDIT_REFERENCE`, `INVALID_METRICS_REFERENCE`). Migration: remove the three keys; a 0.8 configuration that sets one no longer starts, and removing the key changes nothing.

**Limits.**

- f-0sxj (P3): an empty `identity-cache-ttl` still starts, because the binder turns it into null. Nothing takes effect.
- f-m4jj (NOTE): the `StaticHeaders` Javadoc (outside `Owns`) still names `service-credential-reference` and `mtls` for a declared source.
