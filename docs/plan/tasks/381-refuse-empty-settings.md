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

## OD-381-2 (decided, orchestrator, 2026-12-28): an empty section above a value that is set
Decided, orchestrator, 2026-12-28; the owner may still change it. Found by the code review (f-gnv9): `dataprism.oversight:` in YAML, its children commented out, makes the binder drop everything below it, also what an environment variable sets there. An application with `DATAPRISM_OVERSIGHT_CALLERRATELIMIT_REQUESTS=5` then starts with no rate limit.
- **Chosen:** refuse only where something is lost: the section is set but empty, and any property source sets a value below it. Code `INVALID_CONFIG_SHAPE`, which exists. It holds for every section under `dataprism`, itself included, not only for those of the table.
- Rejected: refusing every empty section. A block with all its children commented out is ordinary YAML and loses nothing.
- Rejected: leaving it out. It is the worst case of the Goal by another route.

## OD-381-3 (decided, orchestrator, 2026-12-28): an empty list of tools that need approval
Decided, orchestrator, 2026-12-28; the owner may still change it. Found by the code review (f-sqfz): the list is in a file, and an unset variable passed through as `DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS=` empties it, so no call needs approval and nothing says so.
- **Chosen:** refuse, where a tool is named in any source. Cost: a file for a test environment can no longer empty the list of a base file; the list then belongs in the file of the environments that need it.
- Rejected: refusing every empty list. Empty is the default, and a file may say so.
- Rejected: leaving it. It switches a control off in silence, and a later release could not start refusing it.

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

An empty section (OD-381-2) refuses with `INVALID_CONFIG_SHAPE` in two cases, and the text names the section and no value:
- The binder drops something below it. That is so where the section's own value is exactly empty and any property source sets a bound setting below it that the binder then does not bind. An empty map (`dataprism.sources`, `security-policy.roles`, `security-policy.role-sources`) keeps its entries, so it is not refused. A variable that only shares the prefix and is no setting (`DATAPRISM_LINKS_KEY`, `DATAPRISM_OPERATOR_SERVICE_HOST`) does not count, and a section of spaces or of a placeholder that resolves to nothing, below which the binder still binds, is not refused for this.
- It fails today with nothing below it, because it has no setter (`oversight.caller-rate-limit`, `audit.checkpoint` and the others): it keeps failing, now with this code. Nothing that refuses today may start silently.

Any other empty section starts as today.

An empty `dataprism.oversight.approval-required-tools` refuses with `INVALID_CONFIG_SHAPE` where any property source also names a tool in it (OD-381-3). With no tool named anywhere, empty is the default and starts.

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

- [ ] AC10 (OD-381-2) An empty section refuses with `INVALID_CONFIG_SHAPE` where a real environment variable, a system property or another file sets a value below it: at least `oversight` with the rate limit, `oversight` with `approval-required-tools`, `limits`, and a section with no key in the table. The same section with nothing below it starts, with the defaults. An empty `dataprism.oversight.caller-rate-limit` with a request limit set below it gets the code as well.
- [ ] AC12 (OD-381-3) The empty list refuses over a list in a lower source, from a real environment variable, and beside an indexed entry in one source; it starts where no source names a tool.
- [ ] AC11 A started application prints, for a key of the table and for a section, the name of the property and that it is set but empty.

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
