# 355 — Refuse an audit entry over a maximum size in the recorder

**Repo:** .
**Release:** 0.9.0
**Depends on:** 350
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/audit/AuditRecorder.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/audit/AuditEntryTooLargeException.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/audit/AuditEntrySize.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/metrics/Metric.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/audit/AuditRecorderTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/audit/AuditEntrySizeTest.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/metrics/PrivacyMetricsTest.java
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt
- data-prism-architecture/src/test/resources/freeze/enums.txt *(added 2026-12-27: it lists the metric names; the new metric only)*
- docs/plan/design/contract-register.md

## Goal
Nothing bounds an audit entry: it holds one disposition per declared field of every source. Give the recorder a cap that it checks before it writes, so that a caller can record something smaller instead. 356 uses it.

## Context
Line numbers are at 8427d32d.
- docs/plan/specs/2026-12-25-audit-entry-size.md sections 1 to 3. Decided: OD-AS-1 (a). The format does not change: record version 3.
- `AuditRecorder.record` (:187) takes a sequence number, builds the event twice (the second time with its hash) and calls the sink at :222. A failed draft gives the number back (:210).
- The check cannot be in a sink: a sink that throws poisons `SegmentedFileAuditSink` and stops all auditing.
- `ArchitectureTest.auditContractDoesNotDependOnItsSubpackages` (:1077) forbids `audit` to use `audit.format`. So the package counts the bytes itself, in the package-private `AuditEntrySize`, and a test compares it with `AuditRecordFormat.serialize`. The test class may use both.
- `FileAuditSink` writes `line.getBytes(UTF_8)` plus a newline (:176). An unpaired surrogate becomes one byte there. Count what it writes.
- The three public constructors are pinned in `spi-signatures.txt`. `AuditWiring` calls the longest.

## Contract
| Name | Rule |
|---|---|
| cap | the native line in UTF-8, newline included; an entry of exactly the cap is written |
| existing constructors | a cap of 4 MB (4 x 1024 x 1024 bytes) |
| new constructor | the six arguments of the longest one, then the cap in bytes; not positive throws `IllegalArgumentException` |
| `AuditEntryTooLargeException` | a `RuntimeException` with the size and the cap; its message holds only these |
| metric | `AUDIT_ENTRY_TOO_LARGE`, `dataprism.audit.entry.too_large`, counted by 356 |

## Acceptance
- [ ] AC1 An entry one byte under the cap and one of exactly the cap are written. One byte over is refused with the exception. Each with multi-byte characters in a value.
- [ ] AC2 The count equals the UTF-8 length of the serialised line plus one: a property test over escaped, empty, null and multi-byte values, unpaired surrogates, empty sets and sets with an empty string, with and without dispositions.
- [ ] AC3 A refused entry reaches no sink and no listener, takes no sequence number and does not move the chain head. The next entry is written with the number and the previous hash that the refused one would have had, and the file verifies, keyed and unkeyed.
- [ ] AC4 The recorder checks the event as it would be written, its hash and sequence number included.
- [ ] AC5 Every existing constructor refuses an entry over 4 MB.
- [ ] AC6 A recorder that refuses because of a failed checkpoint still answers with that failure first.
- [ ] AC7 The exception's text and `toString` hold no field of the entry.
- [ ] AC8 `PrivacyMetricsTest` expects the one new metric. `spi-signatures.txt` gains the constructor and the lines of the exception, and loses none. The register has the exception, the constructor and the metric.
- [ ] AC9 In a scratch copy each mutation fails a named test: `>=` for `>`; characters counted instead of bytes; the newline left out; the sequence number kept after a refusal.
- [ ] AC10 `./mvnw -B verify` passes.

## Checks
The counts for existing classes start from their test methods at 8427d32d.
- `size` test — AC1, AC2, AC4, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=AuditEntrySizeTest`
  report: `data-prism-core/target/surefire-reports/TEST-*AuditEntrySizeTest.xml`
  min-passing: 8  max-skipped: 0
- `recorder` test — AC3, AC5, AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=AuditRecorderTest`
  report: `data-prism-core/target/surefire-reports/TEST-*AuditRecorderTest.xml`
  min-passing: 21  max-skipped: 0
- `metric` test — AC8
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=PrivacyMetricsTest`
  report: `data-prism-core/target/surefire-reports/TEST-*PrivacyMetricsTest.xml`
  min-passing: 4  max-skipped: 0
- `lists` read — AC8, AC9
  how: the lists hold only the additions named; the Outcome names the failing test of each mutation.
- `verify` command — AC10
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The reduced entry, the refusal of the call and the count of the metric: 356. The configuration key: 357. The pages: 359.
- Any change to the record format, the hash or a sink.

## Outcome
Landed 2026-12-28 as merge `dabc9860`, verified at `5de1fb98`. The whole verify ran 6,875 tests with 0 failed and 42 skipped. One clean code review, no fix round, and acceptance approved.

`AuditRecorder` refuses an entry whose line is over its cap (4 MB unless given) before the sink, and keeps no sequence number. A cap that is not positive is refused before the BOOT checkpoint. `AuditEntryTooLargeException` has `size()` and `cap()` as `long` and a package-private constructor, so only the recorder builds it. Its message has no code literal; 356 adds `AUDIT_ENTRY_TOO_LARGE` to `codes.txt`.

Mutations in a scratch copy, each failing named tests:

| Mutation | Failing tests |
|---|---|
| `>=` for `>` | `AuditEntrySizeTest.atAndUnderTheCapIsWritten` |
| characters counted instead of bytes | `AuditEntrySizeTest.multiByteAndUnpairedSurrogates`, `randomValues` |
| newline left out | `AuditEntrySizeTest.randomValues`, `nullAndEmptyValues` |
| sequence number kept after a refusal | `AuditRecorderTest.refusedEntryLeavesNoTrace` |
| draft (no hash) measured, an extra one | `AuditEntrySizeTest.oneByteOverTheCapIsRefused` |

Changelog line (281): An audit entry whose line would exceed 4 MB is refused by AuditRecorder with AuditEntryTooLargeException, and nothing is written for it.

Follow-up: f-y6rd (P3), a stray blank line among the imports of `AuditRecorderTest`.
