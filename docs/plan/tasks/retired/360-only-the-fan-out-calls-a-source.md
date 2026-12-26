# 360 — Fail the build when anything but the fan-out calls a source adapter

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/SourceCallArchitectureTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ArchitectureTest.java

## Goal
Rule 1 of `CLAUDE.md` says that no path from a source adapter to the MCP layer may bypass the privacy engine. The architecture tests stop MCP code from using an adapter *implementation*, but not from calling the `DataSourceAdapter` interface it can already see in core. An MCP, autoconfigure or server class that is handed an adapter and calls `fetch` breaks no rule today. Add the rule. Also make three existing rules fail when the method they name no longer exists.

## Context
Line numbers are at 8427d32d.
- `ArchitectureTest.java:519` forbids `mcp` from depending on `connectors` and `example` packages. `CatalogArchitectureTest.java` restricts adapter implementations, and has a test that a dependency on the interface alone passes. Leave both as they are.
- `fetch` has two callers in main code: `SourceFanOut.java:684` and `ConfiguredJsonDataSourceAdapter.java:59`, which passes its own delegate's answer on. No others may be added without editing the rule.
- `onlyTheseOpen` (`ArchitectureTest.java:811`) shows how to match a call or a method reference through `JavaAccess`, and `theSealPackageExemption…` how to match a nested class by its top-level name.
- A call through a subtype has the subtype as its target owner, so match on "assignable to `DataSourceAdapter`" and the method name, not on the owner's name alone.
- Three rules match by name and pass when nothing matches: `IdentityMaps.subjectOf` (:834), `Sealer.open` (:835), and `Sealer.Builder` `salt` and `initialCounter` (:949). `ServingInstanceArchitectureTest` and `LinkArchitectureTest` already check that the methods they name exist.

## Acceptance
- [ ] AC1 Only `SourceFanOut` and `ConfiguredJsonDataSourceAdapter`, their nested classes included, may call or reference `fetch` on `DataSourceAdapter` or any type assignable to it. The rule covers every main class that `ModuleGraph` imports.
- [ ] AC2 The rule fails for a fixture that calls `fetch` on the interface, one that calls it on an implementing class, and one that passes `adapter::fetch`. The message names the offending class.
- [ ] AC3 The rule cannot pass by matching nothing: the test asserts that both allowed callers are found calling `fetch`.
- [ ] AC4 For each of the four methods in the three name-matched rules, a test asserts that the real class declares it. For `subjectOf` and `open` it also asserts that at least one allowed caller calls it.
- [ ] AC5 In a scratch copy each mutation fails a named test: a class in `data-prism-mcp` that calls `fetch`; `IdentityMaps.subjectOf` renamed together with its callers; the rule matching the interface as owner only.
- [ ] AC6 No main source file is in the diff, and `./mvnw -B verify` passes.

## Checks
- `rule` test — AC1, AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-architecture -am test -Dtest=SourceCallArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*.xml`
  min-passing: 5  max-skipped: 0
- `named-methods` test — AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-architecture -am test -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-architecture/target/surefire-reports/TEST-*.xml`
  min-passing: 54  max-skipped: 0
- `mutations` read — AC5
  how: the Outcome names, for each mutation, the test that failed.
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Sharing one import of the class graph between the architecture tests: 371.
- Any change to who may call a source. If the rule finds a third caller, stop and report it.

## Outcome

Landed on 2026-12-26 as merge `7d69922e`, verified at `62f648f2`. The architecture tests now fail when a main class other than `SourceFanOut` or `ConfiguredJsonDataSourceAdapter`, their nested classes included, calls or references `fetch` on `DataSourceAdapter` or a type assignable to it. The three name-matched rules now have tests that the methods they name are declared. No third caller of `fetch` was found, and no main source file changed.

The rule ignores accesses from compiler-written bridge methods, because each generic adapter's bridge calls its own `fetch`. It is an architecture test: it covers the main classes that `ModuleGraph` imports in this repository, not an adopter's own code.

**Verification.** A full `verify` at `62f648f2`, run in four parts: 6,604 tests, 0 failed, 3 skipped. The code review was clean in the first round, with one note that needed no action (f-1ghq).

**Mutations**, each in its own scratch copy of `62f648f2`.

| Mutation | Tests that failed |
|---|---|
| A class in `data-prism-mcp` calls `DataSourceAdapter.fetch` | `SourceCallArchitectureTest.onlyTheFanOutCallsASource`, `bothAllowedCallersAreSeenCallingFetch` |
| `IdentityMaps.subjectOf` renamed with its caller | `ArchitectureTest.theSubjectOfRuleNamesAMethodThatIsDeclaredAndCalled` |
| The rule matches the interface as owner only | `SourceCallArchitectureTest.ruleCatchesACallOnAnImplementingClass`, `bothAllowedCallersAreSeenCallingFetch` |
