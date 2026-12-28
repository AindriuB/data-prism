# 357 — Bind the maximum audit-entry size, and refuse a bad one at startup

**Repo:** .
**Release:** 0.9.0
**Depends on:** 345, 356, 381
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/EmptySettings.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/EmptySettingRefusalTest.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/AuditProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/AuditWiring.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismPropertiesValidator.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/AuditEntryLimitConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/io/github/aindriub/dataprism/spring/boot/frozen-property-names.txt
- data-prism-architecture/src/test/resources/freeze/codes.txt
- docs/configuration.md
- docs/plan/design/contract-register.md

## Goal
355 and 356 run on a cap of 4 MB. Give an operator the key, refuse a value that cannot work, and refuse the key where it would do nothing.

## Context
Line numbers are at 8427d32d.
- 381 refuses a setting that is present but empty, and `EmptySettingRefusalTest` fails for a bound key that is neither in its table (`EmptySettings`) nor in its list of exceptions with a reason. Place `dataprism.audit.max-entry-size` there.
- docs/plan/specs/2026-12-25-audit-entry-size.md section 3.
- `segment-max-size` is the shape to follow: a `DataSize` in `AuditProperties` (:24), checked in `validateAuditSegmentSize` (:243).
- `AuditWiring.dataPrismAuditRecorder` (:28) builds the recorder. `dataPrismAuditRecorderKeyPreflight` (:46) refuses `audit.hmac-key` beside an application `AuditRecorder`, ancestors included. Extend it. No bean is added.
- The property has a default, so the bound value does not say whether it was set. Ask the environment, as the preflight does.
- An unreadable size fails in Spring's binding, as for every `DataSize` key here, and not with a code of ours.
- `RefusalGuideCoverageTest` wants a hint and an index row, `ConfigurationMetadataDocumentedTest` a property row.
- This task follows 345 because both change the validator, `RefusalGuide`, `codes.txt` and `docs/configuration.md`.

## Acceptance
- [ ] AC1 `dataprism.audit.max-entry-size` defaults to `4MB` and reaches the recorder: a call whose entry fits the default is refused with `AUDIT_ENTRY_TOO_LARGE` under a lower value.
- [ ] AC2 `1MB` starts. One byte less refuses with `INVALID_AUDIT_ENTRY_SIZE`. The text names the property and not the value.
- [ ] AC3 An unreadable value stops the start.
- [ ] AC4 The key beside an application `AuditRecorder` bean, in this context or a parent, refuses with `INVALID_AUDIT_ENTRY_SIZE`, also when the value is the default. Without the key such a bean starts.
- [ ] AC5 The property list gains one line and `codes.txt` one startup code. The bean inventory is not in the diff.
- [ ] AC6 `docs/configuration.md` has the property row and the index row. The register has both names, and row 2 of its section 6.5 is closed.
- [ ] AC7 `./mvnw -B verify` passes.

## Checks
- `settings` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=AuditEntryLimitConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*AuditEntryLimitConfigurationTest.xml`
  min-passing: 8  max-skipped: 0
- `lists` read — AC5, AC6
  how: the lists, the page and the register hold only the additions named.
- `verify` command — AC7
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `docs/audit.md`, `docs/operations.md`, `docs/log-shipping.md` and the changelog: 359.
- A bound on the listeners' queue in bytes. The spec leaves it open.
