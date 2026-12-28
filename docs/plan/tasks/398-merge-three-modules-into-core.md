# 398 — Merge validation, pseudonymisation and security into core

**Repo:** .
**Release:** 0.9.0
**Depends on:** 306, 322, 348, 349, 359, 367, 368, 371, 386
**Owns:**
- data-prism-validation/** *(removed)*
- data-prism-pseudonymisation/** *(removed)*
- data-prism-security/** *(removed)*
- data-prism-core/src/** *(the moved files only; no edit to a file already there)*
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/*/fixture/** *(new fixtures only)*
- data-prism-architecture/pom.xml
- data-prism-connectors-rest/pom.xml
- data-prism-mcp/pom.xml
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/GetEntityContextTool.java *(one Javadoc line)*
- data-prism-orchestration/pom.xml
- data-prism-reidentification/pom.xml
- data-prism-spring-boot-autoconfigure/pom.xml
- pom.xml *(modules and managed versions)*
- .github/workflows/mutation.yml *(the module list)*
- CONTRIBUTING.md *(the module list)*
- docs/architecture.md *(module names and paths only)*
- docs/extending.md *(module names and paths only)*
- docs/faq.md *(module names and paths only)*
- docs/tools.md *(module names and paths only)*
- docs/protect-your-own-api.md *(module names and paths only)*
- docs/conventions.md *(module names and paths only)*
- docs/migration-0.9.md *(created by 281)*
- CHANGELOG.md *(`[Unreleased]` only)*
- docs-site/diagrams/README.md *(paths only)*
- examples/json-sources/NestedResponseWalkthrough.java *(the comment only)*
- docs/plan/design/contract-register.md *(source cells only)*

**Run it alone, with no other worktree open.** It moves 36 main classes, seven vocabulary files and their tests.

## Goal
Thirteen modules are published, and three of them hold 36 source files between them and use no other module but core and annotations. The owner decided on 2026-12-27 to merge them before 0.9.0 if a check supported it. It did, and it has to happen now: after the freeze, removing a Maven coordinate is a breaking change. Move them into `data-prism-core` with their packages unchanged. Ten modules are then published.

## Context
Checked at 0802b63d.
- `validation` (9 files), `pseudonymisation` (9) and `security` (18) depend on core and annotations only. None imports another of the three. Their third-party libraries, `jackson-dataformat-yaml` and `slf4j-api`, are already dependencies of core, so core's dependency list does not grow.
- No file path or resource exists in two of the four modules, so nothing collides. There is no `module-info`.
- Maven enforces two directions today that no architecture rule states: core must not use `validation` or `security`, and the three must not use each other. `CORE_DOES_NOT_DEPEND_ON_OUTER_LAYERS` (`ArchitectureTest.java:465`) names `pseudonymisation` only. After the move an architecture rule is the only guard, so write the rules first.
- The other rules go by package and hold as they are. The frozen lists use class names, so they do not change either.
- `ArchitectureCoverageTest` reads the modules from the root pom.
- After the move `orchestration` depends on core alone, and `connectors-rest` on core and orchestration. Correct the module table to match.

## What an adopter has to do
- Starter and server users: nothing.
- A build that names one of the three coordinates removes it. `data-prism-core` brings the classes. Imports do not change.
- A build that leaves one pinned at 0.8.0 beside core 0.9.0 has two copies of the leak scanner, and the old one may win. The migration page says so, and shows how to find it with `dependency:tree`.

## OD-398-1 (decided, coordinator, 2026-12-27): what merges, and how
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
- Three modules move into core, which takes the published ones from 13 to ten.
- No relocation poms. A build that raises the version of a removed artifact fails to resolve it, which is loud. Relocation would publish three artifacts for ever to save one line.
- **Not merged,** each checked again:
  - `orchestration` into core: adapter authors compile against core, and would then see the fan-out beside the interface they implement. Rule 1 is easier to hold with the module in between.
  - `mcp` with `orchestration`: `connectors-rest` needs orchestration, and would bring in the MCP SDK.
  - `hazelcast` and `reidentification`: both are optional, and `reidentification` apart from the map it opens is boundary 5.
  - `annotations` and `processor`: the processor belongs on the processor path and not on the class path.
  - The starter as a pom without a jar, which was proposed in October: a dependency without `<type>pom</type>` would no longer resolve, so every adopter would have to change it.

## Acceptance
- [ ] AC1 The first commit adds the rules and passes before anything moves: `core`, `audit` and `oversight` use none of the three packages; none of the three uses another; none uses `mcp`, `orchestration`, `connectors`, `hazelcast`, `reidentification` or `spring`. Each rule has a fixture that breaks it.
- [ ] AC2 The move commit only moves: `git diff -M` shows each file as a rename, with no change to its content except one that AC3 needs.
- [ ] AC3 Packages, class names and visibility do not change. No file under `freeze/` or `bean-inventory/`, no golden vector and no characterisation file is in the diff.
- [ ] AC4 The runtime dependency list of `data-prism-core` is the same before and after. So is the set of third-party jars of the server and the starter.
- [ ] AC5 The test count of the whole build is the same before and after, apart from the rules added.
- [ ] AC6 The release build produces ten published modules. The Outcome has the file count before and after.
- [ ] AC7 No file outside `docs/plan`, `docs/pack.md` and the changelog history names a removed artifact, except the migration page.
- [ ] AC8 `docs/architecture.md` has the new module table, says which boundaries are now held by a rule and not by the build, and gives the reason for the merge and for each merge not made.
- [ ] AC9 `docs/migration-0.9.md` has the three points above. `CHANGELOG.md` has a line under Breaking.
- [ ] AC10 In a scratch copy, a use of `validation` from `core.engine`, and of `security` from `validation`, each fail a named rule.
- [ ] AC11 `./mvnw -B verify`, the Docker image build, `docker/smoke/java-runtime-smoke.sh` and the strict docs build pass.

## Checks
- `rules` test — AC1, AC10
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-architecture -am test -Dtest='ArchitectureTest,ArchitectureCoverageTest' -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*ArchitectureTest.xml`
  min-passing: six more than on `main` when the task starts  max-skipped: 0
- `names` command — AC7
  run: `! git grep -n -E 'data-prism-(security|validation|pseudonymisation)' -- . ':!docs/plan' ':!docs/pack.md' ':!CHANGELOG.md' ':!docs/migration-*.md'`
- `release-build` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B -Prelease -Dgpg.skip=true clean verify`
- `read` read — AC2, AC3, AC4, AC5, AC8, AC9
  how: the diff with rename detection, and the Outcome.
- `verify` command — AC11
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Any change to behaviour, any rename, and any clean-up of a moved file.
- Old task files and `HISTORY.md`, which keep the old paths.
