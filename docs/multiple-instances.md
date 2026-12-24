---
title: Running multiple Data Prism instances
description: Which state Data Prism shares across instances, how to join them into one embedded cluster, and the network isolation you must supply.
---

# Running multiple instances

One Data Prism instance needs no cluster. When you run several behind a load
balancer, some state is only correct if it is shared. This page says which, how
to join the instances, and what Data Prism does not do for you.

!!! warning "Member traffic is not encrypted or authenticated"
    Hazelcast member traffic is **not** encrypted and **not** authenticated in
    the open-source distribution Data Prism uses (Hazelcast 5.7.0). Member TLS
    and member authentication are Enterprise features. Data Prism refuses to
    start with TLS settings it cannot honour. Anyone who can reach the member
    port can read and write the approvals and the counters, including forging
    an approval and resetting read budgets and rate limits. The pause
    document, the identity entries and the re-identification entries are
    sealed, so a forged entry fails verification and never changes a returned
    value. Sealing does not stop deletion: a deleted re-identification entry is
    lost for good, and a deleted or overwritten pause document pauses everything,
    which denies service. Sealing does not stop anyone reaching the port. Isolating the member port is the
    deployer's job, covered in [Network isolation](#network-isolation-is-your-responsibility).

## When you need it

`dataprism.hazelcast.topology` is `single-node` (the default) or `embedded`.
With `single-node` each process keeps its own state. With N instances that means:

- The per-subject read budget is enforced per process, so a configured budget
  of 100 allows up to N times 100 reads.
- A pause on one instance does not stop the others. A paused tool, scope or
  deployment keeps being served by every instance you did not pause.
- An approval is usable only on the instance where it was granted. The retry
  has to reach the same instance.
- The caller rate limit counts per instance, so a caller's effective limit is N
  times larger.
- The re-identification index is not available. `dataprism.reidentification.enabled`
  requires `topology: embedded` (`REIDENTIFICATION_REQUIRES_CLUSTER`).

Each of these fails closed in the sense that no raw value is released. They
weaken the controls, not the pseudonymisation. The identity cache is the
exception: a synthetic value is a pure function of scope, subject, namespace and
key, so each instance computes the same answer without sharing.

With `topology: embedded` and a join mode, each instance runs an embedded
Hazelcast member and the members that have joined one cluster share the state
below. An instance that has not joined, for example because it was given a
different cluster name or cannot reach the others, keeps its own state.

## What a cluster seals, verifies and leaves open

Multi-member: trusted network only. Approvals and counters are unsealed, and `trusted-network: true` is the operator's assertion that only Data Prism members can reach the member port.

This is what a 0.8 cluster protects and what it leaves open. The sealing and the
verification rest on a cluster key and a name key that every member holds.

- **Sealed: the pause document.** A deleted, forged or replayed document cannot
  lift a pause. An absent or stale one means everything is paused.
- **Verified: members.** A member with the wrong key refuses to start
  (`CLUSTER_KEY_MISMATCH`). A joined member without a valid member card is
  counted, and after the grace period, under the default `refuse`, every
  instance stops serving and readiness goes `DOWN` until that member leaves.
  Data Prism cannot evict it: this is detection and failing closed, not
  prevention. [Operations](operations.md) describes the readiness contributor.
  Only members are verified. A Hazelcast client has no member card and is not
  verified as anything: a client with the cluster name can connect to the member
  port, read, write, delete and lock any map entry, but without the cluster key it
  cannot forge a sealed entry that is accepted. It can delete one: a deleted
  re-identification entry is lost for good, and a deleted pause document makes the
  oversight check answer `OVERSIGHT_UNAVAILABLE`.
- **Sealed: identity and re-identification entries.** Their values are
  envelopes under the cluster key. Subject ids appear in the cluster only inside
  those envelopes, and a forged entry never changes a returned value. A deleted
  re-identification entry is lost for good. The entries are sealed under the
  current key only. Key rotation is deferred, so a change of cluster key is a
  planned full restart that empties both maps, and pseudonyms issued before it
  can no longer be re-identified.
- **Not sealed: approvals and counters.** Approvals, their id claims, pending
  slots and the empty consumed-tombstone map, and the budget and caller-rate counters are plain. Anyone who can reach
  the member port can read and write them. Their map keys are keyed names, so a
  reader learns no scope or subject from a key, but the values are readable.
- **Required on `tcp-ip` and `kubernetes`:**
  `dataprism.hazelcast.trusted-network: true` and a private `member.interface`
  (or a `member.trusted-ranges` entry that covers it). The refusals are
  `MISSING_TRUSTED_NETWORK`, `PUBLIC_MEMBER_INTERFACE` and
  `INVALID_TRUSTED_RANGE`. A plain-Java embedder makes the same declaration
  with `ClusterSecuritySettings.withTrustedNetwork(true, ranges, ...)`. You must
  still isolate the member port with a firewall, a `NetworkPolicy` or a private
  network, because member traffic is not encrypted.
- **Links and page links are refused on a joining member** unless the
  application supplies a limiter declared as `ClusterWideLinkAttemptLimiter`
  (`MISSING_SHARED_LINK_LIMITER`); none ships in 1.0. `list_sources` therefore
  answers on one page there.
- **Planned, not built.** Cluster security for untrusted networks is planned
  after 1.0.

### What `trusted-network` is

`trusted-network: true` is your assertion that only Data Prism members can reach
the member port. It is not inferred from a private address. Data Prism checks
that you made the assertion and that the interface and the addresses the member
advertises are private or in your declared ranges, and nothing more. It does not
stop an untrusted host that can reach the port from joining, and it does not
make a cluster safe on a network you do not control. Without the assertion, a
`tcp-ip` or `kubernetes` member does not start.

## Shared state

Backup count is 1 for every map: each entry lives on an owner member and one
backup. Maps are not written to disk and have no `MapStore`.

| Map | Holds | Sealed | Backups |
|---|---|---|---|
| `dataprism.identity.s1` | Cached synthetic values. Recomputable, so losing it costs CPU only | Yes, values are envelopes | 1 |
| `dataprism.reidentification.s1` | Pseudonym to subject, only with re-identification enabled. A store, not a cache | Yes, values are envelopes | 1 |
| `dataprism.oversight.s1` | The pause document: one entry that holds every pause. Never evicted | Yes, signed and leased | 1 |
| `dataprism.oversight` | The pre-0.8 map. Each serving 0.8 member writes one fence entry, `all`, on a best-effort basis, so a 0.7 member that joins reads everything as paused. It does not stop a 0.7 member joining, and anyone on the network can delete the entry until a member writes it again. It is the one literal key, not a keyed name. Never evicted | No | 1 |
| `dataprism.membercard.s1` | One sealed card per member, and the cluster's sentinel | Yes | 1 |
| `dataprism.budget.s1` | Per-subject read counts and reservations | No | 1 |
| `dataprism.approval.s1` | Approval requests, each until its expiry, each with the random token of the creation that wrote it | No | 1 |
| `dataprism.approval.id.s1` | One claim per approval id, which keeps an id unique across scopes. It names the approval entry and the token of the creation that made it. A claim has no TTL and is valid while the approval entry it names exists; a swept or taken-over claim goes once that entry is gone. No eviction | No | 1 |
| `dataprism.approval.pending.s1` | Per (kind, requester): the ids of their pending approvals with their expiries and the owner of each (the scope and the token of the creation that reserved the slot), which the pending cap counts. Changed only by an entry processor. No TTL and no eviction; a periodic sweep removes ids long past their expiry | No | 1 |
| `dataprism.approval.consumed.s1` | Reserved for one tombstone per used approval, which is deferred work (task 224). The map is configured and never evicted, and nothing writes to it in 0.8; it has no TTL. A used approval is kept used only by the `CONSUMED` status on its approval entry | No | 1 |
| `dataprism.callerrate.s1` | Per-caller fixed-window request counts. No eviction | No | 1 |

Every map key except the fence entry's `all` is a keyed name (an HMAC under the
name key), so a key reveals neither a scope nor a subject. The values of the first three sealed maps and the
member cards are authenticated under the cluster key. The values of the
unsealed maps are plain. An approval entry holds the whole encoded request:
the approval id, kind, requester principal and client id, scope, tool, binding
fingerprint, namespace, the synthetic value (the pseudonym), the free-text
purpose, the case id, the timestamps, the status and the approver. Pending
entries carry approval ids, their expiries and the scope. Claims carry nothing in clear: a claim holds the keyed name of its approval entry and a random token. Anyone who
can reach the member port reads all of it, and no subject id is among it.

The other maps evict least-recently-used entries beyond 100,000 per member.
The pause document, the fence map `dataprism.oversight`, the member cards and
`dataprism.callerrate.s1` are never evicted: an evicted counter resets a caller's window, and a missing pause
document means everything is paused, so a pause is never lost by eviction.
`dataprism.approval.id.s1`, `dataprism.approval.pending.s1` and
`dataprism.approval.consumed.s1` are never evicted either, because an evicted
claim lets an id be used twice and an evicted pending set lets a requester pass the
cap. Nothing writes the consumed map in 0.8, so replay protection for a used
approval is only the `CONSUMED` status on the approval entry, which is unsealed:
anyone who can reach the member port can rewrite it. Tombstones are deferred
(task 224).

## Configuration

These properties apply with `dataprism.hazelcast.topology: embedded`. With
`single-node` they are refused (`CLUSTER_SETTINGS_IGNORED`). All but
`lock-timeout` are also refused when the application supplies its own
`PrivacyCluster` bean, because they would have no effect; `lock-timeout` still
applies, because the stores are built over that bean. Relaxed binding drops hyphens in environment variables:
`dataprism.hazelcast.cluster-name` is `DATAPRISM_HAZELCAST_CLUSTERNAME`.

| Property | Meaning |
|---|---|
| `dataprism.hazelcast.cluster-name` | Required. A label, not a secret. Never `dev` |
| `dataprism.hazelcast.join.mode` | Required: `tcp-ip`, `kubernetes` or `none` |
| `dataprism.hazelcast.join.members` | For `tcp-ip` only. At least one `host` or `host:port` |
| `dataprism.hazelcast.join.kubernetes.namespace` | For `kubernetes` only. Required |
| `dataprism.hazelcast.join.kubernetes.service-name` | For `kubernetes` only. API mode. Exactly one of this and `service-dns` |
| `dataprism.hazelcast.join.kubernetes.service-dns` | For `kubernetes` only. DNS mode. Exactly one of this and `service-name` |
| `dataprism.hazelcast.member.port` | Optional. Default 5701, never auto-incremented |
| `dataprism.hazelcast.member.interface` | Required for `tcp-ip` and `kubernetes` (`MISSING_MEMBER_INTERFACE`); refused with `none`. An IPv4 literal or wildcard such as `10.0.*.*`, private or inside a `member.trusted-ranges` entry, and not one that matches every address (`UNBOUNDED_MEMBER_INTERFACE`) |
| `dataprism.hazelcast.trusted-network` | Required, `true`, for `tcp-ip` and `kubernetes` (`MISSING_TRUSTED_NETWORK`). Your assertion that only Data Prism members can reach the member port. See [What `trusted-network` is](#what-trusted-network-is) |
| `dataprism.hazelcast.member.trusted-ranges` | Optional. IPv4 CIDR blocks you trust beyond the private ones, for the member interface and the advertised addresses. See [configuration](configuration.md#dataprismhazelcast) |
| `dataprism.hazelcast.security.*` | The cluster key and the name key, each by `environment-variable` or `provider-reference` and a `key-id`. Required for `tcp-ip` and `kubernetes`. See [configuration](configuration.md#dataprismhazelcast) |
| `dataprism.hazelcast.lock-timeout` | Optional. Default `PT2S`, from `PT100MS` to `PT30S`. How long a call waits for a cluster lock before it is refused. See [Failure behaviour](#failure-behaviour) |
| `dataprism.hazelcast.approval-sweep-interval` | Optional `Duration`. Default `PT5M`, from `PT1S` to `P1D`. How often each member sweeps the pending-approval entries and approval-id claims it owns. Fixed when the cluster is built. See [Failure behaviour](#failure-behaviour) |
| `dataprism.hazelcast.approval-minimum-members` | Optional integer, at least 1. The fewest members that must see each other for approvals to be created, decided or consumed. `tcp-ip`: unset means a majority of the distinct `join.members` entries, so the list must name every member, this one included. Members are counted after expanding entries separated by commas, semicolons or spaces and last-octet ranges such as `10.0.0.1-3`; an entry without a port is the configured `member.port`, so `10.0.0.1` and `10.0.0.1:5701` are one member only when `member.port` is 5701. `none`: 1, and the key is refused. The checks below apply only when approvals are in use, that is `dataprism.oversight.approval-required-tools` is not empty or `dataprism.reidentification.enabled` is true; otherwise no quorum is computed or required. A form that cannot be counted reliably (a wildcard, a range in another octet) is then refused with `INVALID_APPROVAL_QUORUM`. If any entry is a hostname, the count is unknown, because Hazelcast resolves a hostname to every address it has, so you must set the minimum (`MISSING_APPROVAL_QUORUM` otherwise). `kubernetes`: required when approvals are in use. Application code that builds its own `ToolAdmission` or `ReidentificationService` over the starter's `ApprovalStore`, without setting the starter properties that put approvals in use, should set `approval-minimum-members` explicitly: the starter applies no protection otherwise. See [Failure behaviour](#failure-behaviour) |

`join.mode: none` is the explicit single-member choice: the member binds
`127.0.0.1` only and neither discovers nor accepts other members. It refuses
`member.interface`. Internally the member runs under your `cluster-name` plus a
a new random suffix each time the member starts, so no other process can match
it. That suffix is internal and appears in logs. A `none` member refuses both
members and clients.

A `tcp-ip` or `kubernetes` member needs `member.interface`, set to the address
on your private member network, so the member does not listen anywhere else.
Without it the member refuses to start with `MISSING_MEMBER_INTERFACE`.

Auto-detection, multicast and phone-home are always off, so a member only ever
joins what you named.

### Refusals

Each refusal stops startup before a member starts, with one exception: for
`PrivacyCluster.using(instance)` the instance is already running, and a refusal
leaves it running. The code is on the configuration failure.

| Code | Condition |
|---|---|
| `MISSING_CLUSTER_NAME` | `cluster-name` is absent or blank with `embedded` |
| `RESERVED_CLUSTER_NAME` | `cluster-name` is `dev`, Hazelcast's default, in any case |
| `MISSING_CLUSTER_JOIN` | `join.mode` is absent with `embedded` |
| `UNSUPPORTED_CLUSTER_JOIN` | `join.mode` is not `tcp-ip`, `kubernetes` or `none` |
| `INVALID_CLUSTER_MEMBERS` | `tcp-ip` with no members, or a blank member, no host or a port outside 1-65535. Also **`join.members` set with `kubernetes` or `none`** |
| `INVALID_KUBERNETES_JOIN` | `kubernetes` without a namespace, or with both or neither of `service-name` and `service-dns`. Also **`join.kubernetes.*` set with `tcp-ip` or `none`** |
| `INVALID_CLUSTER_PORT` | `member.port` outside 1-65535, or, on Kubernetes, another port for discovery in the system property `hazelcast.kubernetes.service-port`, an environment variable of that name or `HAZELCAST_KUBERNETES_SERVICE_PORT` (see [Kubernetes](#kubernetes)) |
| `INVALID_CLUSTER_INTERFACE` | `member.interface` is not an IPv4 literal or wildcard pattern, or is set with `none`; also a `hazelcast.*` address property that makes a single member reachable, for a keyed solo member only; a keyless one refuses with `MISSING_CLUSTER_KEY` instead |
| `CLUSTER_PORT_SHARED` | `member.port` equals `server.port`, `management.server.port` or an enabled `dataprism.operator.port` |
| `CLUSTER_SETTINGS_IGNORED` | Cluster settings with `single-node`, or with an application-supplied `PrivacyCluster`; and an application-supplied `PrivacyCluster` with the topology unset or `single-node`, so the bean would have no effect |
| `INVALID_LOCK_TIMEOUT` | `lock-timeout` below `PT100MS`, above `PT30S`, zero or negative |
| `INVALID_APPROVAL_SWEEP_INTERVAL` | `approval-sweep-interval` below `PT1S`, above `P1D`, zero or negative |
| `INVALID_APPROVAL_QUORUM` | `approval-minimum-members` below 1, above the number of distinct `join.members` entries with `tcp-ip`, or set at all with `none`. Also, when approvals are in use, a `tcp-ip` entry that cannot be counted (wildcard, a range outside the last octet) |
| `MISSING_APPROVAL_QUORUM` | Approvals in use (`dataprism.oversight.approval-required-tools` set or `dataprism.reidentification.enabled`) and either `tcp-ip` with a hostname among `join.members`, or `kubernetes`, with no `approval-minimum-members`: the member count is not known to the starter, so you must give it |
| `HAZELCAST_TLS_UNSUPPORTED` | `tls-key-reference` or `tls-trust-reference` set, or a supplied Hazelcast `Config` that enables TLS or Hazelcast security |
| `UNSAFE_HAZELCAST_DISCOVERY` | An enabled advanced network config, in a supplied `Config` or instance. Auto-detection or multicast enabled on a supplied instance passed to `using()`. A supplied `Config` given to `PrivacyCluster.embedded(Config)` has auto-detection and multicast forced off, not refused |
| `MISSING_MEMBER_INTERFACE`, `UNBOUNDED_MEMBER_INTERFACE` | `tcp-ip` or `kubernetes` without `member.interface`, or with one that matches every address |
| `MISSING_TRUSTED_NETWORK` | A member reachable beyond its own host (it joins others, or its interface or advertised address is) was started without the trusted-network declaration. In the starter that is `dataprism.hazelcast.trusted-network: true`; in plain Java it is `ClusterSecuritySettings.withTrustedNetwork(true, ranges, ...)`. A solo, loopback-only member needs none |
| `INVALID_TRUSTED_RANGE` | A declared trusted range is not an IPv4 CIDR block, or is neither inside the private blocks nor `/24` or longer |
| `PUBLIC_MEMBER_INTERFACE` | The rule is reachability beyond the host, not a classification of the address: a member that joins others, or whose interface, advertised address, bind-any setting or bound address lies outside the private blocks and the declared trusted ranges. The plain-Java entry points judge the addresses the sockets really listen on after the member starts, as well as those configured |
| `MISSING_CLUSTER_KEY`, `CLUSTER_KEY_MISMATCH`, `UNSEALED_CLUSTER_STATE`, `CLUSTER_SETTINGS_MISMATCH`, `UNSAFE_HAZELCAST_SERIALIZATION` | The sealed-state checks: the cluster or name key is absent or incomplete, the cluster's sentinel does not authenticate under any key this member holds, a 0.8 member starts with no verified 0.8 member present and finds entries in an unsealed pre-0.8 map (the cutover is not rolling), a wrapper's pause lease, clock skew tolerance or key ids differ from the instance's first, or a supplied `Config` or instance has no allowlisting serialization filter or enables user-code deployment, Jet or SQL. See [Shared state](#shared-state) and [configuration](configuration.md#dataprismhazelcast) |
| `LEGACY_OVERSIGHT_STATE` | The cluster's oversight map holds a scope pause written by 0.7.x, in a key form 0.8 does not read. Starting would let a paused scope resume unasked, so the member refuses; the message names no scope. Upgrading from 0.7 needs a full restart of every member: stop them all, then start them on 0.8, so the old cluster state is gone. A rolling upgrade is not supported. See [Migrating from 0.7.x to 0.8.0](migration-0.8.md#breaking-a-hazelcast-cluster-needs-a-full-restart-from-07) |

The two bold rows are the cross-mode refusals: a setting for one join mode
never silently does nothing under another.

## Ports

| Port | Use |
|---|---|
| 8080 | The MCP endpoint (`server.port`) |
| 5701 | Hazelcast member traffic (`dataprism.hazelcast.member.port`). Never publish it |
| `dataprism.operator.port` | The operator surface, when enabled. There is no fixed default |

The member port must differ from the other three. The image declares `EXPOSE
5701` so tooling can see it; that is documentation, not publication. Do not run
`docker run -P` or `docker run --publish-all`, which publish every exposed port,
including 5701, on random host ports. Publish 8080 explicitly with `-p`.

## Docker Compose

The example in `docker/multi-instance/` runs two servers. Each lists both
members by fixed address on a private `cluster` network and binds only that
subnet, so a member does not listen on the `default` network. It publishes 8080
for one server on loopback and does not publish 5701. It needs Docker Compose
2.24.4 or later.

!!! warning "A Compose network is not a security boundary"
    The example is a local demo only. It sets `trusted-network: true`, and that
    assertion holds only on a Linux Docker engine where you have checked that a
    container on another network cannot route to the member port. It does not
    hold on OrbStack or Docker Desktop, which may route to it across networks.
    Whether a container on another Docker network can route to the `cluster`
    addresses depends on the engine. OrbStack was observed to route across
    Docker networks: a container on the `default` network only could not use
    the members' `default` addresses but did reach the `cluster` addresses on
    port 5701. Docker Desktop may behave the same (not tested). Linux Docker's
    network isolation is expected to block it (not tested here). Treat the example as a
    local proving setup. In production, isolate 5701 with a host firewall, a
    `NetworkPolicy` or a private network.

A live run of this example formed a two-member cluster (`Members {size:2`) on
both servers.

```yaml
--8<-- "multi-instance/compose.yaml:cluster-env"
```

## Kubernetes

Members find each other through a headless service in DNS mode:

```yaml
--8<-- "multi-instance/kubernetes.yaml:k8s-service"
```

The pod environment selects the mode:

```yaml
--8<-- "multi-instance/kubernetes.yaml:k8s-join"
```

DNS mode (`service-dns`) needs no Kubernetes API access and no RBAC. API mode
(`service-name`) calls the Kubernetes API, so the pods need a service account
whose role grants `get` and `list` on `endpoints` and `pods` in the namespace,
and the token must be mounted. The complete ServiceAccount, Role and
RoleBinding are in the commented block at the end of
`docker/multi-instance/kubernetes.yaml`. Set exactly one of the two properties.

In both modes a member looks for the others on its own
`dataprism.hazelcast.member.port`, whatever port the Service names. Every pod
must therefore use the same port, and the `NetworkPolicy` must admit it;
otherwise each pod runs alone, and startup does not refuse. If you change the
port, change it in the `NetworkPolicy`, and also in the headless Service and the
`containerPort`, so that the manifest stays true. Then restart all pods
together, not one by one: a pod on the new port does not find those on the old
one, and the cluster's state, pauses included, is lost.

Hazelcast reads another discovery port before this one, from the first of these
that is not empty: the system property `hazelcast.kubernetes.service-port`, an
environment variable of that same name, and the environment variable
`HAZELCAST_KUBERNETES_SERVICE_PORT`. If it is not the member port, startup
refuses with `INVALID_CLUSTER_PORT`: remove it. Kubernetes sets the last one
itself, to the Service's port, when the namespace has a Service named
`hazelcast-kubernetes` with a cluster IP: rename that Service, or set
`enableServiceLinks: false` in the pod spec.

## Network isolation is your responsibility

Member traffic is plaintext and unauthenticated in OSS Hazelcast 5.7.0. The
cluster name is a label, not a secret: it does not stop a process that can reach
the port from joining. A process that joins can read and write every map. Of
what it can reach, the approvals and counters are plain, so it can read them,
**forge an APPROVED approval and bypass four-eyes**, and **reset read budgets and
rate limits**. It can delete a re-identification entry, which is lost for good,
and it can delete or overwrite the pause document, which cannot lift a pause but
pauses everything. The sealed maps make forgery fail, not reachability. This
includes a plain Hazelcast *client* configured with the cluster name: it can
connect to a `tcp-ip` or `kubernetes` member's port and read or write maps. A
`none` member refuses both members and clients.

`trusted-network: true` is how you state that this is not possible on your
network, and the isolation below is what makes the statement true. Data Prism
does not provide it:

- Use a private network for the members, enforced by a host firewall or your
  platform. A Docker `internal` network is not enough on every engine (see
  [Docker Compose](#docker-compose)).
- On Kubernetes, enforce a `NetworkPolicy` on port 5701, shown below. It only
  works if your network plugin enforces policies: flannel and kind's default do
  not. A pod with `hostNetwork` bypasses it, so allow none in the namespace.
- The policy admits any pod labelled `app: data-prism`, so "only Data Prism
  members" means anyone who can create pods in that namespace. Run the members in
  a dedicated namespace.
- Or use a service mesh with mutual TLS between pods.
- Never publish 5701 to a host, a load balancer or the internet.
- Set `member.interface` so the member listens only on the member network.

```yaml
--8<-- "multi-instance/kubernetes.yaml:k8s-networkpolicy"
```

Once that policy selects the pods, every other ingress is denied, port 8080
included, until you add an allow rule for your ingress.

## Using the starter

The starter declares Hazelcast 5.7.0, but Spring Boot's dependency management in
your own build overrides that declaration. An application that embeds the starter
gets 5.7.0 only if its build says so; without that, it can get an older Hazelcast
(0.4.0 shipped 5.5.0).

- With `spring-boot-starter-parent`, set the property:

    ```xml
    <properties>
      <hazelcast.version>5.7.0</hazelcast.version>
    </properties>
    ```

- When you import `spring-boot-dependencies`, add your own entry. The property
  override does nothing for an imported BOM:

    ```xml
    <dependencyManagement>
      <dependencies>
        <dependency>
          <groupId>com.hazelcast</groupId>
          <artifactId>hazelcast</artifactId>
          <version>5.7.0</version>
        </dependency>
      </dependencies>
    </dependencyManagement>
    ```

- With Gradle and the Spring dependency-management plugin:

    ```groovy
    ext['hazelcast.version'] = '5.7.0'
    ```

0.4.0's multi-member behaviour was only ever exercised on 5.5.0 in the server
module.

## Plain Java: `PrivacyCluster.using()`

An application that starts its own Hazelcast instance and hands it to
`PrivacyCluster.using(instance, ...)` must make the instance meet what Data Prism
cannot change afterwards. `using()` refuses an instance that does not, with
`UNSAFE_HAZELCAST_SERIALIZATION`. The instance needs:

- A `java-serialization-filter` with defaults disabled that allows what
  `PrivacyCluster.requiredSerializationFilter()` returns and names no other prefix
  or package. Set that filter on the `Config`, or one that also names classes of
  your own. A hand-built filter must include
  `com.hazelcast.internal.partition.PartitionStateVersionMismatchException`.
- A non-empty Management Center `trustedInterfaces` list. An empty list is
  unrestricted. `PrivacyCluster.embedded` sets it to `255.255.255.255`, an address
  that matches nothing, so no Management Center can connect; which addresses a
  list of yours names is your responsibility.
- Phone-home off (`hazelcast.phone.home.enabled` set to `false`), no memcache
  protocol, and a REST API that enables no group beyond `HEALTH_CHECK`.
- No Jet, no user-code deployment and no global serializer that overrides Java
  serialization.

An instance in a cluster that joins others also needs the trusted-network
declaration (`ClusterSecuritySettings.withTrustedNetwork(true, ranges, ...)`) and
the cluster and name keys, as above. `PrivacyCluster.embedded(Config)` forces
these settings on and refuses the rest; `using()` can only check them.

### Keys and snapshots

The environment-variable resolver belongs to the packaged server
(`ServerIntegrationsConfiguration`), and it exists only when
`dataprism.privacy.hmac-key.environment-variable` is set. The starter and the
autoconfigure module define no `HmacKeyReferenceResolver` bean, so with the
starter alone an `environment-variable` reference is not resolved and startup
refuses. Supply a reviewed `HmacKeyReferenceResolver` bean. In the packaged
server, a cluster key or a name key given as `provider-reference` is refused with
`MISSING_KEY_PROVIDER` unless you supply such an extension that resolves it.

Never restore one snapshot of a running process, container or virtual machine
more than once. A member seals each entry with a nonce counter, and every restored
copy continues the same counter under the same key, which reuses an AES-GCM nonce
and breaks the encryption. Restart from a fresh start, not from a copy.

## Operations

What an operator sees when members start, rejoin or fill the pause document.

- **A member that starts or rejoins can refuse tool calls with
  `CLUSTER_LOCK_TIMEOUT`.** For about one tick interval after a peer's write, until
  the peers republish their member cards, the call can be refused. A start-up card
  write waits up to Hazelcast's 5 second backup timeout. Both pass without
  action. Retry the call, and see [A lock someone holds](#a-lock-someone-holds).
- **`endScope` is refused with `OVERSIGHT_UNAVAILABLE` until the first pause
  document exists.** After a full cluster start that takes about one pause lease,
  30 seconds by default. The same code is returned while the document is absent,
  unreadable or not accepted by the freshness gate.
- **The pause document has a cap.** It holds at most 8,176 non-`all` elements.
  Nothing removes an element in 0.8, because garbage collection of resumed
  pauses is deferred: a resumed pause still counts. Past the cap, a further pause
  of a tool or a scope is refused with `CLUSTER_OPERATION_REFUSED`, which fails
  closed, and a pause of everything still works. The recovery is a planned full
  restart of the cluster, which empties the document. Do not script pause and
  resume in a loop, because each pause uses an element for good.
- **Four log lines, all at `WARN`, name pause-document events.** They are log
  prefixes, not codes a client sees. Each is rate limited.

| Log prefix | What it means |
|---|---|
| `PAUSE_DOCUMENT_LAPSED` | The document is not fresh on this member, so reads refuse until the gate passes again |
| `PAUSE_DOCUMENT_FRESH` | The document is fresh again after a lapse |
| `PAUSE_DOCUMENT_MAINTENANCE_FAILED` | A background step that keeps the document current did not complete. The line names the step and the exception class only. The next tick tries again |
| `PAUSE_DOCUMENT_WRITE_DID_NOT_LAND` | An operator's pause was not written to the cluster. It is held and enforced on this member, but the cluster may not have it. Read the pause state before relying on it |

## Failure behaviour

An entry lives on an owner and one backup. Losing one member loses nothing.
Losing the owner and the backup of an entry together loses that entry:

- The **pause document** is one sealed entry. If both copies are lost it is
  absent, and an absent document means everything is paused, so losing it
  refuses calls until a member writes a new document. It does not reopen a
  paused path.
- **Budgets** and **caller-rate windows** reset when their holders leave.
- **Approvals** pending on the lost members are gone and must be requested again.
- The **re-identification index** cannot be recomputed. It is a store, and its
  durability is the cluster's durability. It is also LRU-evicted at 100,000
  entries per member, and an evicted entry is lost for good.
- Identity entries are recomputed, with no change to any answer.

Scaling to zero loses everything held only in memory.

### A lock someone holds

Reading the budget, counting a caller's requests and creating or deciding an
approval each take a short cluster lock on the entry they change. A lock that
another member, a slow member or something on the member port holds no longer
hangs the request thread. Each lock wait is at most `dataprism.hazelcast.lock-timeout`
(default two seconds), after which the call is refused with `CLUSTER_LOCK_TIMEOUT`.
The failed lock wait changes nothing, but a call is several steps, and a step that ran
before it stays done: see [what a cluster refusal leaves behind](#what-a-cluster-refusal-leaves-behind)
before you retry. A call that takes several locks waits
at most n times the timeout in total, for n locks. These calls take more than one:
creating an approval (three: the id claim, the requester's pending entry and the
approval entry), deciding an approval (the entry's lock, and after the decision has
committed the pending entry's lock), and ending a scope or forgetting its approvals
(up to three for each approval of the scope, one after another):

- A tool call refused at admission, or a read refused by the budget, returns
  `CLUSTER_LOCK_TIMEOUT` and is audited as `DENY:CLUSTER_LOCK_TIMEOUT`. A held lock
  is therefore not reported as an exhausted budget. A budget failure that is not a
  lock timeout, such as an unreachable cluster, still refuses the read as before.
- Re-identification (request, approve and collect) answers `CLUSTER_LOCK_TIMEOUT`
  as its refusal code, audited as `DENY:CLUSTER_LOCK_TIMEOUT`, and the operator API
  answers it with `503` and `{"code":"CLUSTER_LOCK_TIMEOUT"}` for approve, reject
  and the re-identification endpoints. The pause, resume, state and approval-read endpoints
  can return it only with a custom `OversightState` or `ApprovalStore`: the shipped
  Hazelcast pause state and the read paths take no lock. Earlier versions answered
  `REIDENTIFICATION_UNAVAILABLE` and `503 OVERSIGHT_UNAVAILABLE` there. Any other
  store failure still gets those two codes.

Every lock is leased for five times the lock timeout (ten seconds with the
default), so none can be held for ever. A lock only bounds a wait. Every call
that changes an approval, an id claim or a pending entry runs while this thread
holds that key's lock, taken with the timeout, so none of them waits for a lock
another member holds beyond the timeout. None of the checks depends on still
holding the locks: the id is claimed with `putIfAbsent`, the cap is enforced by
one entry processor, and a decision is a compare-and-set. An owner paused past
its lease therefore cannot let a second approval with the same id, or a requester
over the cap, through.

- **Approve and reject never wait unboundedly after they commit.** A decision
  commits its new status and its expiry in one step, under the entry's lock. The
  entry's lock is then released, and only after that does the call take the
  requester's pending lock, for at most the timeout, to release the slot. If that
  lock times out or the release fails, the decision still stands and is
  returned. The slot stays counted until the sweep removes it, which only
  over-counts: the requester may be refused a new approval for a little longer,
  never allowed more. Each release skipped this way is counted in
  `dataprism.approval.release.skipped`.
- **Forget and end scope refuse rather than half-release.** Ending a scope (or
  forgetting its approvals) takes each approval's lock, removes the approval, and
  only then releases its pending slot and its id claim, each under its own bounded
  lock and only if the token still matches. A guard is never released while its
  approval exists. If an approval's lock times out, that approval, its claim and
  its slot are left in place, the others are still handled, and at the end the
  call is refused with `CLUSTER_LOCK_TIMEOUT`. Call it again once the lock is free. A
  slot or claim whose lock times out after its approval was removed is skipped,
  counted in `dataprism.approval.release.skipped`, and removed by the sweep; the call
  does not fail for it.
- The pending sweep and the claim sweep only take locks they get at once, and skip
  the others until the next interval.

`endScope` deletes the scope's identity, re-identification and budget entries
under a bounded lock per key, on one shared deadline, then tombstones the
scope's pauses in the pause document as its last step; it deletes no pause flags
(`ScopeIdentityIndex.java:142-149` and `:170`). Ordinary writes to the identity and
re-identification caches, and a budget reserve, release or subject update, also
take their key's lock first, bounded by `lock-timeout`. If someone else holds that
lock, the call is refused with `CLUSTER_LOCK_TIMEOUT` once the wait ends; it does
not hang. One budget write is the exception: once a scope has a total, a read's
add to that total takes no lock and waits, without a bound, on a lock someone
else holds on the total's key (`HazelcastScopeBudget.java:180-189`).

If Hazelcast rejects a lock or its lease, or an id-claim or pending-count
operation fails, the call is refused with `CLUSTER_OPERATION_REFUSED`. The
message names no key, scope, principal or approval id, and the original cause is
chained on the exception and logged once as its class name only, at `WARN`,
never its message. Every caller sees the code itself, as it sees
`CLUSTER_LOCK_TIMEOUT`:

- A tool call refused at admission (the approval store or the caller rate limiter)
  returns `CLUSTER_OPERATION_REFUSED` and is audited as
  `DENY:CLUSTER_OPERATION_REFUSED`.
- A read whose budget lock Hazelcast rejects is refused as
  `refused: CLUSTER_OPERATION_REFUSED at $`, audited as
  `DENY:CLUSTER_OPERATION_REFUSED`, and no source is called. A budget failure that
  is not a rejected lock, such as an unreachable cluster, still refuses the read as
  `SCOPE_READ_BUDGET`.
- Re-identification answers it as its refusal code, and the operator API answers
  `503` with `{"code":"CLUSTER_OPERATION_REFUSED"}` for approve, reject
  and the re-identification endpoints. The pause, resume, state and approval-read
  endpoints can return it only with a custom `OversightState` or `ApprovalStore`.

Treat it as retry later, and tell an operator if it persists, after reading
[what a cluster refusal leaves behind](#what-a-cluster-refusal-leaves-behind): not
every call can simply be repeated. A real duplicate id
still gets `IllegalArgumentException("duplicate approval id")`, and the two are
never confused. One way to see the new code: set
`hazelcast.lock.max.lease.time.seconds` below five times the lock timeout.
A lost write quorum keeps its own `SplitBrainProtectionException`, as
described below.

#### What a cluster refusal leaves behind

`CLUSTER_LOCK_TIMEOUT` and `CLUSTER_OPERATION_REFUSED` say that one step could not take
or use a cluster lock. The step that failed changed nothing. Steps that ran earlier in
the same call are not undone, so "nothing was changed" is not true of the call as a
whole. This is what may already have happened when each path returns either code, with
the shipped Hazelcast stores:

| Path and step that failed | Already done by the same call | What to do |
|---|---|---|
| Tool call, the caller rate limiter's lock | Nothing. The pause checks only read. | Retry. |
| Tool call, approval-gated tool, consuming an approval | One allowance of the caller's rate limit was used, if a per-caller limit is set. No approval was consumed: a consume that cannot take its lock does not commit. | Retry. The approval, if there was one, is still usable. |
| Tool call, approval-gated tool, creating the approval | The rate-limit allowance was used. A lock refusal comes before anything is written. A `CLUSTER_OPERATION_REFUSED` can come after the id claim, the requester's pending count or the entry was written; some are undone; the rest, and any undo that fails, stay until expiry or the sweep. | Retry. A pending approval that was left is found and answered as `APPROVAL_PENDING` with its id. A count that was left can answer `TOO_MANY_PENDING` until it expires. |
| Tool call, the read budget (after admission) | The rate-limit allowance was used. If the tool is approval-gated, admission consumed the approval, and an approval that was consumed is not restored. The budget did not count this read. No source was called. | Retry. An approval-gated tool needs a fresh approval first: repeat the call to get `APPROVAL_REQUIRED`, and have a different person approve it. |
| Re-identification `request` (four-eyes), creating the approval | As for creating a tool-call approval. No `ALLOW:REQUESTED` event is written for a refused request. | Retry. A pending request that was left counts against `maxPendingPerRequester` until it expires. |
| Re-identification `approve` and operator `approve` or `reject` | No stored state from this call. For `approve`, `ALLOW:APPROVED` is already written, followed by a `DENY:<code>` under the same `correlationId` unless that `DENY` could not be written, in which case the `ALLOW` stands alone and overstates (see the pairing rule in [the audit log](audit.md)). A refused `reject` writes a `DENY` only. These two codes come from the entry's lock, before the decision commits, and the pending-count release after a commit never refuses (see "Approve and reject never wait unboundedly after they commit" above). Another operator may have decided it meanwhile. | Re-read the approval (`find`, or `GET /operator/approvals/{id}` and its `status` field) and retry only if `status` is still `PENDING`. A different failure of an approve, such as a timeout that loses the reply, can follow a decision that did commit (see the residual under [Approvals under a partition](#approvals-under-a-partition)); re-read for that too. |
| Re-identification `collect`, consuming the approval | Nothing. A consume that cannot take its lock does not commit. | Retry the same `collect`. Once a consume has committed, `collect` does not return either code; a later failure (the lookup or the audit write) leaves the approval consumed, and a new request is needed. |
| Operator `pause`, `resume`, `state`, approvals list and read | The shipped Hazelcast pause state and the approval reads take no lock, so they do not return these codes. A custom `OversightState` could. `resume` writes its audit event before it changes the state, so an event `ALLOW:RESUMED` does not prove the resume took effect. | Read `GET /operator/state` before retrying a pause or a resume. |
| Ending a scope or forgetting its approvals | The scope's identity, re-identification, budget and pause entries were deleted first. Approvals handled before the failure were removed. Their claims and slots are released on a best effort basis: a release that cannot take its lock is skipped, so a claim or slot can stay until the sweep or its expiry even when the call succeeds, and each skip is counted in `dataprism.approval.release.skipped`. A lock timeout leaves only the approvals it hit and the call carries on with the rest. A `CLUSTER_OPERATION_REFUSED` stops at the approval it hit, and the approvals after it are not tried. | Call it again once the cluster accepts locks. It removes what is left. |

What a failed step leaves behind errs towards refusing: a pending count or an id claim
is left too high, never too low, and until the sweep or the expiry removes it, the
requester may be refused a new approval a little longer.

**Upgrade caution.** Approvals, id claims and pending entries written before
this version are unreadable after it: the approval entry, the claim and the
pending owner each carry a creation token that the old values lack. They are
refused, never guessed. An old approval is unknown (re-request it), an old claim
keeps its id unusable until its entry is gone, when the claim sweep removes it, and an old pending entry refuses new approvals for that
requester, until the maps are emptied. The maps are not written to disk, so
stopping every member and starting the new version empties them. No member of the
old version may run together with members of the new one: an old member would
write values the new members cannot read, and cannot honour the tokens.

### Approvals under a partition

An approval is consumed, approved or rejected by a compare-and-set on its entry:
of any number of callers racing on any members, exactly one succeeds. Hazelcast's
locks give no such guarantee under split brain, so correctness does not rest on
them; they only bound the wait.

An approval id is claimed by `putIfAbsent` in `dataprism.approval.id.s1`, and the pending
cap is one entry processor on the requester's entry in `dataprism.approval.pending.s1`. A
creation claims the id (taking over a claim whose entry is gone), then reserves the cap (each pending id records the owner of the slot), then checks it still holds the claim, inserts the approval and checks again, and undoes in
reverse order when a step fails. An undo that fails can leave an id unusable, or a
requester over-counted, until the approval expires; it never under-counts, with the clock tolerance stated under Retention below. An approval
leaves the pending entry when it is approved, rejected or found expired, or when its scope
ends. Consuming an approval leaves its id claimed while the consumed entry still exists.

**The creation token.** Every creation generates a random token (a random UUID, which
carries no personal data and is derived from nothing). The token is stored in the approval
entry, in the id claim (the entry key and the token) and in the pending slot's owner (the scope
and the token). Every release, removal, withdrawal, undo, takeover, sweep and merge compares the
whole token, so a clean-up that belongs to one creation of an id cannot touch a later creation of
the same id in the same scope, even when the two requests are identical. Pending entries
hold approval ids, their expiries and the scope in clear. Claims hold nothing in clear: only
the keyed name of their approval entry and the random token.

**When an approval is usable.** An approval is usable by `find`, `findPending`, `approve`,
`reject` and `consumeApproved` only while the claim for its id names its entry key and its token.
Otherwise it is treated as unknown: `approve` and `reject` refuse with `UNKNOWN_APPROVAL`, and the
reads skip it. This covers a withdrawal that failed, a claim lost after the insert, a heal that
kept the entry of one creation and the claim of another, and entries in the old format. The claim
is read with a call that never waits. If the claim cannot be read back after the insert, creation
tries to remove its own entry by token while it still holds the entry's lock and refuses with
`CLUSTER_OPERATION_REFUSED`. If that removal fails too, the entry stays, and it is usable only
while its claim names it. In that case it is a `PENDING` approval that still needs an operator's
decision, it counts against the requester's cap, and it ends on its expiry.

**What the cap counts.** A pending approval stays counted until one of three things happens:
it leaves `PENDING` (the entry that owns the slot releases it); its expiry has passed on the clock
of the caller creating the next approval (the cap compares each id's expiry with that request's
creation time, so the count can differ by the clock difference between the callers that create
approvals); or the sweep removes it once its expiry plus one minute has passed on the sweeping
member's clock. Every other path only counts longer: a failed undo, a creator that lost its id
claim, a slot taken over by a later creator (the slot keeps the later expiry and is owned by the
latest writer), a release by an entry that does not own the slot, and a heal that finds the two
sides disagreeing on the owner (the slot then has no owner and stays until it expires). None of
those removes a slot early.

**Retention.** The requester's pending entry holds approval ids, their expiries and the
scope in clear, and the id claim holds only the keyed name of its approval entry and a random
token, so they must not outlive the approvals they guard by much, and they must never be
dropped early. The two are handled differently.

- A claim has **no TTL and depends on no clock**. It is valid if and only if the approval entry it
  names still exists. A claim whose entry is gone (expired, scope ended, or its creator died before
  inserting) is stale: the next creator of that id takes it over, by marking it, checking the old entry is
  still absent, and then naming itself, all by compare-and-set. A creator that was paused before its
  insert checks, after inserting, that it still holds the claim, and withdraws its entry and refuses if
  not, so a lock lease that ran out during the pause cannot let two approvals share an id. Stale claims
  that nobody re-creates are removed by the sweep below, which uses the same marking steps and never
  removes a claim whose entry exists. A lifetime for claims was tried and dropped: comparing lifetimes
  written by different members breaks under clock skew between members, and a claim that expires while
  its approval lives lets the id be created again.
- A pending entry has **no TTL**. Any TTL could drop an id that is still counted, and the
  requester could then pass the cap, which fails open. Instead every member runs a sweep, by
  default every five minutes, over the pending entries it owns. The sweep removes an id only
  when its expiry plus one minute has passed, and removes the entry when it is empty. The
  sweep is handed the time, so running it twice changes nothing more. Retention is therefore
  bounded by the approval's expiry, plus one minute, plus the sweep interval. Set the interval
  with `dataprism.hazelcast.approval-sweep-interval` (`PT1S` to `P1D`, default `PT5M`);
  anything else is refused at start with `INVALID_APPROVAL_SWEEP_INTERVAL`. From Java, pass it
  to the `PrivacyCluster.embedded` or `using` overload that takes a `Duration`. An entry the sweep cannot read is left in
  place, so the cap keeps refusing. A member that has lost the write quorum cannot sweep and
  tries again at the next interval.

The one-minute slack is also the tolerance for a caller whose clock runs behind the sweeping
member's. The same sweep removes stale id claims on the same schedule, skipping any id whose lock is held at that moment (its creator is running), so a claim outlives its
approval entry by at most the sweep interval. A creator that happens to be between its claim and its
insert when the sweep passes is refused, and can simply retry.

A partition still leaves each side with its own copy of the entry. Two protections
narrow what that allows.

- **After the heal, a used approval stays used.** If the two copies carry the same
  token, the approval map keeps the one furthest along: consumed, then rejected,
  then expired, then approved, then pending. If the tokens differ, the two are two
  creations of one id, one on each side; the copy already in the surviving cluster
  is kept, whatever the statuses, and the other creation is never resurrected. A
  copy that cannot be read is dropped. Hazelcast's default would have kept the larger
  side's copy, so an approval that one side had consumed could have become usable
  again. Budgets and rate windows are not merged this way: a merge can lose them
  or lower a count, so after a partition a caller may get more reads or requests
  than the limit. The id claims and pending entries merge so that a heal never
  frees a held claim and never lowers a requester's pending count: claims are
  kept (`PutIfAbsentMergePolicy`, which keeps the existing claim when the two values
  differ) and pending ids are united, each with its later expiry; an id whose owner
  (scope and token) differs between the sides keeps the later expiry and has no
  owner, so neither creation can release it. A heal can pair an entry with another
  creation's claim, because each map merges on its own; the entry is then not
  usable, which fails closed. Both maps take the same write quorum as the approval map. During the
  partition each side can still admit up to the cap, so after the heal a requester
  may briefly hold more pending approvals than the cap, and no new one is
  admitted until the extra expire or are decided.
- **The smaller side refuses.** Writes to the approval map (create, approve,
  reject, consume, and the claims and counts behind create) throw on a member that sees fewer members than
  `approval-minimum-members`, and admission turns that into `OVERSIGHT_UNAVAILABLE`.
  Reads still work. This needs no licence: it is the open-source split-brain
  protection, not the CP subsystem.

What can still happen: **one use per side, inside the detection window.** A member
learns it is on the smaller side only when Hazelcast removes the others from its
member list. A member that leaves or whose connection closes is noticed at once;
one that stops answering is noticed after Hazelcast's heartbeat timeout
(`hazelcast.max.no.heartbeat.seconds`, 60 seconds unless you changed it). In that
window both sides can consume the same approval once. After it, the smaller side
refuses and the heal keeps the consumed state.

What it costs: in a two-member `tcp-ip` cluster the default minimum is 2, so
losing either member stops approval-gated tools until it returns. That is
deliberate. Where one member is enough, set `approval-minimum-members: 1`, which
removes the protection and the cost, and accepts one use per side for the whole
partition. A minimum of 1 applies no protection at all. A member also refuses
approvals while it is the only one running of a cluster that needs more.

Consuming, approving or rejecting changes the value and sets the entry's expiry in one
entry-processor step, which compares the stored value with the one it read. It
either commits the new value with its expiry or changes nothing, so no crash or
failure can leave a status changed without its expiry. A decision retried by
Hazelcast after it was already applied is recognised as committed. One residual
remains: if the response to the remote compare-and-set is lost or times out
(`OperationTimeoutException`), `approve` or `reject` throws although the change may
have happened, and the approval is then `APPROVED` or `REJECTED`. A caller that gets a
failure from a decision should re-read the status (`find`) before treating the
failure as final. `reject` keeps this residual. `approve` does the re-read itself: when
it shows the caller's approval (`APPROVED` or `CONSUMED`), the lost reply is answered as
success. Even when the re-read cannot confirm it, the decision is audited, because
`approve` writes `ALLOW:APPROVED` before it commits; a refusal is then linked to it by a
`DENY` under the same `correlationId`, and the metric `dataprism.approval.decision.unconfirmed`
counts the calls where the outcome stayed unknown. The stored `expiresAt` is checked on
every use as well.

A `PrivacyCluster` you build yourself with `PrivacyCluster.using(instance)` gets
none of these map settings: not the merge policy, not the quorum and not the
no-eviction setting of `dataprism.approval.id.s1` and `dataprism.approval.pending.s1`.
Configure them on the instance, or accept the defaults above. `PrivacyCluster.embedded(Config)`
adds the merge policy but, unless you pass a minimum, not the quorum.
