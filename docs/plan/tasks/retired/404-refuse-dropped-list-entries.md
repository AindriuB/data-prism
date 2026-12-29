# 404 — Refuse a list entry that the binder drops, and close the gap in the empty tool list

**Repo:** .
**Release:** 0.9.0
**Depends on:** 381
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/EmptySettings.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/EmptySettingRefusalTest.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- docs/configuration.md

## Goal
381 merged with one stated gap: an empty `dataprism.oversight.approval-required-tools` still switches approval off in silence when Spring merges the file that empties it and the file that names a tool. Close it. Also refuse a list entry in an environment variable that the binder drops without a word. Both have to land before the freeze, because a later release could not start refusing them.

## Context
Line numbers are at c169de46, the branch of 381. "Review" means the closing review of 381, which ran real applications at 2eec79a3. "Probe" means a scratch program for this brief, on the binder of Spring Boot 4.1.4 and Framework 7.0.12, not a test of the build. "Read" means read in the code only.

**f-chxh (P2), the merged files.**
- Two `@PropertySource` files under one `name` become one `CompositePropertySource`. For a name that both files set, it returns only the first value.
- Review: the file that wins has the list empty, or as `${UNSET:}`, and the other names a tool. The application starts with no tool. The same two files without a `name` refuse. A tool written as `[0]` in the lower file refuses too. The table keys and the sections are not affected.
- Probe: the binder gives the empty list, and `getProperty` of the composite gives the empty value. So the tool can only be seen in the inner source.
- Cause: `EmptySettings.namesATool` (:144) lists the composite and asks it for the value (:163).
- Review, in a scratch copy: asking each inner source by the same method made both inputs refuse, and the 153 tests passed.

**f-d4nj (P3), the unrelated property.**
- `namesATool` calls `alone` (:162) for every name of every listed source, and `alone` reads the value. Review: a source that throws for a property called `other` stops the start with its own exception and no code.
- Review: a `MapPropertySource` over a map that cannot be listed stops it as well, because `getPropertyNames` throws. Boot treats that source as one that cannot be listed, and binds it by name.
- Both happen only where the list is empty. Probe: the binder does not read the unrelated value.

**f-6303 (NOTE), the dropped entry.** No value is empty here, and `main` does the same.
- The binder reads a list from the first source that has it, from index 0 to the first index that is missing. It refuses the entries it left out only if it can match their names to the list. From an environment variable with an underscore for each dash it cannot, because `..._APPROVAL_REQUIRED_TOOLS_1` reads as `approval.required.tools[1]`.
- Probe, for the variable with underscores, the same for all seven lists below (the last row: the tool list only):

| Variables set | The binder gives |
|---|---|
| `_0`, `_1` | both |
| `_1` alone | the list is not set |
| `_1`, over a list in a file | the list of the file |
| `_0`, `_2` | `_0` only |
| the list as one value, and `_1` | the one value only, also in the spelling without underscores |
| `_0`, `_01` | `_0` only |

- The spelling without underscores (`..._APPROVALREQUIREDTOOLS_1`) refuses a gap with `UnboundConfigurationPropertiesException`, without a code (review and probe).

**The neighbouring lists.** Every list with a dash in its path has the drop (probe). It weakens a control in more than one of them (read):

| List | What a dropped entry can do |
|---|---|
| `oversight.approval-required-tools` | The tool runs without approval |
| `audit.entity-types` | With the list unset, any upper-case token that a caller sends as entity type is written to the audit as it stands (`AuditedEntityTypes`) |
| `security-policy.allowed-clients` | Beside `client-allowlist: unrestricted`, every client is allowed, where the two together should refuse with `CLIENT_ALLOWLIST_CONFLICT` |
| `allowed-clients`, `security-policy.purposes`, `catalog.real-names-scopes`, `hazelcast.member.trusted-ranges` | With a wider list in a file, the wider list comes back: remove `_0`, leave `_1`, and the file counts again |
| `json-sources.config-location` | A file of sources is not loaded. No control is weaker |

- `hazelcast.join.members` and `reidentification.purposes` have no dash in the path. A gap refuses already, without a code (probe).
- `security-policy.roles` and `role-sources` are maps. `DATAPRISM_SECURITY_POLICY_ROLES_ANALYST_0` is not read at all, gap or no gap; `DATAPRISM_SECURITYPOLICY_ROLES_ANALYST_0` is read, and a gap in it refuses (probe). See Out of scope.

**Where the check runs.** `EmptySettings.refuse(Environment)` (:81) runs before the binding. The preflights run before it, so a dropped entry can meet one of their refusals first.

**Shared files.** 402 also edits `RefusalGuide.java` and `docs/configuration.md`: run this task before or after it, never beside it. In `RefusalGuide.java` change the `INVALID_CONFIG_SHAPE` hint only.

## OD-404-1 (decided (b), orchestrator, 2026-12-29; the owner may still change it): an entry that the binder drops
- (a) Refuse it for `approval-required-tools` only. The smallest change. It leaves the audit list and the client list as they are, and a later release could not start refusing them.
- **(b) Chosen:** refuse it for every list of plain values that `DataPrismProperties` binds at a fixed name. It is one check with the name as its argument, and a list that is added later is covered. Cost: a deployment with a gap in its numbers no longer starts, also where the gap did no harm.
- (c) Leave it and document it. It switches approval off in silence.
- (d) Read the entries past the gap. That replaces the binding of Spring with one of our own, for a fault in the configuration.

The code is `INVALID_CONFIG_SHAPE`, which exists and which 381 uses for the empty list.

## Contract
| Case | Result |
|---|---|
| The tool list is empty, and a source inside a `CompositePropertySource` names a tool, at any depth | `INVALID_CONFIG_SHAPE`, with the text of 381 |
| The tool list is empty, and no source names a tool, inside a composite or outside | Starts |
| The tool list is empty, and a source throws for a property that is not the list | The value of that property is not read. The result is as without it |
| The tool list is empty, and a source cannot be listed, or listing it throws | It is asked by name, for the value and for the first element |
| An environment variable names an entry of a list, its value is not blank, and the binder does not read it from there | `INVALID_CONFIG_SHAPE` |
| The same, with a blank value | Starts as today: nothing is lost |
| The same, and a source of higher precedence sets the list | Starts as today: the higher source replaces the whole list |
| Entries from 0 without a gap, in either spelling or a mix of both | Starts, and the list has them all |

- "Does not read it" means one of four: a lower index is missing in the same source, the same source also sets the list as one value, the index has a leading zero, or the same source sets the same entry in another spelling and the binder reads that one, with another value. The fourth holds as well for the list as one value, set in two spellings.
- Two spellings that hold the same value start as today: nothing is lost.
- A value whose placeholder cannot be resolved is not blank: the entry refuses with the code, and the value is in no message.

**Amended (orchestrator, 2026-12-29, finding f-sne3):** the fourth cause was missing here, while the row of the table above asks for the refusal. With `_APPROVAL_REQUIRED_TOOLS_0` and `_APPROVALREQUIREDTOOLS_0` naming two tools, one of them ran without approval. The last point is finding f-gmdw.

- The text names the property with the index, as `dataprism.audit.entity-types[1]`, and says that the entry is not read: number the entries from 0 without a gap, or write the list as one value. It never repeats a value.
- A variable that only shares the prefix, such as `..._ENTITY_TYPES_FILE`, is no entry.
- Variables under `setEnvironmentPrefix` count as they do in 381.
- What refuses today still refuses. A gap in the spelling without underscores may get the code or keep its exception.

## Acceptance
- [ ] AC1 (f-chxh) The empty list refuses over a tool in the same composite: as an empty value, as `${UNSET:}`, and in a composite inside a composite. One test uses a started application with two `@PropertySource` files under one `name`. With no tool in the composite it starts. Five tests.
- [ ] AC2 (f-d4nj) With the list empty, a source that throws for an unrelated property changes nothing: it starts where no tool is named and refuses with the code where one is. The same two results for a map that cannot be listed. Four tests.
- [ ] AC3 (f-6303) `_1` alone, with underscores, refuses with the code and the text above for each list in scope. The rows come from a walk of the bound properties, not from a written list, and there are seven today. For the tool list, four more: `_1` over a list in a file, `_0` with `_2`, one value with `_1`, and `_0` with `_01`. Eleven tests. Two spellings of one entry with two values refuse for each list in scope, and so do two spellings of the list as one value; with the same value they start. A dropped entry with a circular placeholder refuses with the code, and the message does not hold the value.
- [ ] AC4 It starts with a blank `_1`, with a list from a higher source, and with entries that mix both spellings; the bound list is asserted. A gap in the spelling without underscores still refuses. Four tests.
- [ ] AC5 `docs/configuration.md` no longer has the sentences on the case that is not noticed ("One case is not noticed: two `@PropertySource` files …" and the advice after it). It states the rule on dropped entries once, under "Empty sections" or beside it. The `INVALID_CONFIG_SHAPE` row and the hint in `RefusalGuide` name the new cause.
- [ ] AC6 `codes.txt`, `frozen-property-names.txt` and `bean-inventory/` are not in the diff.
- [ ] AC7 In a scratch copy, each of these fails a named test: asking the composite only as a whole; reading every value of a source; checking the tool list only; counting a blank entry.
- [ ] AC8 No shipped YAML, compose file or script has a gap in the numbers of a list. The Outcome names the search.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
- `empty` test — AC1, AC2, AC3, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=EmptySettingRefusalTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*EmptySettingRefusalTest.xml`
  min-passing: 177  max-skipped: 0
- `read` read — AC5, AC6, AC7, AC8
  how: the diff and the Outcome.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Maps under a name with a dash, such as `DATAPRISM_SECURITY_POLICY_ROLES_ANALYST_0`: the binder reads no entry of that spelling. For a role it means fewer rights, so it fails closed. It is a follow-up, as it needs a check of its own.
- A list as one value and as numbered entries in one properties or YAML file. In merged files that can be an ordinary override.
- An entry past the first in a source that cannot be listed: nothing shows that it is there.
- A composite that Boot itself cannot list. It stops the start with or without an empty list.
- The changelog and migration lines: put them in the Outcome for 281. A 0.8 configuration with a gap in the numbers of a list no longer starts.

## Outcome

Landed 2026-12-29, verified at `db28c8e1` after one fix round. The whole verify at that head ran 7,595 tests, 0 failed, 42 skipped. The closing full review at high effort was clean and acceptance was approved.

**What changed.** An empty approval list asks each source inside a composite, and reads no unrelated value. A list entry in an environment variable that the binder does not read refuses with `INVALID_CONFIG_SHAPE`: a lower index is missing, the same source also has the list as one value, the index has a leading zero, or two spellings of one entry (or of the one value) hold different values. The text for two spellings is "... is not read from every variable that spells it, and their values differ: keep one spelling". A dropped entry whose placeholder cannot be resolved refuses too, and no message holds a value.

**Mutations.** All were killed by `EmptySettingRefusalTest`: 20 in the first build and 8 in the fix round. The reviewer of the criteria repeated the four of AC7 at the head. The closing review compared the check with the real binder on 150,000 random environments: no value was dropped in silence, and no complete configuration was refused.

**Search of AC8.** It went over tracked YAML, shell, Python, PowerShell, properties, JSON and TOML files and Dockerfiles. The only numbered entries are the roles 0, 1 and 2 in `load-test/soak/compose.soak.yaml`, with no gap. Example files for environments were not searched.

**Limits.**

1. Only environment variable sources are checked for dropped entries, and one that cannot be listed is not checked.
2. Lists inside maps are not covered.
3. `hazelcast.join.members` and `reidentification.purposes` are covered too, so a gap there now has the code.
4. Two spellings are compared as text, so values that differ only in spaces refuse as well (f-psbk).

**CHANGELOG (281).** Startup now refuses an empty approval tool list that hides a tool inside a merged property source, and a list entry in an environment variable that would be dropped.

**MIGRATION (281).** A 0.8 configuration with a gap, a leading zero, numbered entries beside the one-value form, or two spellings with different values in environment variables no longer starts (`INVALID_CONFIG_SHAPE`). Number the entries from 0 without a gap, or write the list as one value, and keep one spelling.

**Follow-ups** are in `PLAN.md` (f-kynn, f-7hnk). The decisions are in `DECISIONS.md`.
