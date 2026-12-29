# 337 — Charge the caller rate limit for a number of items in one step

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/oversight/CallerRateLimiter.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/oversight/InMemoryCallerRateLimiter.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/oversight/OversightSpisTest.java
- data-prism-hazelcast/src/main/java/io/github/aindriub/dataprism/hazelcast/HazelcastCallerRateLimiter.java
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/WeightedCallerRateTest.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/ToolAdmission.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/ToolAdmissionTest.java
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt

## Goal
A batch of 16 items and a bulk follow of 100 links must use 16 and 100 of the caller's allowance, not one (OD-B10 (a)). The limiter can only take one. Give the limiter and the admission step a number of permits, taken all together or not at all.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md, OD-B10, says the limiter "may not support" a number of tokens. It does not: `CallerRateLimiter.tryAcquire` has no such argument.
- `HazelcastCallerRateLimiter.AcquireWithinWindow` runs under the caller's key lock and refuses when `count >= limit`. It moves the count and the expiry in one entry step; keep that.
- `ToolAdmission.admit` (:48) checks the pauses, then the rate limit, then the approval. That order stays.
- `CallerRateLimiter` is an interface a deployer may implement. A new abstract method would break one, so the new form is a `default`. `spi-signatures.txt` pins it.

## Acceptance
- [ ] AC1 `CallerRateLimiter` has a `default` method that takes a positive number of permits. The default passes one permit to the existing method and refuses any larger number: an implementation that cannot count several refuses, it never undercharges.
- [ ] AC2 The in-memory and the Hazelcast limiter take n permits in one step when `count + n <= limit`. Otherwise they take none, and a later smaller request that fits still succeeds.
- [ ] AC3 Two members that share the cluster cannot together take more than the limit when both ask for several permits at once.
- [ ] AC4 A number of permits above the limit is always refused. `count + n` cannot overflow. Zero or a negative number throws `IllegalArgumentException`.
- [ ] AC5 `ToolAdmission.admit` has a form with a number of permits. It refuses with `CALLER_RATE_LIMITED` when they do not fit, and is otherwise the same call: same pauses, same approval step, same codes when the state fails. The existing form behaves as one permit.
- [ ] AC6 With no caller limit configured, any positive number is admitted.
- [ ] AC7 `spi-signatures.txt` gains exactly the two new signatures.
- [ ] AC8 In a scratch copy each mutation fails a named test: take what fits instead of nothing; `<` for `<=`; the default method admitting several permits for the price of one.
- [ ] AC9 `./mvnw -B verify` passes.

## Checks
The counts for existing classes start from their test methods at 8427d32d, or from the task that adds the class.
- `spi` test — AC1, AC2, AC4
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=OversightSpisTest`
  report: `data-prism-core/target/surefire-reports/TEST-*OversightSpisTest.xml`
  min-passing: 12  max-skipped: 0
- `cluster` test — AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-hazelcast -am test -Dtest=WeightedCallerRateTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*WeightedCallerRateTest.xml`
  min-passing: 4  max-skipped: 0
- `admission` test — AC5, AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-security -am test -Dtest=ToolAdmissionTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-security/target/surefire-reports/TEST-*ToolAdmissionTest.xml`
  min-passing: 27  max-skipped: 0
- `spi-diff` read — AC7, AC8
  how: the diff of `spi-signatures.txt` holds two added lines and no other change; the Outcome names the failing test of each mutation.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.
- The Hazelcast tests share ports: run no other Hazelcast build at the same time.

## Out of scope
- The tools that pass more than one permit: 342 and 344.
- `ToolCalls.admit` in `data-prism-mcp`: 342.
- Any change to the limit, the window or their configuration keys.

## Outcome

Landed 2026-12-29, verified at `f7277262`. One code review at high effort, clean, with no fix round; acceptance is approved. The whole verify ran 7,063 tests with 0 failed and 42 skipped at the head.

`CallerRateLimiter` has a `default tryAcquire` with a number of permits, and `ToolAdmission.admit` a form with one. Both shipped limiters take all the permits in one step or none. The permits are the last parameter of both new forms. The default passes one permit on and refuses a larger number. `admit` with zero or fewer permits throws `IllegalArgumentException` before the pauses are checked, with or without a limit.

Limits:

- No caller asks for more than one permit until 342 and 344.
- In a cluster of 0.8 and 0.9 members, a 0.8 member that runs a 0.9 request charges one permit whatever the count, and a request from a 0.8 member carries no count and is charged as one (f-p1da). No page promises that such a mix works. `docs/multiple-instances.md` says old and new members must not run together, but nothing refuses it.
- A `ToolAdmission` subclass that overrides only the four-argument `admit` is not asked for a call with several permits (f-knng). 342 and 344 say so in the migration line and move the test doubles in `data-prism-mcp`.
- f-9wag (NOTE): one test of `WeightedCallerRateTest` covers two behaviours; both are asserted.

Mutations (AC8), each in a scratch copy, and the tests each failed:

- Take what fits, in both limiters: `OversightSpisTest.severalPermitsAreTakenTogetherOrNotAtAll`, `WeightedCallerRateTest.severalPermitsAreTakenTogetherOrNotAtAll` and `twoMembersAskingAtOnceCannotTogetherPassTheLimit`, and `ToolAdmissionTest.severalPermitsAreChargedTogetherOrNotAtAll`.
- `<` for `<=` in both limiters: `OversightSpisTest.rateLimiterWindows`, `WeightedCallerRateTest.severalPermitsAreTakenTogetherOrNotAtAll` and `ToolAdmissionTest.callerRateLimit`, among others.
- The default admits several for one: `OversightSpisTest.theDefaultRefusesSeveralPermitsWithoutCharging`.

Changelog line for 281: `CallerRateLimiter` gains a `default tryAcquire` with a number of permits, and `ToolAdmission.admit` a form with one; both shipped limiters take them all or none.

Migration lines for 281 and 394: a deployer's `CallerRateLimiter` that does not override the new method refuses any call that asks for more than one permit. Stop every 0.8 member before you start 0.9.
