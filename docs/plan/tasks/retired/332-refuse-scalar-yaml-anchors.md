# 332 — Refuse an anchor on a scalar YAML value

**Repo:** `.`
**Release:** 0.9.0 (refuses files that load today, so it must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 279 has merged
**Depends on:** 279 (renders this code and its core type at startup)
**Blocks:** 281; also runs before 280. Its Owns do not meet those of 331, so the two may run in parallel.
**Findings:** f-d2n9
**Decisions:** none is open. The documentation already promises the refusal.
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/StrictYaml.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/model/StrictYamlTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/descriptor/ModelDescriptorsStrictKeysTest.java *(one new test)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/policy/PrivacyProfilesTest.java *(one new test)*
- data-prism-pseudonymisation/src/test/java/io/github/aindriub/dataprism/pseudonymisation/vocabulary/VocabularyRegistryTest.java *(one new test)*
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/SecurityPolicyTest.java *(one new test)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/RestSourcesStrictKeysTest.java *(one new test)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourcesTest.java *(one new test)*

## Goal
`docs/configuration.md:91` and the comment on `StrictYaml.plainOnly` say that an anchor is refused with `UNSUPPORTED_CONFIG_YAML`. An anchor on a scalar value (`model-version: &a b`) is accepted. Refuse it in the one place that all six YAML readers use, so that the code does what the page says.

## Context
Line numbers are at 8c0a2601 (329's head). "Run" means a scratch copy compiled and tested outside the repository on 2026-12-22 (Jackson 3.1.8, snakeyaml-engine 3.0.1), without Maven.
- **Cause.** `plainOnly` (`StrictYaml.java:149-157`) asks `YAMLParser.getObjectId()` (since 279 it also takes a `Consumer<String> refusedAt` and hands it the key's path before it throws), which reports the anchor of a key, a mapping and a list but not of a scalar value.
- **Two ways to see it** (both run). `currentTokenLocation().getCharOffset()` points at the `&` of an anchored scalar in every style; a plain scalar cannot start with `&`. The offset counts code points, not Java chars. The other is the anchor of the snakeyaml-engine event in the parser's protected `_lastEvent`, which needs a subclass. The first uses public API only, so the planner prefers it; the choice is the implementer's.
- **All six readers go through `StrictYaml.readMapping`**, so one fix reaches them all:

| Reader | Reads | What the caller sees |
|---|---|---|
| `ModelDescriptors.java:39` | `dataprism.privacy.descriptor-file` | `IllegalArgumentException` starting with the code; Spring reports `INVALID_MODEL_DESCRIPTOR_FILE` with it as the cause |
| `ConfiguredJsonSources.java:142` | the `json-sources:` file | 329's `StartupRefusalException`, code `UNSUPPORTED_CONFIG_YAML`, `where` the file and the key (`<location>, key <path>`, 279 D15), no cause |
| `PrivacyProfiles.java:37` | the bundled profiles, or `fromYaml` | `IllegalArgumentException` starting with the code |
| `VocabularyRegistry.java:176` | the bundled vocabularies, or `load` | the same |
| `SecurityPolicy.java:52` | `fromYaml` | the same |
| `RestSources.java:75` | `fromYaml` | the same |

- **The neighbours, all run.** Only the first row is a defect.

| Construct | Today |
|---|---|
| anchor on a scalar value: plain, quoted, block, boolean, number or empty; in a mapping or a list, block or flow | **accepted** |
| anchor on a key, a mapping, a list or the root mapping | refused `UNSUPPORTED_CONFIG_YAML` |
| alias as a value or in a list, with or without its anchor | refused `UNSUPPORTED_CONFIG_YAML` |
| merge key `<<: *a` or `<<: [*a, *b]` | refused as an alias; `<<: {j: x}` is an ordinary key and is never merged |
| tag on any value | refused `UNSUPPORTED_CONFIG_YAML` |
| `&` inside a plain scalar, in quotes, in block text or in a comment | accepted as text, and must stay so |

- With the fix prototyped, the tests of core, pseudonymisation, security, connectors-rest, autoconfigure, orchestration and integration-tests gave the same results as before, except the one below.
- No YAML file that these readers load in the repository has a scalar anchor. `load-test/soak/compose.soak.yaml` uses anchors, but only Docker Compose reads it.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Fixtures are invented; domains are `.invalid` or `.example`. Mutations run in a scratch copy.

## Decisions
| | Decided by the planner | Rejected |
|---|---|---|
| D1 | One check in `StrictYaml`, with the existing code and message (`uses an anchor at <path>`). The message shows neither the anchor's name nor the value. | A check in each reader. A new code. |
| D2 | A scalar with an anchor and a tag is reported as an anchor, as the existing order of checks gives. | |

## Existing test that changes
`StrictYamlTest.aliasRefused` reads `a: &r x` then `b: *r` and expects "an alias at b". The anchor at `a` is now refused first, so it reads `b: *r` alone, which is still refused as an alias (run). No other existing test changes.

## Acceptance
- [ ] AC1 `StrictYaml.readMapping` refuses each of these with an `IllegalArgumentException` whose message is `UNSUPPORTED_CONFIG_YAML: <kind> uses an anchor at <path>; only plain YAML is accepted`, one row each: an anchored plain, double-quoted, literal block, boolean, number and empty value; one on the line after its key; one in a block list, a flow list, a flow mapping and a nested mapping.
- [ ] AC2 It refuses an anchored value in the same way after a byte-order mark and a CRLF line, after a character outside the Basic Multilingual Plane, and after more than 8,192 characters, one row each.
- [ ] AC3 It still reads as text, one row each: `a&b`, `"&r x"`, a block scalar whose text starts with `&r`, and `x # &r`.
- [ ] AC4 Each of the six readers refuses a file that is valid but for one anchored scalar, with the type and code in the table above. For `ConfiguredJsonSources` the test also asserts `where` and that there is no cause.
- [ ] AC5 No other existing test changes, and `codes.txt` is unchanged.
- [ ] AC6 Red first: every row of AC1, AC2 and AC4 fails on the base. In a scratch copy each mutation fails a named row. M1: only plain scalars are checked (AC1, quoted and block). M2: list elements are not checked (AC1). M3: an empty value is not checked (AC1). M4: the offset indexes Java chars, or, if the event is used, the check runs only on the first buffer (AC2). M5: any scalar whose text starts with `&` is refused (AC3). The rows of AC3 pass on the base, so M5 proves them.
- [ ] AC7 The Outcome gives the CHANGELOG line for 281.
- [ ] AC8 `./mvnw -B verify` passes.

## Checks
Existing counts were taken by running the classes at 8c0a2601.
- `core-readers` test — AC1, AC2, AC3, AC4
  run: `./mvnw -B -pl data-prism-core -am test -Dtest=StrictYamlTest,ModelDescriptorsStrictKeysTest,PrivacyProfilesTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*.xml`
  min-passing: 115  max-skipped: 0
  (`StrictYamlTest` 56 = 38 since 279 + 11 for AC1 + 3 for AC2 + 4 for AC3, `ModelDescriptorsStrictKeysTest` 24 = 23 + 1, `PrivacyProfilesTest` 35 = 34 + 1.)
- `vocabulary-reader` test — AC4
  run: `./mvnw -B -pl data-prism-pseudonymisation -am test -Dtest=VocabularyRegistryTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-pseudonymisation/target/surefire-reports/TEST-*VocabularyRegistryTest.xml`
  min-passing: 23  max-skipped: 0
  (22 + 1.)
- `policy-reader` test — AC4
  run: `./mvnw -B -pl data-prism-security -am test -Dtest=SecurityPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*SecurityPolicyTest.xml`
  min-passing: 17  max-skipped: 0
  (16 + 1.)
- `connector-readers` test — AC4
  run: `./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=RestSourcesStrictKeysTest,ConfiguredJsonSourcesTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*.xml`
  min-passing: 60  max-skipped: 0
  (`RestSourcesStrictKeysTest` 19 = 18 + 1, `ConfiguredJsonSourcesTest` 41 = 40 + 1.)
- `existing-tests-and-outcome` read — AC5, AC6, AC7
  how: the reviewer checks that the diff changes no existing test but `aliasRefused`, and reads the Outcome for the red run, M1 to M5 and the CHANGELOG line.
- `full-verify` command — AC5, AC8
  run: `./mvnw -B verify`

## Out of scope
- Two things that `docs/configuration.md:91` describes inexactly, both already refused: a tag on any key but the first of a mapping is refused, although the page says it cannot be seen; and an alias used as a key is refused as a file that could not be read, not with this code.
- A document that is nothing but `&a`: it reads as empty, and every reader refuses an empty file.
- Any change to how 329 translates the codes, and any docs page.
- `CHANGELOG.md` (281).

## Outcome
Verified at `19825ca45503793f31417eec8caacfac74b36e1b` and merged into the record branch as `39e34fe8` on 2026-12-23. `StrictYaml.readMapping` now refuses an anchor on a scalar value with `UNSUPPORTED_CONFIG_YAML`, so all six readers do. The anchor is read from the parser's event (`_lastEvent`), the second way in Context. `StrictYaml.parser` builds a private `YAMLParser` subclass, `AnchorParser`, the way `YAMLFactory.createParser` would, so no text is decoded and no offset is used.

**Checks.** At `19825ca4` the full verify passed: 6,433 tests, 0 failed, 3 skipped (two `AuditRetentionConfigurationTest` cases that need a case-insensitive filesystem, and the opt-in `LinkTimingSoakTest`). It ran as four parts in separate copies, with the `data-prism-hazelcast` classes split between three of them. The code review is clean and the acceptance check approved, both at `19825ca4`.

**Red first (AC6)**, at review round 1 (`e52fb009`), current tests on the `origin/main` `StrictYaml.java` (n-jzg8): 23 rows failed, 17 in `StrictYamlTest` (11 AC1, 3 AC2, 3 tag order) and one AC4 row in each of the six readers. The AC3 rows, the empty-tagged-value row and the malformed-byte row pass there, as they describe `main`. The two new rows failed at `7fb5d80d`.

**Mutations**, in a scratch copy at `e52fb009`, each failed: M1 (only plain scalars) the double-quoted and literal block rows; M2 (list elements unchecked) the block list and flow list rows; M3 (empty unchecked) the empty row; M4 (the check runs only on the first buffer) the row after more than 8,192 characters; M5 (any text starting with `&`) the rows in quotes and starting a block scalar. They were not repeated after round 1, because the anchor check itself did not change.

**Decision.** f-g33x was declined (n-10ac). The first version decoded the file as strict UTF-8, which refused files that load on `main` and was not in this brief.

**For 281's CHANGELOG (AC7).** "An anchor on a scalar YAML value is now refused with `UNSUPPORTED_CONFIG_YAML` in every YAML file that Data Prism reads itself, as documented; remove the `&name`." The files are those of the six readers (the table at `docs/configuration.md:66-73`), not `application.yaml`.

**Follow-ups.** f-z9gj and f-s7h7: nothing pins the parity of the hand-built parser with `YAMLFactory._createParser`.
