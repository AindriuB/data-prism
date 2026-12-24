# 335 — Pass the member port to Kubernetes discovery

**Repo:** `.`
**Release:** 0.9.0 (changes where members look for each other and refuses overrides that start today, so it must land before the 0.9.0 freeze)
**Base branch:** `origin/main` once 331 has merged
**Depends on:** 331 (edited `RefusalGuide.java`, `docs/configuration.md` and the register)
**Blocks:** 334 (edits the same three files, so never beside this) and 281. The Owns here do not meet those of 333.
**Findings:** f-jx2x, f-k08q, f-0jpg, f-byyh
**Decisions:** that discovery uses the member port, and D3, by the owner (2026-12-23); D1, D2, D4 and D5 by the planner. None is open.
**Owns:**
- data-prism-hazelcast/src/main/java/io/github/aindriub/dataprism/hazelcast/ClusterMembership.java *(`toConfig`, and one private check that its `Kubernetes` case calls)*
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/KubernetesDiscoveryPortTest.java *(new)*
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PrivacyClusterMembershipTest.java *(the one test named below)*
- data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/RefusalGuide.java *(the `INVALID_CLUSTER_PORT` entry only)*
- docs/configuration.md *(the `INVALID_CLUSTER_PORT` row only)*
- docs/multiple-instances.md *(the text under "Kubernetes" and the `INVALID_CLUSTER_PORT` row only)*
- docs/plan/design/contract-register.md *(the `INVALID_CLUSTER_PORT` row only)*

## Goal
On Kubernetes the other members are not looked for on `dataprism.hazelcast.member.port`. With `service-dns` and a port other than 5701 each pod looks on 5701 and never finds the others. Each then runs alone with its own pauses, read budgets and rate limits, and nothing refuses. Pass the member port to Hazelcast's discovery, in both modes, and refuse at startup when a setting outside the `Config` still gives discovery another port.

## Context
"Run" means programs, and a prototype of all of this in a scratch copy of `main` merged with the branch, on 2026-12-23 (Hazelcast 5.7.0, Java 21), without Kubernetes; a small HTTP server stood in for its API.
- **The branch at 9b6eb836 already has** D1 in `toConfig`, the 6 rows of AC1 and AC2, the changed key test (AC3) and the first version of the page text. Its Outcome (n-efkg) has the red run and M1 to M4. Continue from it: take in the base (it merges cleanly), then do AC4, AC6 and AC8 to AC10.
- **Before D1** (run) a member on 5702 looked on 5701 with `service-dns`. With `service-name` it looked on the port that the Service names if that is one port, such as the 8080 of the MCP Service, and on 5701 if it names two.
- **What wins over `service-port`** (run in both modes; `KubernetesConfig.readProperty`). Hazelcast takes the first of these that is not empty: the system property `hazelcast.kubernetes.service-port`, the environment variable of that same name, the environment variable `HAZELCAST_KUBERNETES_SERVICE_PORT`. Only then does it read the `Config`. It does not trim, and then calls `Integer.parseInt`. `HZ_…` variables do not reach a `Config` that is passed in (read).
- **What it does with the value** (run). `5702`, `+5702` and `05702` are 5702, and start. Everything else refuses: `5999` and even `70000`, where it would look; `0`, which counts as unset, so it would look on 5701 with `service-dns` and on the Service's port with `service-name`; and a space, `5702 `, `abc` and `-1`, with which the member fails to start anyway, but with no code and, except for `-1`, with the value in the message.
- **Kubernetes sets the last one itself** (its documented behaviour, not run): a pod gets it, with the Service's first port, if a Service named `hazelcast-kubernetes` with a cluster IP is in its namespace when it starts; a headless one does not count. If that port is the member port, the pod starts and is right. If not, it refuses, perhaps only at its next restart, when the Service is newer than the pod. The operator renames the Service or sets `enableServiceLinks: false` in the pod spec.
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Fixtures are invented; domains are `.invalid` or `.example`. Mutations run in a scratch copy.

## Decisions
| | Decided | Rejected |
|---|---|---|
| D1 | Both modes get `service-port`. The cost: pods behind one Service that listen on different member ports, as in a rolling change of the port with a named `targetPort`, find each other in API mode today and no longer will. The page says so (AC4). | DNS mode only: in API mode a Service that names another port, or two, splits the cluster just as silently, even with the default 5701. |
| D2 | The test asks the discovery service that Hazelcast builds from `toConfig()` what it finds, as `Node.createDiscoveryService` does. | Asserting the property only: a wrong key would pass. Two members: they need one port on two addresses, and only Linux has 127.0.0.2. |
| D3 | Owner, 2026-12-23. Startup refuses when an override of Hazelcast's Kubernetes `service-port` differs from `dataprism.hazelcast.member.port`, and the page and the CHANGELOG line name every form of the override. One that equals the member port starts, because an operator may have used it as the workaround. | Naming them in the docs only: each pod still runs alone without a sign. Leaving AC4 as it was. |
| D4 | The code is `INVALID_CLUSTER_PORT`. `INVALID_CLUSTER_INTERFACE` already covers a Hazelcast setting that overrides `member.interface`; this is the same for `member.port`. It costs one hint, its index row and the register row. The hint must name the new cause, because the block hides the message (279 D10). | A new code: also an enum constant, `codes.txt` and `enums.txt`, for one more cause of a wrong port. `INVALID_KUBERNETES_JOIN`: its hint is about the namespace and the Service, which are right here. |
| D5 | The check reads the three forms itself, in Hazelcast's order, with `System.getProperty` and `System.getenv`. No parameter, field or setting replaces the lookup, so nothing can switch it off. The test runs each row in a child JVM (about 0.3 s each, run), where Hazelcast is also asked, without `toConfig()`, where it looks: an upgrade that reads the forms in another way fails the test. | Asking Hazelcast, as `bindToInterface` does: `HazelcastProperties` never reads the environment, `KubernetesConfig` is package-private, and discovery asked through `service-dns` answers 5701 for `0`, which is wrong for `service-name`. A lookup that a test replaces: more main code, and the real environment stays unproved. |

- **f-k08q closes** with no change to the hint of `CLUSTER_PORT_SHARED`: it says to use the new port on every member and to move the `NetworkPolicy` rule, and with D1 that is all that Kubernetes needs.
- **Existing test that changes:** `PrivacyClusterMembershipTest.kubernetesEnablesOnlyKubernetesWithNamespaceAndOneServiceProperty` only, as the branch has it. `ClusterConfigurationTest.passes_through_an_invalid_member_port` already proves that the starter passes this code on, and stays as it is.

## Acceptance
- [ ] AC1 With `service-dns` `127.0.0.1`, which needs no resolver, discovery finds exactly `127.0.0.1:5702` for the member port 5702, and `127.0.0.1:5701` for the default, one row each.
- [ ] AC2 With `service-name` and the member port 5702, discovery finds both pods on 5702, one row each, when the Service names 5702 alone, 5701 alone, 8080 alone, and both 8080 and 5702.
- [ ] AC3 `toConfig()` sets `service-port` to the member port in both Kubernetes modes and changes nothing else.
- [ ] AC4 `docs/multiple-instances.md` says under "Kubernetes": "In both modes a member looks for the others on its own `dataprism.hazelcast.member.port`, whatever port the Service names. Every pod must therefore use the same port, and the `NetworkPolicy` must admit it; otherwise each pod runs alone, and startup does not refuse. If you change the port, change it in the `NetworkPolicy`, and also in the headless Service and the `containerPort`, so that the manifest stays true. Then restart all pods together, not one by one: a pod on the new port does not find those on the old one, and the cluster's state, pauses included, is lost." and, as a second paragraph: "Hazelcast reads another discovery port before this one, from the first of these that is not empty: the system property `hazelcast.kubernetes.service-port`, an environment variable of that same name, and the environment variable `HAZELCAST_KUBERNETES_SERVICE_PORT`. If it is not the member port, startup refuses with `INVALID_CLUSTER_PORT`: remove it. Kubernetes sets the last one itself, to the Service's port, when the namespace has a Service named `hazelcast-kubernetes` with a cluster IP: rename that Service, or set `enableServiceLinks: false` in the pod spec." The `INVALID_CLUSTER_PORT` row of "Refusals" names the new cause.
- [ ] AC5 Red first: 4 of the 6 rows of AC1 and AC2 fail on the base, all but the default port and the Service that names 5702 alone. M1: only DNS mode gets it (AC2). M2: only API mode does (AC1). M3: it is `DEFAULT_PORT` (AC1, AC2). M4: the key is `port` (AC1, AC2). Done: n-efkg.
- [ ] AC6 The Outcome gives the CHANGELOG line for 281, word for word the text under "For the scribe", and says that f-jx2x, f-k08q, f-0jpg and f-byyh are closed.
- [ ] AC7 `./mvnw -B verify` passes.
- [ ] AC8 For the member port 5702, one row each in a child JVM ("-" is not set, "empty" is set to nothing). "Refuses" is a `PrivacyClusterRefusal` from `toConfig()` with `INVALID_CLUSTER_PORT`, whose message names the settings and never the value.

| Row | Join | System property | Variable, same name | Variable, capitals | Hazelcast looks on | `toConfig()` |
|---|---|---|---|---|---|---|
| 1 | `service-dns` | - | - | 5999 | 5999 | refuses |
| 2 | `service-dns` | - | 5999 | 5702 | 5999 | refuses |
| 3 | `service-dns` | 5999 | 5702 | 5702 | 5999 | refuses |
| 4 | `service-dns` | empty | empty | 5999 | 5999 | refuses |
| 5 | `service-dns` | - | - | `abc` | fails | refuses |
| 6 | `service-name` | - | - | 5999 | not asked | refuses |
| 7 | `service-dns` | - | - | 5702 | 5702 | starts |
| 8 | `service-dns` | - | 5702 | 5999 | 5702 | starts |
| 9 | `service-dns` | 5702 | 5999 | 5999 | 5702 | starts |
| 10 | `service-dns` | empty | empty | empty | 5702 | starts |
| 11 | `tcp-ip` | 5999 | 5999 | 5999 | not asked | starts |

- [ ] AC9 The hint of `INVALID_CLUSTER_PORT` and its row in `docs/configuration.md` give the range, the three forms, and the Service with both remedies. This text passes `RefusalGuideCoverageTest` (run). Place: "dataprism.hazelcast.member.port, 1 to 65535 and the same on every member. With dataprism.hazelcast.join.mode: kubernetes, also remove any other port that Hazelcast's discovery reads first: the system property hazelcast.kubernetes.service-port, or an environment variable of that name or named HAZELCAST_KUBERNETES_SERVICE_PORT. Kubernetes sets the last one itself when the namespace has a Service named hazelcast-kubernetes: rename that Service, or set enableServiceLinks: false in the pod spec". Example: `dataprism.hazelcast.member.port: 5701 # if the port is already right, remove the override instead`. The register row names the new cause. No file in `freeze/` changes: the main code derives the name in capitals from the other, since `CodeSetFreezeTest` takes the literal for a code (run).
- [ ] AC10 Red first: rows 1 to 6 of AC8 fail without the check, as at 9b6eb836. In a scratch copy each mutation fails the rows named (all run). M5: the environment is not read (1, 2, 4, 5, 6). M6: the variable of the same name is not read (2, 8). M7: the one in capitals is not (1, 4, 5, 6). M8: capitals come before the same name (2, 8). M9: the environment comes before the system property (at least 3, 9). M10: an empty value ends the search (4). M11: an empty value is an override (10). M12: every override refuses (7, 8, 9). M13: a value that is not a number starts (5). M14: only `service-dns` is checked (6). M15: every join is checked (11).

## Checks
- `discovery-port` test — AC1, AC2, AC3, AC8
  run: `./mvnw -B -pl data-prism-hazelcast -am test -Dtest=KubernetesDiscoveryPortTest,PrivacyClusterMembershipTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 44  max-skipped: 0
  (`KubernetesDiscoveryPortTest` 17 = 2 for AC1 + 4 for AC2 + 11 for AC8; `PrivacyClusterMembershipTest` 27, as today.)
- `guide` test — AC9
  run: `./mvnw -B -pl data-prism-spring-boot-autoconfigure -am test -Dtest=RefusalGuideCoverageTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-spring-boot-autoconfigure/target/surefire-reports/TEST-*.xml`
  min-passing: 231  max-skipped: 0
- `freeze-files` command — AC9
  run: `git diff --exit-code origin/main...HEAD -- data-prism-architecture/src/test/resources/freeze`
- `texts-and-outcome` read — AC3, AC4, AC5, AC6, AC8, AC9, AC10
  how: the reviewer reads the diff of `ClusterMembership.java` (the message, and that nothing can replace the lookup), the page, the hint and the three rows, and the Outcome for the red runs, M1 to M15, the CHANGELOG line and the findings.
- `full-verify` command — AC7
  run: `./mvnw -B verify`

## For the scribe
This replaces the whole item at `docs/plan/tasks/281-starter-onboarding-reference-docs.md:55` (f-byyh). The text in quotation marks is the CHANGELOG line:

- [ ] `CHANGELOG.md` `[Unreleased]` has 335's line (its Outcome, as its AC6 requires): "With `dataprism.hazelcast.join.mode: kubernetes`, a member now looks for the others on its own `dataprism.hazelcast.member.port`. Before, `service-dns` always looked on 5701, and `service-name` on a port that the Service names or on 5701, so with another port each pod ran alone, with its own pauses, read budgets and rate limits, and nothing refused. All pods must use the same member port; if you change it, restart them all together. Startup now refuses with `INVALID_CLUSTER_PORT` if a Hazelcast setting gives discovery another port: the system property `hazelcast.kubernetes.service-port`, an environment variable of that name, or the environment variable `HAZELCAST_KUBERNETES_SERVICE_PORT`, which Kubernetes sets itself when the namespace has a Service named `hazelcast-kubernetes`. If you set one to work around this, remove it."

## Out of scope
- **Follow-up, not this task:** other overrides that Hazelcast reads in the same three forms split the cluster too (run). With `service-name`, `HAZELCAST_KUBERNETES_SERVICE_NAME=other` finds no one, with no warning, and `HAZELCAST_KUBERNETES_NAMESPACE=other` finds no one, with one Hazelcast warning if the role does not reach that namespace. With `service-dns`, `HAZELCAST_KUBERNETES_SERVICE_DNS=other.invalid` finds no one, with one warning. Mixing the two modes, or adding a label setting, fails the start instead.
- `docker/multi-instance/kubernetes.yaml` and `MultiInstanceManifestTest`: they use 5701 throughout and stay right.
- Noticing at runtime that a member is alone. A `Config` that an application builds itself.
- The rest of `RefusalGuide.java` and of `docs/configuration.md` (334, 281), and `CHANGELOG.md` (281).

## Outcome
Verified at `3503399b834fd990abf97060452b93262a53aebd` and merged into the record branch as `3950ad9d` on 2026-12-24. On Kubernetes a member now looks for the others on `dataprism.hazelcast.member.port`, in both modes. Startup refuses with `INVALID_CLUSTER_PORT` when the system property `hazelcast.kubernetes.service-port`, the environment variable of that name or `HAZELCAST_KUBERNETES_SERVICE_PORT` gives discovery another port; a value equal to the member port starts. This Outcome is from note n-gycp, which replaces n-efkg.

**Checks.** At `3503399b` the full verify passed: 6,452 tests, 0 failed, 3 skipped (two `AuditRetentionConfigurationTest` cases that need a case-insensitive filesystem, and the opt-in `LinkTimingSoakTest`). It ran in four parts, as for 332. The code review is clean and the acceptance check approved, both at `3503399b`. The branch was tested with 331 and 332 and without the merge of 333; they share no file, and CI on the pull request tests them together. Nothing was run on a real Kubernetes cluster.

**Red first (AC5, AC10).** Run 1, on the base code with the tests of D1: 5 of 33 failed, which were 4 of the 6 rows of AC1 and AC2 (all but the default port and the Service that names 5702 alone) and the changed key test. Run 2, on `9b6eb836` plus `main` with the tests of AC8 and without the check: 6 of 44 failed, exactly rows 1 to 6.

**Mutations**, in a scratch copy. M1 (only DNS mode gets `service-port`): the API rows that name 5701, 8080, and 8080 with 5702 failed. M2 (only API mode): the DNS row for 5702 failed. M3 (`DEFAULT_PORT`): all four API rows and the DNS row for 5702 failed. M4 (the key is `port`): all 6 rows of AC1 and AC2 errored. M1 to M4 were not rerun after the first build, because what they mutate is unchanged. The rows of AC8 that failed under each mutation:

| Mutation | M5 | M6 | M7 | M8 | M9 | M10 | M11 | M12 | M13 | M14 | M15 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Rows | 1, 2, 4, 5, 6 | 2, 8 | 1, 4, 5, 6 | 2, 8 | 3, 9 | 4 | 10 | 7, 8, 9 | 5 | 6 | 11 |

**For 281 (AC6).** The CHANGELOG line: "With `dataprism.hazelcast.join.mode: kubernetes`, a member now looks for the others on its own `dataprism.hazelcast.member.port`. Before, `service-dns` always looked on 5701, and `service-name` on a port that the Service names or on 5701, so with another port each pod ran alone, with its own pauses, read budgets and rate limits, and nothing refused. All pods must use the same member port; if you change it, restart them all together. Startup now refuses with `INVALID_CLUSTER_PORT` if a Hazelcast setting gives discovery another port: the system property `hazelcast.kubernetes.service-port`, an environment variable of that name, or the environment variable `HAZELCAST_KUBERNETES_SERVICE_PORT`, which Kubernetes sets itself when the namespace has a Service named `hazelcast-kubernetes`. If you set one to work around this, remove it."

**Findings.** f-jx2x, f-k08q, f-0jpg and f-byyh are closed.

**Follow-ups**, in `PLAN.md`: f-w8zf (P3, no row covers an override of `0`), f-xfrw (NOTE, `hazelcast.discovery.public.ip.enabled`), and the other overrides under "Out of scope".
