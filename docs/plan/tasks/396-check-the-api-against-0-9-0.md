# 396 — Fail the build when 0.9.x breaks the 0.9.0 API

**Repo:** .
**Release:** 0.9.x, first after publication
**Depends on:** 395 (and 0.9.0 is published to Maven Central)
**Owns:**
- pom.xml *(one plugin and its configuration)*
- .github/workflows/build.yml *(one step, if the normal build cannot carry it)*
- data-prism-architecture/src/test/resources/freeze/api-exceptions.txt *(new)*
- CONTRIBUTING.md *(one section)*

## Goal
The freeze tests compare the source with a list that the same change can edit. Compare the build with the published 0.9.0 jars as well, which nobody can edit.

## Context
Line numbers are at 1ca392c2.
- A binary comparison needs a published baseline, so this cannot land before 0.9.0 is on Central.
- `docs/compatibility.md` and `freeze/spi-signatures.txt` say which types count. Other public classes may change.
- japicmp and Revapi both have Maven plugins. Choose one, and say in the Outcome why.

## Acceptance
- [ ] AC1 The build compares each published module with its 0.9.0 jar and fails on a source or binary break of a covered type.
- [ ] AC2 It does not fail on a change to a type that is not covered, or on an addition.
- [ ] AC3 An intended break needs a line in `api-exceptions.txt` with a reason. An unused line fails the build.
- [ ] AC4 In a scratch copy, a removed method and a new abstract method on a covered type each fail it.
- [ ] AC5 It adds less than a minute to the build and needs no credential.
- [ ] AC6 `CONTRIBUTING.md` says what to do when it fails, and that the baseline moves only with a release.

## Checks
- `verify` command — AC1, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`
- `read` read — AC2, AC3, AC4, AC6
  how: the diff and the Outcome.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Configuration keys, codes, schemas and the audit format, which the freeze lists hold.
