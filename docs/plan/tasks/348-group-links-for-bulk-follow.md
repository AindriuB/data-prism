# 348 — Let one group link stand for the links of a collection page in `follow_bulk`

**Repo:** .
**Release:** 0.9.0
**Depends on:** 344, 345, 346, 357, 382
**Owns:**
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/EmptySettings.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/EmptySettingRefusalTest.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/link/**
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/link/**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/ResponseSize.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/**
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/bulk/**
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/bulk/**
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/GroupLinkTest.java
- data-prism-mcp/src/main/java/io/github/aindriub/dataprism/mcp/FollowBulkTool.java
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/follow_bulk.input.json
- data-prism-mcp/src/main/resources/io/github/aindriub/dataprism/mcp/schema/get_entity_contexts.output.json
- data-prism-mcp/src/test/java/io/github/aindriub/dataprism/mcp/FollowBulkToolTest.java
- data-prism-mcp/src/test/resources/io/github/aindriub/dataprism/mcp/golden/tools-list.json
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/BulkProperties.java
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java
- data-prism-spring-boot-autoconfigure/src/test/java/io/github/aindriub/dataprism/spring/boot/BatchAndBulkConfigurationTest.java
- data-prism-spring-boot-autoconfigure/src/test/resources/io/github/aindriub/dataprism/spring/boot/frozen-property-names.txt
- data-prism-integration-tests/src/test/java/io/github/aindriub/dataprism/example/http/PiiLogScanTest.java
- data-prism-security/src/main/java/io/github/aindriub/dataprism/security/ToolAdmission.java
- data-prism-security/src/test/java/io/github/aindriub/dataprism/security/ToolAdmissionTest.java
- data-prism-architecture/src/test/resources/freeze/spi-signatures.txt
- docs/configuration.md

## Goal
A model has to copy every link it passes to `follow_bulk`, hundreds of characters each. The owner decided (OD-B14 (c)) that a collection page also carries one group link per target, which stands for the page's links to it. Issue that link, and accept it as `group`.

## OD-348-1 (decided (a), owner, 2026-12-25): where the group link sits in a result, and which results carry one
The design decides the link, its relation byte `0x04` and the input `group`. It gives the link no field in a result, so the register has no name for it, and it says only "next to the per-element links of a collection page". The name freezes at 0.9.0.
- **(a), chosen:** an entry in `_links` with `rel` `group`. `field` is the declared path (`scans[].depot`), and the other fields are those of any link. It is issued wherever two or more links from one collection to one target are, on a first read as on a later page. No new field, and a whole collection is covered from its first result.
- **(b):** a list of its own, `_groupLinks`, in the same results. Clearer to a reader, one more frozen name.
- **(c):** as (a), but only on the page results of `follow`. Smaller, and the first page of every collection has no group link.
- **(d):** leave group links out of 0.9.0. This reopens OD-B14 (c); a link kind is hard to add after the freeze.

The criteria follow (a).

## Context
Line numbers are at 8427d32d.
- 381 refuses a setting that is present but empty, and `EmptySettingRefusalTest` fails for a bound key that is neither in its table (`EmptySettings`) nor in its list of exceptions with a reason. Place `dataprism.bulk.max-group-elements` there.
- 382 changes `ResponseSize` first: the comparison body then has `sources`.
- docs/plan/design/batch-and-bulk-follow.md section 5, "Group links", and section 8 item 23. Decided: OD-B14 (c), OD-B20, OD-B23.
- The design's payload names the target, path, offset, element count, origin key and boundary fingerprint. That is not enough to read the origin: it also needs the origin's label, its entity type, the origin key's namespace, the number of records on the page, and the chained field's namespace with its resolver. This brief adds them. Work out the worst case from the layout constants; it must fit the default `max-length` of 1024.
- `LinkCodec` still refuses to open `GROUP`; 336 opened only the page link.
- `LinkBuilder` issues one link per distinct key toward a target, so the element count is a count of links and not of records.
- `CollectionPages` (340) re-reads an origin and checks the boundary. Use it.

## Acceptance
- [ ] AC1 A group link is issued as OD-348-1 decides, counts toward `max-per-response`, and stands for at most `dataprism.bulk.max-group-elements` links (default 50, at most `max-links`). A page with more has no group link for that target; its element links remain.
- [ ] AC2 `follow_bulk` takes exactly one of `links` and `group`. Both, or neither, is `TOOL_INPUT_INVALID`. A group link in `links`, in `follow` or in `list_sources`, and any other link in `group`, is refused as the wrong tool and not counted by the limiter.
- [ ] AC3 The sealed element count is checked against `max-links` before anything is read: over it, `BULK_TOO_LARGE`.
- [ ] AC4 The origin and the target must both be permitted by the grant of `FOLLOW_BULK`; if not, the group is invalid (`LINK_TARGET_NOT_PERMITTED` in the audit) and nothing is read. The origin is read again (one charged read) through the whole pipeline. A changed boundary record, or another number of elements than was sealed, makes the group invalid: `invalidLinks`, `LINK_ORIGIN_DRIFT` in the audit, nothing followed.
- [ ] AC5 For the same page and target, the counts and exceptions equal those of `follow_bulk` on the element links.
- [ ] AC6 The drill-in link of an exception is the element link its page would have carried, one step, expiring no later than the group link.
- [ ] AC7 The group has its own audit event, with the origin as `name:status`, and each element has one. No event, log line or metric holds a link, a key or a count. The shared HTTP run of 346 uses a group link and its scans still pass.
- [ ] AC8 The caller's rate limit is charged for the elements, not for one link (OD-B10 (a)). The count is known only once the link is open, so admission takes one permit, and the rest is taken before the origin is read, through a charge-only method on `ToolAdmission` that the tool hands to the orchestrator as a function. It repeats no pause check and consumes no approval. A refusal there is `CALLER_RATE_LIMITED` for the whole call.
- [ ] AC9 The worst-case group link is computed by a test and is at most 1024 characters. A link over a lower configured `max-length` is not issued.
- [ ] AC10 `dataprism.bulk.max-group-elements` binds, refuses a bad value with `INVALID_BULK_SETTING`, and has its row in `docs/configuration.md`. The frozen lists gain only that key and the one `ToolAdmission` method, and the golden file only `group` and the new `rel` value.
- [ ] AC11 `./mvnw -B verify` passes.

## Checks
The counts for existing classes start from their test methods at 8427d32d, or from the task that adds the class.
- `group` test — AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC9
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=GroupLinkTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*GroupLinkTest.xml`
  min-passing: 18  max-skipped: 0
- `tool` test — AC2, AC8
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-mcp -am test -Dtest=FollowBulkToolTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-mcp/target/surefire-reports/TEST-*FollowBulkToolTest.xml`
  min-passing: 21  max-skipped: 0
- `lists` read — AC7, AC10
  how: the lists, the golden file and the scan's scenario hold only the additions named.
- `verify` command — AC11
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- A group link for a whole collection (OD-B23 (c) was not chosen).
- Audit-entry size: designed separately (355 to 357).
