# 322 — HTTP guard and load-test follow-ups deferred to 0.9

**Repo:** `.`
**Release:** 0.9.0
**Depends on:** 344, 362, 365
**Owns:**
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/HttpInboundGuard.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/DataPrismMcpServer.java
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/HttpInboundGuardTest.java
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/HttpParseErrorLeakTest.java
- load-test/src/main/java/io/github/aindriub/dataprism/loadtest/SourceStatuses.java
- load-test/src/test/java/**

## Goal
Split on 2026-12-26. The flakes went to 364, 365 and 370. What is left is the review follow-ups on the HTTP guard, and one stale status in the load test. None of them blocks a release.

## Where each row went
| Row | Now |
|---|---|
| 404 at `refused:152` | 365, which makes the next failure explain itself |
| 267-8: names written out in `HttpParseErrorLeakTest` | 365 |
| Stdio tests that read the real `System.in` | 365 |
| `PiiLogScanTest` and start-up timings | 365 |
| 303: the stale card is never asserted | 364 |
| 303: `aSecondWrapperUsesTheSameMainDocument…` waits on the wrong thing | 364 |
| 20 s start wait in `ConfiguredJsonSourcesPackagingIT` | 370, with the same wait in `ServerPackagingIT` |
| 267-6, 267-9, 267-10, `GUARD_MAPPERS`, 14b (d) | here |
| 264-4 / 267-4, 264-5, 267-5 | here, as decisions still to make |

## Acceptance
- [ ] AC1 `classify` returns a `Verdict` record, and the mapper lives in `HttpTransport` without changing the record's public components (267-10, `GUARD_MAPPERS`).
- [ ] AC2 The forced-reuse test proves that the socket was reused, or is deleted in favour of the raw-socket test (267-6).
- [ ] AC3 Each test in `HttpInboundGuardTest` proves one behaviour (267-9).
- [ ] AC4 The load test no longer lists `SKIPPED_OVER_LIMIT` (14b (d)).
- [ ] AC5 The Outcome gives a recommendation for each open decision below. No behaviour changes without the owner's answer.
- [ ] AC6 `./mvnw -B verify` and `load-test/run.sh --build-only` pass.

## Open decisions
| Row | Recommendation today |
|---|---|
| 264-4 / 267-4: the guard refuses before the SDK's 503, 415 and 404 checks | accept: only malformed requests are affected, and the answer is still a refusal |
| 264-5: other handlers keep the 500 | accept: the stack trace is already gone, and the session survives |
| 267-5: every POST is parsed twice | measure first: it is bounded by the 16 MiB cap |

## Checks
- `guard` test — AC1, AC2, AC3
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=HttpInboundGuardTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*HttpInboundGuardTest.xml`
  min-passing: 16  max-skipped: 0
- `rows` read — AC4, AC5
  how: the diff and the Outcome.
- `verify` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Out of scope
- Direct `transportProvider()` mounts in the four residual tests (accepted residual, 305).
