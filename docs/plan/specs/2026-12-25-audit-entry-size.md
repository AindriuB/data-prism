# Audit-entry size (0.9)

Status: approved by the owner on 2026-12-25, with option (a) for OD-AS-1 and OD-AS-2.

One audit entry gets a configurable maximum size. A call whose entry would exceed it
is refused, and a reduced entry that says so is written instead. The audit format
does not change. This fills the second row of `design/contract-register.md` section
6.5 and must land before the 0.9.0 freeze.

Already decided and not reopened: one envelope event plus one event per item for
batch and bulk (OD-B16 (b)); real source names in the audit (D-RM-10, catalog
OD-C11); size-capped segments and keyed chains.

## 1. The gap today

Nothing bounds an entry. It holds one disposition per declared field of every source
(`DefaultContextOrchestrator.java:629-630`). Array elements collapse to `/*`, so the
number of records does not matter, but the number of sources and fields does.
`max-records` and `max-response-size` are checked after the dispositions exist, and
the `DENY` entry then carries all of them. A segment cap does not help: an oversize
record is written whole (`docs/audit.md:181`).

Estimated size, `1024 + sources x (bytes per source name + fields x bytes per
disposition)`. **Nothing here is measured.**

| Fields per source, bytes per disposition | 8 sources (default) | 100 | 500 |
|---|---|---|---|
| 12, 50 | 6 KB | 63 KB | 313 KB |
| 40, 50 | 17 KB | 203 KB | 1.0 MB |
| 200, 150 | 242 KB | 3.0 MB | 15 MB |

What a large entry breaks: a log shipper can cut the line. Filebeat discards what
follows the first 10 MB by default, and `examples/log-shipping/filebeat.yml` does not
change that. Partial writes, locks and fsync only get slower. A stalled listener's
queue is bounded by count (1,024 events), not by bytes. The cap limits that to about
4 GB, so it stays open and is not claimed as fixed.

## 2. Approach (OD-AS-1: (a), owner, 2026-12-25)

- **(a) Keep the format, cap the entry, refuse the call over the cap
  (recommended).** Cost: a new way for a call to fail, after its source reads are
  spent.
- **(b) Compact the disposition map**, for example counts per source. Cost: the
  auditor can no longer say which field got which action, and older verifiers reject
  the new values.
- **(c) Split one event over several chained records.** Cost: a new record version,
  partial sets after a crash, and every consumer has to reassemble events.

(b) and (c) pay a permanent price for sizes nobody has observed. With (a) the format
frozen at 0.9.0 is the one that exists today: record version 3, one disposition per
source and field.

## 3. Contract

| Kind | Name |
|---|---|
| Configuration key | `dataprism.audit.max-entry-size`, default `4MB`, minimum `1MB` |
| Startup code | `INVALID_AUDIT_ENTRY_SIZE` |
| Refusal code | `AUDIT_ENTRY_TOO_LARGE`, audited as `DENY:AUDIT_ENTRY_TOO_LARGE` |
| Audit marker | disposition key `entry`, value `REFUSED:AUDIT_ENTRY_TOO_LARGE` |
| Metric | `dataprism.audit.entry.too_large` |
| Exception | `AuditEntryTooLargeException`, in core's audit package |

The marker already fits the closed disposition grammar, so readers from 0.7 on accept
it. 4 MB is about four times the middle row above at 500 sources. The JSON copy is
estimated at 1.3 times the size when the entry is mostly ASCII. It escapes every other
character, so it can reach two to three times and pass Filebeat's limit. The docs and
the example therefore set `message_max_bytes`, and tell an operator who raises the cap
to raise it too.

Behaviour:

1. `AuditRecorder` measures the native line in UTF-8, newline included, before it calls
   the sink. Over the cap it throws `AuditEntryTooLargeException` (a `RuntimeException`
   that carries the size and the cap), uses no sequence number and poisons nothing. The
   check must not be in a sink: a sink that throws stops all auditing
   (`SegmentedFileAuditSink.java:186-190`). The audit package may not depend on
   `audit.format`, so it counts the bytes itself in a package-private class, and a test
   pins that count to the output of `AuditRecordFormat`. Every constructor therefore
   applies a cap: the existing ones 4 MB, the longest one takes it as a parameter.
2. The orchestrator then writes the reduced entry: every fixed field, `sourceSystems`,
   the keys without a colon (`names`, `catalog`, `link`), every `<source>:<refused>`
   key and the marker. All per-field keys are dropped, never only some of them. The
   reduced entry goes through the same check.
3. If the call was about to be allowed, the decision becomes
   `DENY:AUDIT_ENTRY_TOO_LARGE`. The orchestrator raises a `PrivacyRefusedException`
   with that code, so the caller gets the code and the `correlationId`, and no data. It
   counts as a refused call (`PRIVACY_FAILCLOSED`). `merged:<refused>` is not added: the
   marker says what happened.
4. If the call was already denied, its own code stays and only the marker is added.
5. If the reduced entry cannot be written either, the call answers
   `AUDIT_UNAVAILABLE`, as today.
6. One WARN gives the code, the size, the cap and the `correlationId`, and no values.
7. The orchestrator counts the new metric, once for each reduced entry. Metrics that
   count released links and withheld sources move after the audit write, so a refused
   call counts nothing.

It applies to `get_entity_context`, `compare_entity_sources`, `follow` and each item of
`get_entity_contexts`, where the item gets `outcome: REFUSED` with the code and the
later items run as usual. A `follow_bulk` link event holds a source name and a status
only, so it cannot reach the cap. Any other event over the cap is handled as an audit
write that failed, as today.

An approval is consumed at admission, before the reads. It stays consumed when the call
is refused this way, as it does for `RESPONSE_TOO_LARGE`, and a retry needs a new one.

If the key is set but an application `AuditRecorder` bean replaces the built-in one,
startup refuses with `INVALID_AUDIT_ENTRY_SIZE`: the setting would do nothing.

The refusal comes after the reads, like `RESPONSE_TOO_LARGE`, and the read budget
stays charged. There is no estimate before the reads: it would be inexact for
recursive models and could refuse a call that fits. `docs/operations.md` gives the
formula so that an operator can size `max-sources` against the cap.

## 4. After the freeze (OD-AS-2: (a), owner, 2026-12-25)

May a 1.x minor release add a new audit record version, if every old record still
verifies?

- **(a) Yes, and `docs/audit.md` says so before 0.9.0 (recommended).** It keeps
  compaction or splitting possible if a real deployment needs it.
- **(b) No: the record is fixed until 2.0.** Simpler for anyone who parses it.

## 5. Tests that must exist

- At the cap, one byte under and one byte over, with multi-byte characters.
- An allowed call over the cap returns no data, writes one reduced entry and leaves a
  chain, keyed or not, that verifies.
- A denied call over the cap keeps its code. `follow` does the same as a context call.
- A reduced entry that cannot be written answers `AUDIT_UNAVAILABLE`.
- After a refusal the next call is audited normally.
- An approved call refused this way has consumed its approval, and a retry without a new
  one is refused.
- The recorder's count equals the length of the serialised line plus one, over escaped,
  empty, null and multi-byte values.
- A startup value under 1 MB, an unreadable one, and the key beside a replaced recorder
  are refused.

## 6. Suggested split

1. Core: recorder, exception, metric, and their frozen lists.
2. Orchestration, after 1: the refusal, the marker and the refusal code's `codes.txt`
   line and `docs/tools.md` row.
3. Configuration, after 2: the key, the startup code, its hint in `RefusalGuide`, both
   `docs/configuration.md` rows, the frozen property name and the `codes.txt` line.
4. Prose docs (`audit.md`, `operations.md`, `log-shipping.md`), the Filebeat example,
   the changelog and an end-to-end test, after 3.

Each step adds its own names to the register, and 2 and 3 run one after the other
because both edit `codes.txt`.

## 7. Found on the way, not part of this

- `docs/audit.md:357-358` says a call that cannot be audited answers
  `AUDIT_UNAVAILABLE`. When the call was allowed, the tools answer a generic error
  instead. It still fails closed. This is already an open owner decision in `PLAN.md`
  (the 0.7.1 section).
- The offline verifier loads the whole log into memory, so it cannot check about 2 GB
  or more (`AuditChainVerifier.java:386-417`).
