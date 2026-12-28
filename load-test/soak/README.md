# Soak scaffolding (task 263, Part A)

What is here, and what is not. Running the soaks is the owner's job on a dedicated host (Part B of
`docs/plan/tasks/retired/263-*.md`); nothing here is evidence by itself.

| File | What it is |
|---|---|
| `soak-single-node.json` | 100 sources, 4 calls a second for 8 hours, links enabled, the `mix` below (direct, translated and invalid-link follows), two slow sources against a 1 s per-source timeout, a 15,000-subject pool against a read budget of 300 (the budget counts source reads, so 3 calls of 100 sources per subject per scope) |
| `soak-three-member.json` | The context, `list_sources` and `describe_source` mix for 4 hours, without any `follow` (a joining member refuses links), through the overlay's load balancer: its `target` names the endpoint, so the driver starts no server, no sources and sets no limits; see "The three-member run" |
| `compose.soak.yaml` | Overlay on `docker/multi-instance/compose.yaml`: three members, a load balancer, trusted network, private member interface, links off, no link key |
| `common.sh` | Helpers the scripts source |
| `build-images.sh` | Builds the four data-prism images from one snapshot of the checkout, tags them by its hash, writes the stamp |
| `heap-after-gc.sh` | Each member's heap after collection, per hour, from its GC log; see "Member heap" |
| `member-image-id.sh` | Prints the build identity the three members run now; `unknown` and exit 1 when it cannot read it |
| `fault-*.sh`, `probe-startup-refusals.sh` | The Part B faults and the AC3 startup probes |
| `capture-member-port.sh` | Member-port capture for one transport profile |
| `link-timing.sh` | `LinkTimingSoakTest` with `-Ddataprism.timing=true` |

## The build rule and provenance

Build first, then bring up from the stamp. `build-images.sh` snapshots the checkout (`git ls-files -co
--exclude-standard`, so ignored paths never enter), hashes the snapshot's paths, contents and file modes, and builds the four
data-prism images (server, issuer, fixtures, certs-init) once with their existing Dockerfiles, tagged
`data-prism-soak-<image>:<12 hex of the hash>`. A tag that exists is reused (same content); its commit and dirty labels are rewritten, with a label-only layer, when they are not this run's. It writes
`load-test/results/soak-images.stamp` (git-ignored): the tag, the four image IDs, the hash, the commit and `dirty`.
`dirty` is derived from the copied snapshot compared with HEAD, so an edit after a status read and a `--skip-worktree` file both count. A snapshot that differs from HEAD is refused unless `SOAK_ALLOW_DIRTY=1` (the images are then labelled `dirty=yes`);
a git failure also refuses. The overlay has no `build:` and uses `pull_policy: never`; `lb` is pinned by digest.
Nothing builds or pulls on `up`, on a recreate, or inside a measured window.

The load balancer is the one image nothing builds, and `dc` runs `up` with `--pull never`, so pull it once
before the first bring-up (`build-images.sh` needs no stamp for this, and the digest is the one in
`compose.soak.yaml`):

```
docker pull "$(sed -n 's/^ *image: \(haproxy:.*\)$/\1/p' load-test/soak/compose.soak.yaml)"
```

```
load-test/soak/build-images.sh
export DATAPRISM_CLUSTER_KEY_MATERIAL="$(openssl rand -hex 32)" DATAPRISM_NAME_KEY_MATERIAL="$(openssl rand -hex 32)"
SOAK_IMAGE_TAG="$(grep ^tag= load-test/results/soak-images.stamp | cut -d= -f2)" \
  docker compose -f docker/multi-instance/compose.yaml -f load-test/soak/compose.soak.yaml up -d --no-build
```

### The member subnet

The members sit on `172.28.57.0/24`. If that overlaps a network on the host (`up` fails with "Pool overlaps"),
export another free /24 prefix, three octets, in the shell that runs `up` and every later script:

```
export DATAPRISM_CLUSTER_SUBNET_PREFIX=10.158.57
```

The subnet, the join lists, the member interface and each member's fixed address follow it. `docker network
inspect` shows which subnets are taken.

The scripts' `dc` takes the tag from the stamp (never from your shell), refuses when the stamp is missing, a tag's
image ID differs from it, a running or stopped container is not on the stamp's image, or the running-container lookup fails
(`docker ps` errors), and passes `--no-build --pull never` to `up`.

Which build ran is recorded, not assumed. Every fault, probe and capture script writes, at its start and again on
exit (after any recreate), one line per container (server-a/b/c, cert-init, issuer, fixtures):
`<12 hex of the image ID> source=<hash12> commit=<short SHA> dirty=<yes|no>`, read from the running container and
its image labels. A start/end mismatch, or a running image ID that is not the stamp's, is printed as a `FINDING`.
`absent` means the service has no container; `unknown` means docker failed or a label was unreadable; a lookup that failed is a `FINDING`, and the script refuses at its start and exits non-zero at its end, never skipping it as absent. A fault script's `resolving_class_count` prints `unknown`, never 0, when the log read fails. The driver's
target-mode result runs `member-image-id.sh` when it writes and records its output as `memberBuild` (`unknown` when
the script fails, for instance with docker unavailable; `unrecorded` when the target is not a loopback origin, since the
containers the script reads are the local overlay's); the `commit` and `workingTreeDirty` beside it are the
driver's own checkout. Three identities joined with ` + ` mean the members run different builds, which is a finding.

Every script writes counts and findings only, to `load-test/results/<name>-summary.txt`
(git-ignored), never an address, a payload byte or a key.

## The call mix and the target

A scenario's `mix` sets the relative weight of each call the driver makes: `entityContext`,
`targetedEntityContext` (sources taken from the worker's last `list_sources`), `listSources` (a walk through the
pages), `describeSource`, `follow` (of a direct link from a result's `_links`, each used once), `followTranslated` (of a held link that
carries a `toNamespace`) and `invalidLink` (a held link with its last byte changed, which the server reads, finds
the key for and fails at the AEAD tag, so the costly refusal path is the one measured; it is refused as
`LINK_INVALID`, and the held link is still followed later). A call that needs what the worker does not
hold yet is replaced by the call that gets it. An unknown name in `mix` is rejected when the scenario loads.
A worker drops the source labels, links and page link it holds when the scope number changes, before its next
call, so a rotation provokes no `SOURCE_NOT_AVAILABLE` or `LINK_INVALID` of the harness's own making. The result
file holds `perOperation` counts, refusal codes and percentiles, one entry per call kind (`entityContext`,
`targetedEntityContext`, `listSources`, `describeSource`, `follow`, `followTranslated`, `invalidLink`), and
`intervals`. Keep the raw result file of each run: a later run never overwrites it (a second one in the same
second is named `-2`).

Run through `run.sh`, a mix with `follow` or `invalidLink` starts the server with links enabled, and a mix with
`invalidLink` raises `dataprism.links.invalid-attempt-limit` so the one caller is not locked out within seconds:
the soak does not test the lockout. The synthetic sources then declare the key namespace `parcel-id` on their
`id` field, so each context result carries direct links to the others.

Translated links: the harness's own server gets a `KeyResolver` (`parcel-id` to `parcel-ref`), built into
`target/data-prism-load-test-key-resolver.jar` by this module's `package` and put on the server's `loader.path`
beside the REST connector when the mix has a `followTranslated` weight. Every fifth synthetic source then declares
`parcel-ref` as its input key, so a context result carries a translated link to it. The module compiles the
resolver against `data-prism-core` from the reactor build (`../data-prism-core/target`, built by `run.sh`, which
passes the reactor's version as `-Ddataprism.version`), so build the reactor first.
The overlay's members run with links disabled, so no resolver and no translated follow exists in the three-member
run (pending the owner: it needs decision (b) reversed or task 264).

## Interval rows

Every `load.intervalSeconds` (default 3600) the driver closes an interval and the result file's `intervals` gets
a row: per operation p50, p95, p99, calls, refused and failed counts and refusal codes; refusals by code; the
operations in flight at the moment of the sample (`inFlight`) and the scope number then live (`scope`); and, for the harness's own
server, heap after GC and live threads read from its JVM through the attach API (null where unreadable, and always
null for a target, whose members the driver cannot read). A final partial row closes the run. The per-hour tables
of `docs/plan/perf/soak-0.8.md` are filled from these rows.

A scenario with a `target` (`baseUrl`, `tokenUrl`, and optionally `entityType`, `subjects`,
`tokenLifetimeMinutes`, `scopeLifetimeHours`) drives that already-running endpoint instead: no synthetic sources
and no server are started, and tokens are minted from the target's
issuer (`POST /token`, the quickstart issuer's shape) and replaced before they end. `soak-three-member.json`
targets the overlay's load balancer on loopback port 8080 and the quickstart issuer on 8544; the issuer uses a
self-signed certificate, so start the driver with `JAVA_TOOL_OPTIONS` naming the quickstart truststore
(`-Djavax.net.ssl.trustStore=... -Djavax.net.ssl.trustStoreType=PKCS12`). The quickstart members serve their own
fixture source, not 100 synthetic ones: what the target serves is what is measured, and `subjects` should list
ids that fixture holds.

A target-mode scenario that sets `sources`, `slowSources`, `slowLatency` or `limits` is refused when it loads,
naming the field, because the harness cannot apply them to a target, and its result records `mode: target` with
no `effectiveLimits`. Its source counts are the statuses the calls returned. The limits belong to the members: the overlay's `member-env` sets the
scope read budget and the per-source timeout, and the investigator role's `LIST_SOURCES` and `DESCRIBE_SOURCE`.

## The read budget

The server exposes no budget counter, so the result's `budget` block judges it by behaviour. The charging rule is
in the class comment of `BudgetLedger`.

| Field | Meaning |
|---|---|
| `refusedTooEarly` | Subjects refused although the most they can have been charged by then left room, in the subject and in the scope total |
| `refusedTooLate` | Subjects whose reads and resolver calls, as seen, passed the subject budget (`scopeReadBudget`) |
| `scopesRefusedTooLate` | Scopes whose reads and resolver calls, as seen, passed the scope total (`scopeTotalReadBudget`) |
| `budgetRefusals`, `budgetRefusalsNotJudged` | All `SCOPE_READ_BUDGET` refusals, and those that could not be told early or justified |
| `tooLateNotJudged`, `scopesTooLateNotJudged` | Subjects, and scopes, that may have passed their limit, by a charge that was not seen |
| `notJudged` | Why no verdict was made (the lists are then null), or null |
| `resolverCalls` | Calls the harness's resolver reported |

A count of 0 means none found among those judged, so read it beside the "not judged" figure of the same limit;
`budgetRefusalsNotJudged` counts for both. The two limits are separate: with a pool of subjects the scope total can
refuse every call while no subject is near its own budget.

A refusal, a subject or a scope is left unjudged when:

- calls overlap so that the order of the charges is unknown;
- a read or a resolver call could belong to either of two scopes, at a scope rotation;
- a source has timed out, failed or had an open circuit: it may be left out of a later charge (a busy one is), so
  what a call costs is then known only as a lower figure;
- any call was never answered, or was refused for another reason (`NO_SOURCE_DATA`, `TOO_MANY_RECORDS`,
  `RESPONSE_TOO_LARGE` and the like): it did not say which sources missed, so from then on a refusal is justified
  only if the budget was already spent to the last read;
- for a target, everything until a full call has shown how many sources it reads.

The harness's resolver reports each call it gets to the synthetic sources, on a path that is not counted as a read,
so the resolver's charge is measured. Two things stay unknown. The server charges before it calls: with its resolver
pool full or the follow's deadline passed it charges and does not call, the follow answers `RESOLVER_FAILED`, and a
server that let that charge pass a limit is not reported. A report that does not arrive fails no call, but leaves
the counts one short, so a later refusal can be called early: `resolverCalls` below the number of translated follows
that were answered without `RESOLVER_FAILED` shows it.

Each list names at most 100 entries, as `scope-<n>/<subject>`, or `scope-<n>` for the scope total, and its `count`
is of all. `mostReadsOneSubjectInOneScope` and `mostReadsOneScope` count reads seen, without resolver calls.

For the harness's own server the reads are what the synthetic sources served (`readsFrom: synthetic sources`);
for a target they are the sources the answered calls reported (`readsFrom: answered calls`). The target's budget
is not readable, so the scenario states it (`target.scopeReadBudget`, and `target.scopeTotalReadBudget`, default
50,000); without the first nothing is judged, the total included. A target whose mix has a `follow` or
`followTranslated` weight is not judged either: the driver cannot know what a follow charges. Its reads are then
counted under the subject the link came from. A target run judges a fresh scope only, used by this run alone, so
restart the overlay between runs.

The harness result also has `server.resolvingClassRefusals`, the "Resolving class ... is not allowed" lines of
its own server, counted while the run goes, or `unknown` when the log could not be read in full. For members,
`resolving_class_count` in `common.sh` counts them.

## Member heap

The overlay adds `-Xlog:gc` to each member's `JAVA_TOOL_OPTIONS`. `load-test/soak/heap-after-gc.sh` reads each
member's log and prints, for each member and hour, the number of young and full collections and the least, greatest and last
heap after collection in MiB. A member, or a member's hour, with no collection read is `unknown` and the script
exits 1. A remark or cleanup pause is not counted: it collects nothing. Give it the length of the run in hours (`heap-after-gc.sh 4`): without that it can only count to the
last collection it read. Run it before anything recreates a member, which starts a new log. The least figure of an hour is the one to read for a
trend: a young collection leaves old garbage in the others.

## The three-member run

The subjects are the fixture's two ids, each served by the one fixture source, so a context call is one source
read. At 4 calls a second for 4 hours the mix makes about 57,600 calls, of which 7 in 12 are context calls
(about 33,600 reads, about 16,800 per subject). The overlay's budget is 12,000 reads per subject per scope
(`DATAPRISM_LIMITS_SCOPEREADBUDGET`) and the scope outlives the run, so the expected share of `SCOPE_READ_BUDGET`
refusals is about 29% of the context calls (about 17% of all calls), and the first refusal comes about 2 hours 50
minutes in. This is an estimate to be compared with the measured `refusalCodes`, not a pass criterion. Source
timeouts are single-node only; the overlay's per-source timeout is the 3 s default.

## Inputs a script needs

Every secret is a throwaway value made on the spot. Export it in the shell, and write it to no file.

- The cluster key and the name key, distinct, 32 characters or more: `openssl rand -hex 32`, one each, as in
  "The build rule and provenance".
- `fault-full-restart-key-change.sh` takes the new key as `NEW_CLUSTER_KEY_MATERIAL` or `NEW_NAME_KEY_MATERIAL`,
  made the same way, and refuses without it. Afterwards, export the new value as
  `DATAPRISM_CLUSTER_KEY_MATERIAL` or `DATAPRISM_NAME_KEY_MATERIAL` before any later script, or its recreate
  will fail with `CLUSTER_KEY_MISMATCH`.
- `fault-hostile-member.sh` needs `HEALTH_PATH`, naming a readiness path (`/actuator/health/readiness`), and
  `HEALTH_BEARER`, a token, and refuses to run without either: the default `/health` is liveness and always
  answers 200, so it could never show the DOWN the run looks for. The overlay's issuer mints a token (it lives
  an hour here, so mint it just before the script):

  ```
  export HEALTH_PATH=/actuator/health/readiness
  export HEALTH_BEARER="$(curl -sk -X POST https://localhost:8544/token -H 'Content-Type: application/json' \
    -d '{"roles":["investigator"],"purpose":"investigation","caseId":"CASE-HEALTH-1","ttlMinutes":60}' \
    | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p')"
  ```

  The packaged server the overlay runs exposes no actuator endpoint and denies every other path, so with this
  token it answers that path 403: the readiness of `clusterSecurity` cannot be observed on this overlay, and no
  token changes that (`docs/configuration.md`).
- `capture-member-port.sh` takes `SUBJECT_IDS`, the exact ids the scenario calls (for the three-member scenario,
  `1001,1002`), searches the capture for exactly those strings, and refuses to report unless its own positive
  control finds a planted id. Its sidecar image is pinned by digest, has `NET_RAW` (plus `SETUID` and `SETGID`,
  which tcpdump uses to drop its own privileges), and the analysis runs with no network.

Two scripts need a tool this repository does not ship:

- `fault-hostile-member.sh` takes `TAMPER_FLOOD_CMD`, the command that floods the member port with tampered
  frames, and refuses to run without it.
- `fault-clock-skew.sh` takes `FAKETIME_LIB`, the path of a libfaketime build for the member image, and
  refuses to run without it.

The partition's pause is issued by whoever runs it, as the header of `fault-network-partition.sh` says.

The scripts that wait for a member (`kill-restart`, `roll-all`, `kill-owner-and-backup`, `key-change`,
`network-partition`) wait until it answers `/health` **and** its own log's latest member list holds three members;
the summaries say "answering health" for the liveness probe alone. A roll stops at the first member that does not
rejoin.

`load-test/README.md` does not describe the `mix` or `target` fields; this file does.

## Other limits

- The workflow's job timeout (540 minutes) covers the 8-hour soak, but a GitHub-hosted runner stops a job at 6
  hours; the soaks are run by the owner on a dedicated host, not on a shared runner.
