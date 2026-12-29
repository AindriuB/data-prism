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

## Outcome

Landed 2026-12-29, verified at `c169de46` after four fix rounds. The whole verify at that head ran 7,425 tests, 0 failed, 42 skipped. The closing full review at high effort was clean and acceptance was approved. The merge carries one known residual, f-chxh (below), which the configuration reference states and 404 closes before 0.9.0.

**What the rounds changed.** Round 1: an empty section that hides a setting refuses with `INVALID_CONFIG_SHAPE` (OD-381-2), and the message reaches the log. Round 2: the section rule counts only what the binder binds, an empty map keeps its entries and starts (the Contract was amended), and an emptied `approval-required-tools` refuses (OD-381-3). Round 3: a section is also empty as `{}`, `[]` or an empty configtree file. Round 4: with an empty tool list, each property name of a source that can be listed is read alone, so a tool under another spelling or index refuses.

**AC2.** The code of this task refuses blank values for every type in the table, from any source, and reads typed values raw. The `int` and `boolean` keys outside the table refuse by binding, as before. The check runs before binding, in `EffectiveSettingsReport.Derivation.postProcessAfterInstantiation`; `dataprism.transport.mode` is checked in the transport preflight.

**AC4.** The three exceptions are `sources.<name>.timeout` and `operator.port`, which already refuse, and `reidentification.roles.<name>`, where an empty set grants nothing.

**AC5.** A search of the worktree (not `target`, hidden files not read) for YAML keys ending in a listed name with an empty, blank, `[]`, `{}`, null or empty-placeholder value, for dotted keys and `DATAPRISM_` variables with an empty value, for an empty default in `server.json` and for `:-}` or `:}` in YAML, shell, properties and Dockerfiles found no key of the table set to empty. In round 1, 59 of 62 tracked YAML files parsed with no empty `dataprism` section; three did not parse.

**AC8 and the mutations.** Every mutation that was kept fails a named test, in these groups: the table and where its values are read (a key removed, the bound object read instead of the environment); the section rule (spaces or any prefixed name counted, the refusal of sections without a setter removed, map and list entries ignored, 29 conditions one at a time in round 3); and the tool list (no check, a source asked only as a whole, no index, no prefix, the environment spelling rules lost, a blank counted as a tool).

**Probe.** In round 4, 414,159 inputs were compared with the round-3 head: nothing that refused now starts, nothing crashed, and there are 3,231 new refusals, each with a tool under the name of the list beside an empty list.

**Limits.** A source that cannot be listed is asked only for the known settings, so a map entry that it alone sets below an empty section is not seen; for the tool list it is asked only for the dashed name and its `[0]`. An empty typed collection counts as empty. An empty `dataprism.security` beside a `DATAPRISM_SECURITY_POLICY_` variable in the underscore form is expected to refuse (not tested). A section of only spaces or an empty placeholder with nothing below it, an empty `privacy.retired-hmac-keys` and a table key set to `{}` still fail without a code, as before.

**Residuals.**
- f-chxh (P2, accepted): where two files are loaded under one source name and the one that wins empties the tool list, the application starts with no tool. f-wnqj (P3) is the same cause reached through a custom `PropertySourceFactory`. 404 closes both.
- f-d4nj (P3, 404): with an empty tool list, the value of every listed property is read, so a source that throws for an unrelated one stops the start with no code.
- f-6303 (NOTE, 404): the binder drops a numbered list entry after a gap without a word.
- f-r3qq (note, not closed by 404): one `.properties` file that sets the tool list twice, the last time empty, starts with no tool.
- f-ajk6 (note): no test row sets a value below an empty section from the `systemProperties` source.

**For 281, CHANGELOG.** A configuration that passes an empty or blank value for one of these settings, leaves a `dataprism` section (not a map) empty (blank YAML, `""`, `{}` or `[]`, an empty configtree file) above settings or map or list entries set in any source, or empties `approval-required-tools` while another value names a tool (also in the same source under another spelling, or at any index), no longer starts. This holds also where the value below is itself empty (an empty `oversight` above `DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS=` or `links` above `DATAPRISM_LINKS_KEYID=`), for a Kubernetes Service named `dataprism-operator` under an empty `dataprism.operator` (`DATAPRISM_OPERATOR_PORT=tcp://...`), and for key material left in `DATAPRISM_LINKS_KEYS_V1` under an empty `dataprism.links`.

**For 281, MIGRATION.** Check environment variables that expand to nothing, sections whose lines are all commented out, `{}` or `[]` sections in `SPRING_APPLICATION_JSON`, and an `approval-required-tools` written under two spellings.

**f-6pre (note).** The last sentence of the CHANGELOG line names three starts that worked on 0.8 and refuse now although nothing in use is lost: an empty value below an empty section, the Kubernetes Service variable, and left-over key material. They follow the letter of the Contract.
