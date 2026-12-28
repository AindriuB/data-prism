# 381 — Refuse a setting that is present but empty

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/EffectiveSettingsReport.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/EmptySettings.java *(new)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/EmptySettingRefusalTest.java *(new)*
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/DefaultedSettingsConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/Preflights.java *(the empty transport mode in `dataPrismMcpTransportPreflight` only)*
- docs/configuration.md

## Goal
An empty `dataprism.privacy.scope-lifetime`, for example from an unset environment variable, silently becomes 8 hours and is missing from the startup report (f-0b5z). The same happens to every setting of the same kind. The worst case is an empty `dataprism.oversight.caller-rate-limit.requests`, which starts with no rate limit. Refuse them all, with the code each key already has. This has to land before the freeze, because a later release could not start refusing them.

## Context
Line numbers are at 1ca392c2.
- Cause, probed on Spring Boot 4.1.1 with Framework 7.0.9: for `Duration`, `DataSize`, `Period`, `Integer` and an enum, the binder turns `""` into null and never calls the setter. An empty `int` or `boolean` already fails the binding. An empty `String` reaches the setter.
- `EffectiveSettingsReport.isSet` (:121) binds the key as text, so an empty value counts as set and gets no line in the report.
- `DataPrismPropertiesValidator` sees only the bound object, so it cannot tell empty from absent. `EffectiveSettingsReport.Derivation` has the `Environment` and runs before the validator.
- `docs/configuration.md:1386` says that `INVALID_SCOPE_LIFETIME` is raised when the value is missing. `:1329` says that an empty `dataprism.transport.mode` refuses with `INVALID_TRANSPORT`. Neither is true today: an empty lifetime starts with 8 hours, and an empty mode refuses with `MCP_TRANSPORT_UNAVAILABLE`.
- That refusal comes from `Preflights.dataPrismMcpTransportPreflight`, a bean factory post-processor, which runs before `Derivation`. So the check of `dataprism.transport.mode` has to be there. The `MCP_TRANSPORT_UNAVAILABLE` hint in `RefusalGuide` and its row in `docs/configuration.md` name the empty mode as a cause, and must stop doing so.
- Keys bound as text (`dataprism.links.*`, `paging.*`, `catalog.*`, `key-resolvers.*`) already refuse an empty value with their own code. An empty `writer-id` or `metrics.sink` is derived on purpose. Both stay.
- `dataprism.sources.<name>.timeout` and an enabled operator's `port` already refuse when empty.
- 375 f-0sxj is the same fault for `identity-cache-ttl`.

## OD-381-1 (decided, coordinator, 2026-12-27): which empty settings refuse
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- **Chosen:** every setting of the table below. An empty rate limit starts with no limit today.
- Rejected: `scope-lifetime` only.

## Contract
| Key, present and empty | Code (existing) |
|---|---|
| `dataprism.privacy.scope-lifetime` | `INVALID_SCOPE_LIFETIME` |
| `dataprism.limits.max-response-size`, `per-source-timeout`, `request-timeout` | `INVALID_REQUEST_LIMITS` |
| `dataprism.oversight.approval-ttl`, `caller-rate-limit.requests`, `caller-rate-limit.window`; `dataprism.reidentification.approval-ttl` | `INVALID_OVERSIGHT_LIMIT` |
| `dataprism.audit.retention` | `AUDIT_RETENTION_BELOW_MINIMUM` |
| `dataprism.audit.checkpoint.interval` | `INVALID_AUDIT_CHECKPOINT_INTERVAL` |
| `dataprism.audit.segment-max-size` | `INVALID_AUDIT_SEGMENT_SIZE` |
| `dataprism.hazelcast.lock-timeout` | `INVALID_LOCK_TIMEOUT` |
| `dataprism.hazelcast.approval-sweep-interval` | `INVALID_APPROVAL_SWEEP_INTERVAL` |
| `dataprism.hazelcast.approval-minimum-members` | `INVALID_APPROVAL_QUORUM` |
| `dataprism.hazelcast.member.port` | `INVALID_CLUSTER_PORT` |
| `dataprism.hazelcast.identity-cache-ttl` | `INVALID_HAZELCAST_TTL` |
| `dataprism.transport.mode` | `INVALID_TRANSPORT` |

The text names the property and says that it is set but empty: give it a value or remove it. For `dataprism.hazelcast.identity-cache-ttl` it says only to remove it, because any value refuses as well (375). An empty value from any property source counts, in any form relaxed binding accepts. A property that is absent keeps its default.

## Acceptance
- [ ] AC1 Each key of the table, set to an empty value, refuses startup with its code and the text above. Each has a row in one parameterised test, and one row uses the environment-variable form.
- [ ] AC2 A key set only to spaces also refuses. The Outcome says for each type whether our code or a binding error refuses it.
- [ ] AC3 With none of the keys set, startup and the report are as before.
- [ ] AC4 A test walks the bound properties and fails when a key of a listed type is neither in the table nor in a short list of exceptions with a reason. The keys that 345, 348 and 357 add must then be placed.
- [ ] AC5 No shipped YAML, compose file or script sets one of these keys to an empty value. The Outcome names the search.
- [ ] AC6 `docs/configuration.md` states the rule once and links the rows to it. The two statements in Context are true.
- [ ] AC7 `codes.txt`, `frozen-property-names.txt` and `bean-inventory/` are not in the diff.
- [ ] AC8 In a scratch copy, removing one key from the table, and reading the bound object instead of the environment, each fail a named test.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
- `empty` test — AC1, AC2, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=EmptySettingRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*EmptySettingRefusalTest.xml`
  min-passing: 18  max-skipped: 0
- `defaults` test — AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=DefaultedSettingsConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*DefaultedSettingsConfigurationTest.xml`
  min-passing: the count on `main` when the task starts  max-skipped: 0
- `read` read — AC5, AC6, AC7, AC8
  how: the diff and the Outcome.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Keys bound as text, and the derived `writer-id` and `metrics.sink`.
- The changelog and migration lines: put them in the Outcome for 281. A 0.8 configuration that passes an empty value for one of these keys no longer starts.
