# 374 — Refuse a case id that contains `|`, so that two scopes can never share a pseudonym

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/ScopeResolver.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/ScopeResolverTest.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/model/PrivacyContext.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/model/PrivacyContextTest.java
- data-prism-architecture/src/test/resources/freeze/codes.txt
- docs/tools.md

## Goal
A pseudonym is an HMAC over `scopeId|subjectId|namespace|version`, joined without escaping. Scope `case:A` with subject `B|C` and scope `case:A|B` with subject `C` give the same name and tag, which breaks the promise that nothing correlates between scopes. Refuse `|` in a scope id. With none there, the first `|` always ends the scope. Refuse a lone surrogate too (amended 2026-12-26): the input is encoded as UTF-8, which turns one into `?`, so scope `case:A` plus a lone surrogate and scope `case:A?` also gave the same name and tag. With both refused, no two scopes can share an input, and no pseudonym of an accepted scope changes.

## Context
Line numbers are at 9677afd4.
- `HmacSyntheticGenerator.java:72` and `HmacValueTokenSource.java:66` build the input. Reproduced on 2026-12-26 with the real generator.
- `ScopeResolver.resolve` (:80) builds the only scope id a tool call uses, `"case:" + caseId` (:128). Its refusals carry a code and never a value.
- `PrivacyContext` (:22) already refuses a blank scope id. An embedder can build one without `ScopeResolver`, so the rule belongs there too.
- A lone surrogate is a UTF-16 surrogate code unit without its partner: a high one not followed by a low one, or a low one not preceded by a high one. A JSON escape in the token's case claim can carry one. A complete pair, such as an emoji, is an ordinary character and stays allowed.
- A subject id may contain `|`, and stays allowed. `ScopeResolver` never sees one.

## Acceptance
- [ ] AC1 `ScopeResolver.resolve` refuses a caller whose case id contains `|` or a lone surrogate with `SecurityRefusedException`, code `INVALID_CASE`. The message holds neither the case id nor any part of it.
- [ ] AC2 The refusal comes after the token-expiry, authorisation and purpose refusals, whose codes still win, and before the `CaseAuthorizer` is asked.
- [ ] AC3 `new PrivacyContext(..)` refuses a scope id that contains `|` or a lone surrogate with an `IllegalArgumentException` that does not quote it.
- [ ] AC4 A case id with any other character (space, `:`, `/`, `?`, non-ASCII, a complete surrogate pair) resolves as before. Nothing that reads a subject id is in the diff.
- [ ] AC5 The golden-vector files, `HmacSyntheticGenerator` and `HmacValueTokenSource` are not in the diff.
- [ ] AC6 `codes.txt` gains only `call INVALID_CASE`, and `docs/tools.md` has its row beside `MISSING_CASE`, which names both reasons.
- [ ] AC7 In a scratch copy, removing either refusal in either place fails a named test.
- [ ] AC8 `./mvnw -B verify` passes.

## Checks
- `resolver` test — AC1, AC2, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-security -am test -Dtest=ScopeResolverTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*ScopeResolverTest.xml`
  min-passing: 19  max-skipped: 0
- `context` test — AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core -am test -Dtest=PrivacyContextTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*PrivacyContextTest.xml`
  min-passing: 2  max-skipped: 0
- `diff` read — AC5, AC6, AC7
  how: the diff holds none of the files AC5 names; the Outcome names the test each mutation failed.
- `verify` command — AC8
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Escaping or length-prefixing the HMAC input. It would change every pseudonym and needs a new algorithm version.
- `contract-register.md`: 375 adds the row for `INVALID_CASE`. The changelog and migration lines: put them in the Outcome for 281. A deployment whose case ids contain `|` is refused from 0.9.

## Amendments
- 2026-12-26, owner decision (a) on review finding f-hamh: a lone surrogate in a case id or scope id is refused as well, with the same code. It changes the Goal, AC1, AC3, AC4, AC6 and AC7. It follows the owner's choice for subjects in 328: refuse, do not re-encode.

## Outcome

Landed on 2026-12-26 as merge `46ed7ca0`, verified at `0a61f23b`. A case id that contains `|` or a lone surrogate is refused with `INVALID_CASE`, and `PrivacyContext` refuses such a scope id. No pseudonym of an accepted scope changes.

**Verification.** A full `verify` in four parts: 6,630 tests, 0 failed, 42 skipped. One fix round, after the owner's decision (a) on f-hamh added the lone surrogate.

**Mutations**, each in a scratch copy, each failing one test:

| Refusal removed | Failed test |
|---|---|
| resolver, `\|` | `ScopeResolverTest.delimiterInCaseIdIsRefused` |
| resolver, surrogate | `ScopeResolverTest.loneSurrogateInCaseIdIsRefused` |
| `PrivacyContext`, `\|` | `PrivacyContextTest.delimiterInScopeIdIsRefused` |
| `PrivacyContext`, surrogate | `PrivacyContextTest.loneSurrogateInScopeIdIsRefused` |

**For 281.** Changelog, Breaking: a case id containing `|` or a lone surrogate is now refused with `INVALID_CASE`, and a `PrivacyContext` scope id containing either throws `IllegalArgumentException`; two such scopes could share a pseudonym. Migration: remove `|` and lone surrogates from case ids before upgrading to 0.9; no pseudonym of any other case id changes.

**Limits.** f-50rv (P3): AC4 names `?` as an allowed character, but no test holds it.
