# 336 — Seal and open the collection page link, and answer a lock check without a link

**Repo:** .
**Release:** 0.9.0
**Depends on:** none
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/link/**
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/link/**

## Goal
A truncated collection continues through a sealed page link (relation byte `0x03`), and a bulk follow must know whether a caller is locked before it looks at any link. Neither exists: 0.8 reserves the byte and refuses to open it. Add the payload, its seal and open, the record fingerprint, and a lock-only answer on the gate. Nothing issues or accepts the link yet; 340 and 343 do.

## Context
Line numbers are at 8427d32d.
- docs/plan/design/batch-and-bulk-follow.md section 3.2 — the mechanism and the size arithmetic. Decided: OD-B12 (re-read and slice, never truncate without a `next`; default `max-length` 1024).
- `LinkPayload` is sealed over `FollowPayload` and `CatalogPagePayload`. Follow the shape of the second: checked in the constructor, arrays cloned, `toString` redacted.
- `LinkCodec.open` refuses `COLLECTION_PAGE` and `GROUP` whatever the caller accepts (the `relationAccepted` line). Only `COLLECTION_PAGE` becomes openable here. `GROUP` stays closed until 348.
- `LinkCodec.sealDetailed` puts the target in the header only for a `FollowPayload`, with the omit reasons `TARGET_TOO_LONG` and `KEY_TOO_LONG`. The page link needs all three.
- `LinkKeys.ScopeKeys` already has a 12-byte `fingerprint(byte[])` for ordering keys. Each MAC purpose has its own first item (`CATALOG_TAG_LABEL`), so a record fingerprint needs a label of its own.
- `LinkAttemptGate.open` reads the lock first. `LinkArchitectureTest` allows no other way to open a link or reach the limiter.

## Contract
| Payload field | Rule |
|---|---|
| target | the source label, in the header, 1 to 64 bytes |
| entity type | 1 to 64 bytes |
| key | 1 to 256 bytes, padded to a 64-byte bucket as the chained key is |
| key namespace | 0 to 32 bytes. Empty means a root read: the key is the caller's `subjectId`, still to be expanded by the identity resolver. Otherwise the key is read as it is in that namespace |
| collection path | 1 to 64 bytes, the concrete indexed path |
| offset | 0 to 2^31 - 1 |
| boundary fingerprint | 12 bytes, or all zero when there is no boundary record |
| page records | 1 to 65535 |

The empty namespace is this brief's addition: the design seals "the root `subjectId`" and does not say how a reader tells it from a chained key.

## Acceptance
- [ ] AC1 A `CollectionPagePayload` sealed for a scope, caller and expiry opens to an equal value when the caller accepts `COLLECTION_PAGE`. An open that accepts only `DIRECT` and `TRANSLATED`, or only `CATALOG_PAGE`, refuses it with `WRONG_TOOL`, not counted.
- [ ] AC2 It is refused in another scope, for another principal while the caller is bound, after its expiry, and with any one byte of the header changed. Each of the seven associated-data items has its own test row.
- [ ] AC3 The worst case, computed from the `LinkLayout` constants, is 576 bytes and 768 characters. A link of exactly `max-length` is issued. One longer is omitted as `TOO_LONG`, a target over 64 bytes as `TARGET_TOO_LONG`, a key over 256 bytes as `KEY_TOO_LONG`.
- [ ] AC4 A payload with a trailing byte, a non-zero padding byte, or a length over its cap does not parse: `MALFORMED`, not counted.
- [ ] AC5 A `GROUP` link is still never opened.
- [ ] AC6 `ScopeKeys` has a record fingerprint of 12 bytes that differs from `fingerprint` of the same input, between two scopes, and between two inputs.
- [ ] AC7 The gate has a lock-only method. It answers "not locked", or the same `Refusal` that `open` gives for `LOCKED` and for `LIMITER_UNAVAILABLE`. It records no failure and opens nothing. A binding with no usable attempt subject is refused as `open` refuses it.
- [ ] AC8 No `toString`, exception message or log line of the new code holds a token, a key, a path or a label.
- [ ] AC9 The known-answer vectors for relations `0x00` to `0x02` are unchanged, and one for `0x03` is added.
- [ ] AC10 In a scratch copy each mutation fails a named test: the relation left out of the associated data; `WRONG_TOOL` counted; the record fingerprint under the ordering label; the lock-only method recording a failure.
- [ ] AC11 `./mvnw -B verify` passes, `LinkArchitectureTest` and the freeze tests unchanged.

## Checks
- `payload` test — AC1, AC2, AC3, AC4, AC5, AC8, AC9
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=CollectionPageLinkTest`
  report: `data-prism-core/target/surefire-reports/TEST-*CollectionPageLinkTest.xml`
  min-passing: 20  max-skipped: 0
- `gate` test — AC6, AC7
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core test -Dtest=LinkLockCheckTest`
  report: `data-prism-core/target/surefire-reports/TEST-*LinkLockCheckTest.xml`
  min-passing: 6  max-skipped: 0
- `mutations` read — AC10
  how: the Outcome names, for each mutation, the test that failed.
- `verify` command — AC11
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The group link payload (`0x04`): 348.
- Issuing or following a page link (340), and the lock check's caller (343).
- A new `LinkReason`. `ORIGIN_DRIFT` exists and is unused until 340.

## Outcome

Landed on 2026-12-26 as merge `fa34792c`, verified at `1d605d1b`. Core can seal and open a collection page link (relation `0x03`), `ScopeKeys.recordFingerprint` gives a 12-byte fingerprint of a record under its own label, and `LinkAttemptGate.lockRefusal` answers whether a caller is locked without recording a failure or opening a link. Nothing issues or follows a page link yet: 340 and 343 do. A `GROUP` link is still never opened (348).

**Verification.** One code review, clean, with no fix round; acceptance approved. A full `verify` in parts: 6,776 tests, 0 failures, 1 error, 42 skipped (39 of them the Hazelcast spikes that run on an upgrade only). The error was the accepted local `FreePorts` flake in `HazelcastReservationTest`, which passed alone. 336 and 350 were not verified together. The `payload` and `gate` checks name `-pl data-prism-core` without `-am`; offline they need `-am -Dsurefire.failIfNoSpecifiedTests=false`.

**Mutations**, each in a scratch copy:

| Mutation | Failed tests |
|---|---|
| leave the relation out of the associated data | `CollectionPageLinkTest.eachAssociatedDataItemIsAuthenticated` (relation row) and `theKnownAnswerForACollectionPageLinkIsPinned` |
| count `WRONG_TOOL` | `CollectionPageLinkTest.anotherAcceptedSetIsWrongToolAndNotCounted` |
| record fingerprint under the ordering label | `LinkLockCheckTest.theRecordFingerprintIsItsOwnLabelledMac` |
| the lock-only method records a failure | `LinkLockCheckTest.repeatedLockChecksNeverLockACaller` and `anUnlockedCallerIsNotRefused` |

**For 281.** Changelog: core can seal and open a collection page link; nothing issues or accepts it yet. No migration.

**Limits.**

- The `0x03` known answer is pinned in `CollectionPageLinkTest`, not in `link/vectors.properties`, which is outside `Owns`.
- The `max-length` floor stays 616 and the worst-case page link is 768 characters, so a configured `max-length` under 768 omits such a link as `TOO_LONG` (noted in the brief of 340).
- f-fcgg (NOTE): `design/sealed-links.md` had no row for the record fingerprint label; this record added it.
