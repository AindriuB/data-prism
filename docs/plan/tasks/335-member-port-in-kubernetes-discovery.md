# 335 — Pass the member port to Kubernetes discovery

**Repo:** `.`
**Release:** 0.9.0 (changes where members look for each other, so it must land before the 0.9.0 freeze)
**Base branch:** `origin/main`
**Depends on:** none
**Blocks:** 281. The Owns here meet those of no open task, so it may run beside 331, 332, 333 and 334.
**Findings:** f-jx2x, f-k08q
**Decisions:** that discovery uses the member port, by the owner (2026-12-23); D1 and D2 by the planner. None is open.
**Owns:**
- data-prism-hazelcast/src/main/java/io/github/aindriub/dataprism/hazelcast/ClusterMembership.java *(`toConfig` only)*
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/KubernetesDiscoveryPortTest.java *(new)*
- data-prism-hazelcast/src/test/java/io/github/aindriub/dataprism/hazelcast/PrivacyClusterMembershipTest.java *(the one test named below)*
- docs/multiple-instances.md *(the text under "Kubernetes" only)*

## Goal
On Kubernetes the other members are not looked for on `dataprism.hazelcast.member.port`. With `service-dns` and a port other than 5701 each pod looks on 5701 and never finds the others. Each then runs alone with its own pauses, read budgets and rate limits, and nothing refuses. Pass the member port to Hazelcast's discovery, in both modes.

## Context
Line numbers are at 76bc0629. "Run" means programs and a scratch copy compiled outside the repository on 2026-12-23 (Hazelcast 5.7.0, Java 21), without Maven or Kubernetes; a small HTTP server stood in for the Kubernetes API.
- **Cause.** `ClusterMembership.toConfig` (:135-144) sets `namespace` and `service-name` or `service-dns`, and never `service-port`.
- **Where a member on 5702 looks for the others** (run):

| Mode | Today | With `service-port` |
|---|---|---|
| `service-dns` | 5701 | 5702 |
| `service-name`, and the Service names 5702 alone | 5702 | 5702 |
| `service-name`, and it names another port alone: 5701, or the 8080 of the MCP Service | that port | 5702 |
| `service-name`, and it names two ports | 5701 | 5702 |

- Two real members on one port and two loopback addresses, which could find each other only through `service-dns`, saw one member each today and two with `service-port` (run).
- `-Dhazelcast.kubernetes.service-port`, with which an operator may have worked around this, still wins (run).
- Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Fixtures are invented; domains are `.invalid` or `.example`. Mutations run in a scratch copy.

## Decisions
| | Decided | Rejected |
|---|---|---|
| D1 | Both modes get `service-port`. The cost: pods behind one Service that listen on different member ports, as in a rolling change of the port with a named `targetPort`, find each other in API mode today and no longer will. The page says so (AC4). | DNS mode only: in API mode a Service that names another port, or two, splits the cluster just as silently, even with the default 5701. The example in the hint of `INVALID_KUBERNETES_JOIN` names `data-prism`, which in `docker/multi-instance/kubernetes.yaml` is the MCP Service on 8080. |
| D2 | The test asks the discovery service that Hazelcast builds from `toConfig()` what it finds: `DefaultDiscoveryServiceProvider` with `AliasedDiscoveryConfigUtils.createDiscoveryStrategyConfigs`, as `Node.createDiscoveryService` does. For API mode it adds `kubernetes-master`, any `api-token`, an empty `ca-certificate` and `expose-externally: false` to the finished `Config`. | Asserting the property only: a wrong key would pass. Two members: they need one port on two addresses, and only Linux has 127.0.0.2. |

**f-k08q closes** with no edit of `RefusalGuide.java`, which 331 holds. The hint of `CLUSTER_PORT_SHARED` says to use the new port on every member and to move the `NetworkPolicy` rule, and with D1 that is all that Kubernetes needs. Its `join.members` is for `tcp-ip`; set on Kubernetes it refuses with `INVALID_CLUSTER_MEMBERS`.

**Existing test that changes:** `PrivacyClusterMembershipTest.kubernetesEnablesOnlyKubernetesWithNamespaceAndOneServiceProperty` (:68) pins the property keys of both modes, and `service-port` joins each. No other test reads them (searched), and the other 26 of the class pass with the fix (run).

## Acceptance
- [ ] AC1 With `service-dns` `127.0.0.1`, which needs no resolver, discovery finds exactly `127.0.0.1:5702` for the member port 5702, and `127.0.0.1:5701` for the default, one row each.
- [ ] AC2 With `service-name` and the member port 5702, discovery finds both pods on 5702, one row each, when the Service names 5702 alone, 5701 alone, 8080 alone, and both 8080 and 5702.
- [ ] AC3 `toConfig()` sets `service-port` to the member port in both Kubernetes modes and changes nothing else.
- [ ] AC4 `docs/multiple-instances.md` says under "Kubernetes": "In both modes a member looks for the others on its own `dataprism.hazelcast.member.port`, whatever port the Service names. Every pod must therefore use the same port, and the `NetworkPolicy` must admit it; otherwise each pod runs alone, and startup does not refuse. If you change the port, change it in the `NetworkPolicy`, and also in the headless Service and the `containerPort`, so that the manifest stays true. If you set `-Dhazelcast.kubernetes.service-port`, remove it: it wins over this port. Then restart all pods together, not one by one: a pod on the new port does not find those on the old one, and the cluster's state, pauses included, is lost."
- [ ] AC5 Red first: 4 of the 6 rows of AC1 and AC2 fail on the base, all but the default port and the Service that names 5702 alone. In a scratch copy each mutation fails a named row (all run). M1: only DNS mode gets it (AC2). M2: only API mode does (AC1). M3: it is `DEFAULT_PORT` (AC1, AC2). M4: the key is `port` (AC1, AC2).
- [ ] AC6 The Outcome gives the CHANGELOG line for 281 and says that f-jx2x and f-k08q are closed.
- [ ] AC7 `./mvnw -B verify` passes.

## Checks
- `discovery-port` test — AC1, AC2, AC3
  run: `./mvnw -B -pl data-prism-hazelcast -am test -Dtest=KubernetesDiscoveryPortTest,PrivacyClusterMembershipTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-hazelcast/target/surefire-reports/TEST-*.xml`
  min-passing: 33  max-skipped: 0
  (`KubernetesDiscoveryPortTest` 6 = 2 for AC1 + 4 for AC2; `PrivacyClusterMembershipTest` 27, as today.)
- `page-and-outcome` read — AC3, AC4, AC5, AC6
  how: the reviewer reads the diff of `toConfig` and the page, and the Outcome for the red run, M1 to M4, the CHANGELOG line and the findings.
- `full-verify` command — AC7
  run: `./mvnw -B verify`

## Out of scope
- `docker/multi-instance/kubernetes.yaml` and `MultiInstanceManifestTest`: they use 5701 throughout and stay right.
- Noticing at runtime that a member is alone. A `Config` that an application builds itself.
- `RefusalGuide.java` and `docs/configuration.md` (331, 334), and `CHANGELOG.md` (281).
