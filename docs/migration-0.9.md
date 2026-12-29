---
title: Migrating to 0.9.0
description: What changes when upgrading from 0.8.0 to 0.9.0, from startup refusals and JSON source paths to number handling and new tools.
---

# Migrating from 0.8.0 to 0.9.0

This page lists changes in 0.9.0 that can stop something working, and new behaviour you will meet when you upgrade. A
section marked Breaking or Action needed needs action from some deployments; the others say what is different. Breaking
sections are the changes that the [CHANGELOG](changelog.md) lists under Breaking; it lists the Action needed ones under
other headings.

The page is written before 0.9.0 is released and does not cover every change of that release yet. In particular, it
does not cover per-source authorisation: see
[`dataprism.security-policy`: role sources](configuration.md#dataprismsecurity-policy-role-sources), because a 0.8
security policy is refused until it has `role-sources`.

## Action needed: stop every 0.8 member before you start 0.9

Stop all members of a cluster, then start the 0.9 ones. A mix of 0.8 and 0.9 members is not supported.

Stopping every member empties the cluster state, which is held only in memory:

- **Pauses are lifted.** Note the active ones before you stop, and issue each one you still need again after the
  restart, before callers return.
- **The re-identification index starts empty.** A pseudonym issued before the restart can no longer be re-identified, so
  finish any re-identification of earlier pseudonyms first.
- **Pending approvals are lost** and must be requested again.
- **Read counts start again**, so each scope has its full read budget.

See [Running multiple instances](multiple-instances.md).

## Breaking: JWT settings are Spring's own

Any key under `dataprism.security.jwt` is refused with `JWT_SETTINGS_MOVED`. `jws-algorithms` and
`public-key-location` under Spring's JWT settings are refused with `JWT_SETTINGS_UNSUPPORTED`.

```yaml
# 0.8.0
dataprism:
  security:
    jwt:
      issuer: https://issuer.example
      audience: data-prism-mcp
      jwk-set-uri: https://issuer.example/jwks

# 0.9.0
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: https://issuer.example
          audiences: data-prism-mcp
          jwk-set-uri: https://issuer.example/jwks   # optional
```

`issuer-discovery-uri` has no replacement. Leave `jwk-set-uri` unset, and the discovery document is read from
`issuer-uri` followed by `/.well-known/openid-configuration`.

The starter auto-configures the JWT decoder; a decoder that your application defines wins over it. The audit writer id
is taken from `spring.application.name` when `dataprism.audit.writer-id` is unset.

## Breaking: the topology defaults, and cluster settings need `embedded`

`dataprism.hazelcast.topology` now defaults to `single-node`, and the `MISSING_CLUSTER_TOPOLOGY` refusal is gone. A
cluster setting, or your own `PrivacyCluster` bean, without an explicit `topology: embedded` is refused with
`CLUSTER_SETTINGS_IGNORED`. 0.8.0 refused cluster settings with no topology, or with `single-node`, too. What is new is
the refusal of your own bean:

```yaml
# 0.8.0 with your own PrivacyCluster bean: starts. 0.9.0: CLUSTER_SETTINGS_IGNORED
dataprism:
  hazelcast:
    topology: single-node

# 0.9.0, with the same bean
dataprism:
  hazelcast:
    topology: embedded
```

Cluster settings that you give without a bean need `topology: embedded` and the settings in
[Running multiple instances](multiple-instances.md).

**What the default costs.** Replicas with no `dataprism.hazelcast` settings each run alone. Read budgets, link limits
and the pseudonym state each keeps (the identity cache) are per replica, not shared, and so are pauses, approvals and
caller rate limits. The pseudonyms themselves do not differ between replicas that have the same HMAC key. When the
topology is defaulted on Kubernetes (`KUBERNETES_SERVICE_HOST` is set), startup logs a WARN that replicas will not share
state.

## Breaking: cluster members on Kubernetes use `member.port`

With `join.mode: kubernetes`, a member now looks for the others on its own `dataprism.hazelcast.member.port`. All pods
must use the same port; if you change it, restart them all together. Startup refuses with `INVALID_CLUSTER_PORT` if a
Hazelcast setting gives discovery another port.

```sh
# Refused in 0.9.0 when member.port is not 5702:
-Dhazelcast.kubernetes.service-port=5702
# Remove it, and set the port once:
--dataprism.hazelcast.member.port=5702
```

The environment variables `hazelcast.kubernetes.service-port` and `HAZELCAST_KUBERNETES_SERVICE_PORT` count too.
Kubernetes sets the latter itself when the namespace has a Service named `hazelcast-kubernetes`.

## The identity resolver has a default

0.8.0 refused every start with no `IdentityResolver` bean and no explicit `dataprism.identity.resolver: pass-through`.
0.9.0 defaults the resolver to `pass-through` while exactly one source is served, so a 0.8 configuration that starts
needs no change for this. With two or more sources, a second `IdentityResolver` bean, a custom `ContextOrchestrator`
or none at all, the default is not used: startup still refuses with `MISSING_IDENTITY_RESOLVER` until you supply a bean
or set `pass-through`.

```yaml
# 0.8.0: one source, and no bean of your own. Without these lines, MISSING_IDENTITY_RESOLVER
dataprism:
  identity:
    resolver: pass-through

# 0.9.0: with exactly one source, the same configuration starts with or without them
```

## Breaking: JSON source fields are paths

Fields of a `json-sources:` catalogue are keyed by restricted JSONPath. A bare name still works as `$.<name>`.
`nested:` and `nested-catalogues:` are refused with `JSON_SOURCE_NESTED_CATALOGUE_RETIRED`. See
[the path grammar](configuration.md#the-path-grammar) for what is allowed and refused.

```yaml
# 0.8.0
fields:
  customerId: { identifier: true }
  address: { nested: address }
nested-catalogues:
  address:
    postcode: { classifications: [PII], namespace: ADDRESS, action: SYNTHESIZE }

# 0.9.0
fields:
  customerId: { identifier: true }
  $.address.postcode: { classifications: [PII], namespace: ADDRESS, action: SYNTHESIZE }
```

A 0.8 nested catalogue accepted an object or an array of objects at its field. If your API sends either form, declare
both paths, `$.address.postcode` and `$.address[*].postcode`, for each of its keys.

## Breaking: the `path` of a JSON source

A configured JSON source whose `path` is not a path under its `base-url` is refused with `JSON_SOURCE_PATH_INVALID`.
Before, a full URL replaced `base-url`, so the subject id went to that host, in plain HTTP too. `RestSource` refuses the
same paths with an `IllegalArgumentException`.

```yaml
# 0.8.0: refused in 0.9.0
base-url: https://loans.example/api
path: https://loans.example/api/loans/{subject}

# 0.9.0
base-url: https://loans.example/api
path: /loans/{subject}
```

## Action needed: the path of `base-url` is sent as configured

A percent-encoding in `base-url` is no longer encoded a second time. A `%XX` in the `path` of a record or JSON source
is sent as written.

```yaml
base-url: https://files.example/my%20api   # 0.8.0 sent my%2520api, 0.9.0 sends my%20api
path: /files/a%20b/{subject}               # 0.8.0 sent a%2520b, 0.9.0 sends a%20b

# to keep sending what 0.8.0 sent for the path:
path: /files/a%2520b/{subject}
```

## Breaking: the MCP path, the security chains and excluding the starter

```yaml
# refused with INVALID_HTTP_PATH: "/" or any path holding *
dataprism.transport.http.path: /
```

```yaml
# 0.9.0
dataprism.transport.http.path: /mcp
```

The starter now registers the MCP security chain, a catch-all chain, the caller-context extractor and a
`PrivacyMetrics` bean. A host with no chain of its own needs a JWT on every path but health. A servlet application
where the MCP chain does not register is refused with `MISSING_MCP_SECURITY`. See
[Auto-configured beans](configuration.md#auto-configured-beans) and [Load order](configuration.md#load-order).

Excluding the starter now takes four classes:

```properties
spring.autoconfigure.exclude=\
  io.github.aindriub.dataprism.spring.boot.DataPrismAutoConfiguration,\
  io.github.aindriub.dataprism.spring.boot.MetricsWiring,\
  io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport$Configuration,\
  io.github.aindriub.dataprism.spring.boot.McpSecurityWiring
```

## Action needed: the starter brings more

The starter brings `data-prism-connectors-rest`, which does nothing until `dataprism.json-sources.config-location` is
set; that key now works from `application.yaml`. Where it is set and its sources are not served, for example through
`@PropertySource`, startup refuses with `JSON_SOURCES_NOT_SERVED`. The starter also brings a Micrometer registry and no
Actuator.

## Action needed: refusal blocks and refusal types

A refused startup prints `Refusal: <exception name>: <CODE>`, for a connector refusal a `Where:` line, then `Set:`,
`Example:` and `Read:`. It never prints the exception's message, so a script that reads the message from the block must
read the code instead. Connector refusals that were `IllegalStateException` or `UncheckedIOException` are now
`core.refusal.StartupRefusalException`, which extends `IllegalArgumentException`.

```java
// 0.8.0
catch (IllegalStateException refused) { ... }
// 0.9.0
catch (StartupRefusalException refused) { refused.code(); refused.where(); }
```

`dataprism.sources.<name>` with no `base-url` refuses with `INVALID_SOURCE_URL`.

## Breaking: source declarations and YAML

A declared form source (`application/x-www-form-urlencoded` with a parameter, or `multipart/form-data`), a record body
labelled `US-ASCII`, and a record body whose `Content-Type` values disagree on the charset are refused with
`INVALID_DECLARED_SOURCE`.

```java
@PostExchange(url = "/loans", contentType = "application/x-www-form-urlencoded;charset=UTF-8")   // refused
@PostExchange(url = "/loans", contentType = "application/x-www-form-urlencoded")                 // 0.9.0
```

An anchor on a scalar value in a YAML file that Data Prism reads itself is refused with `UNSUPPORTED_CONFIG_YAML`
(`application.yaml` is not concerned):

```yaml
timeout: &t PT2S     # refused
timeout: PT2S        # 0.9.0
```

## Breaking: source names

A source name must match `[a-z][a-z0-9-]{0,63}` on every route, or startup refuses with `INVALID_SOURCE_NAME`, also on a
lazy start.

```java
// 0.8.0: starts, with a warning
public String sourceName() { return "LoanApi"; }
// 0.9.0
public String sourceName() { return "loan-api"; }
```

A rename changes the configuration keys (`dataprism.sources.<name>` and the `json-sources:` key), the name in the audit
(`sourceSystems` and the `<source>:` disposition keys, so older records no longer match), the alias, and links already
issued, which stop resolving after the restart. Labels in the tool schemas and `targetSources` entries are capped at 64
characters. A custom `ValueTokenSource` whose aliases have 65 to 128 code points worked in 0.8: `list_sources` now
refuses when it is called, not at startup. The gauge `dataprism.catalog.source_names.nonconforming`, its `Metric`
constant, `SourceCatalog.nonconformingNameCount()` and the startup WARN are removed.

## Breaking: descriptions that name another source

A `real-description` may no longer name another source, compared without case or punctuation, also inside a longer
word, or where the name is the source's host or a part of its adapter class. Startup refuses with
`SOURCE_DESCRIPTION_LEAKS_NAME`. Only a name lying whole inside the source's own name is allowed.

```yaml
# refused: names the source billing
real-description: "Loan records, matched with billing"
# 0.9.0
real-description: "Loan records"
```

Anything that parsed a source name out of a refusal path must read it from the audit entry: a path now starts at `$`.

## Breaking: case ids

A case id with `|` or a lone surrogate is refused with `INVALID_CASE`. Remove them before you upgrade; no pseudonym of
any other case id changes.

```text
0.8.0:  case id "team|2024"    accepted
0.9.0:  case id "team|2024"    INVALID_CASE; use "team-2024"
```

## Breaking: keys that nothing reads

Remove these three keys. Removing them changes nothing else.

```yaml
# 0.8.0: starts. 0.9.0: refused
dataprism:
  hazelcast:
    identity-cache-ttl: PT1H          # INVALID_HAZELCAST_TTL
  audit:
    credential-reference: AUDIT_REF   # INVALID_AUDIT_REFERENCE
  metrics:
    registry-reference: METRICS_REF   # INVALID_METRICS_REFERENCE
```

## Breaking: empty settings and dropped list entries

A setting with a default that is present but empty or blank, a `dataprism` section left empty above settings set
elsewhere, and an emptied `approval-required-tools` while another value names a tool are refused. Check environment
variables that expand to nothing, sections whose lines are all commented out, `{}` or `[]` sections in
`SPRING_APPLICATION_JSON`, and a tool list written under two spellings. See
[Empty settings](configuration.md#empty-settings).

```yaml
# refused
dataprism:
  privacy:
    scope-lifetime: ${SCOPE_LIFETIME:}
# 0.9.0: give a value, or remove the line
dataprism:
  privacy:
    scope-lifetime: PT8H
```

A list in environment variables with a gap, a leading zero in an index, numbered entries beside the one-value form, or
two spellings with different values is refused (`INVALID_CONFIG_SHAPE`, or Spring's own binding error for
`approval-required-tools`, `allowed-clients` and `config-location` spelt without underscores). See
[Dropped list entries](configuration.md#dropped-list-entries).

```sh
# refused: entry 0 is missing
DATAPRISM_AUDIT_ENTITY_TYPES_1=CUSTOMER
# 0.9.0
DATAPRISM_AUDIT_ENTITY_TYPES_0=CUSTOMER
```

## Breaking: size cap on one source value

A source value with more than 67,108,864 units (bytes of binary and characters of text, map keys included) is refused
with `SOURCE_TREE_TOO_LARGE`, also where the large part would have been redacted or removed, and under a response limit
raised above 64 MB.

```text
0.8.0:  a value with 70,000,000 characters of text in a field the profile removes   -> answered
0.9.0:  the same value                                                             -> SOURCE_TREE_TOO_LARGE
```

Return less from the adapter; the cap cannot be configured.

## Breaking: oversight beans

An application `ToolAdmission` or `OversightPolicy` bean is refused with `FORBIDDEN_PRIVACY_OVERRIDE`, and so is a
guarded bean in a parent context. `OversightState`, `ApprovalStore`, `CallerRateLimiter` and `ParameterFingerprinter`
stay replaceable.

```java
@MockitoBean ToolAdmission admission;          // refused in 0.9.0
@MockitoBean CallerRateLimiter rateLimiter;    // 0.9.0
```

## Action needed: custom rate limiters and admission in plain Java

A `CallerRateLimiter` of your own that does not override the new `tryAcquire` with a number of permits refuses any call
that asks for more than one. In a custom `ToolAdmission` (plain Java, or an application that builds its own
`HttpTransport`), every class that overrides `admit(caller, tool, scopeId, bindingFingerprint)` must also override
`admit(caller, tool, scopeId, bindingFingerprint, permits)` in the same class; otherwise any call of 2 or more permits
is refused `OVERSIGHT_UNAVAILABLE`, with one WARN that names the class.

## Breaking: numbers

A configured JSON source is read with every number exact, and tokens, hashes and subjects are made from one plain form
of a number.

- A comparison can now give `INCONSISTENT` for numbers that agreed as doubles, and the reverse.
- Tokens of a JSON number with a decimal point or an exponent, and of a Java-first number whose old text had a trailing
  zero or an exponent, change. A scope open during the upgrade sees both.
- A number id matches the requested id by its plain form only.
- The read budget counts one number once: `1200.0` and `1200`, or `1.1` and `1.10`, share one subject counter.
- A followed number is no longer asked for with an exponent. A target or key resolver that expected `1.0E7` has to take
  `10000000`, and a Java-first `BigDecimal` 1200 is asked for as `1200`, not `1.2E+3`.
- A passed-through number with a fraction or an exponent whose digits match a detector refuses the response:
  `4111111111111111.0` has the payment-card shape.
- A sensitive number refuses every written form of itself, within the limits the
  [CHANGELOG](changelog.md) states.
- A source whose body was not read exactly fails: a converter of your own that leaves a `double` or `float`, `NaN` or an
  infinity, or a decimal in a YAML body.

```text
a body {"balance": 12.5} that your own converter reads into a double
0.8.0:  answered
0.9.0:  that source fails; set DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS on the converter's mapper

a passed-through 1200.0
0.8.0:  shown as 1200.0
0.9.0:  shown as 1200
```

## Action needed: source values that are sensitive in one source

If a source is `REFUSED` with `VALIDATION_FAILED` after the upgrade, two sources may declare one value differently. Ask it alone with `targetSources`; if it answers, declare the field alike in both. Short values count too: a sensitive `true`, `1` or country code refuses every source of the call that shows the same one.

If you have a `ScrubbingEngine` of your own that wraps `ConfiguredJsonScrubbingEngine`, it must pass
`prohibitedValues` on, or calls to configured sources are refused with `RAW_VALUES_UNKNOWN`. A configured response over
the size caps now refuses the whole call. See [Extending Data Prism](extending.md).

## Action needed: sources over their caps

A source over its caps that cannot be cut is refused alone (`REFUSED:TOO_MANY_RECORDS` or
`REFUSED:RESPONSE_TOO_LARGE` in the audit). With links off, the caps are those of the whole call (500 records, 512 KiB
by default), and 0.8.0 refused the whole call for such a source. With links on, each source also has caps of its own (60
records, 64 KiB). A source over them is cut, marked `_truncated` and continued by a `next` link. One that cannot be cut,
for example one with a single 100 KiB text field, is refused even where 0.8.0 answered it. Return less from that source.

`compare_entity_sources` is left out: it neither cuts nor refuses a single source at these caps.

## Action needed: findings, comparisons and custom correlation

- Answers with configured JSON sources can now carry findings, so they are larger; the maximum response size applies.
- Handle `PARTIAL_OVERLAP` where you switch on `ConsistencyFinding.Kind`, and expect new findings.
- A custom `EntityCorrelationService` should read `SourceRecord.view()` when present; `SourceRecord` gains
  `requestedId`, a raw id that must never be logged. Code that deconstructs it with a record pattern needs the fourth
  component.
- A custom `ScrubbingEngine` that wraps `ConfiguredJsonScrubbingEngine` must delegate `recordView`.
- `ContextResponse.fieldsByNamespace` is held per source key, and `fieldsFor` takes `(sourceKey, namespace)`. A caller
  passing `Map.of()` compiles but gets an empty `identity`. `identity` of `compare_entity_sources` shows only the
  record's own values that a finding is about.
- A finding from your own `EntityCorrelationService` with a null or `NONE` namespace no longer adds to `identity`, and
  its `field()` is no longer looked up. 0.8.0 added that field, so `identity` now loses the value with no error.

## Action needed: new tools and capabilities

No role holds the new capabilities until you grant them.

```yaml
dataprism:
  security-policy:
    roles:
      investigator: [GET_ENTITY_CONTEXT, GET_ENTITY_CONTEXTS, FOLLOW, FOLLOW_BULK]
    role-sources:
      investigator: ["loans", "customers"]
```

**An approval on `get_entity_context` or `follow` does not cover the new tools.** `get_entity_contexts` reads what
`get_entity_context` reads, and `follow_bulk` follows what `follow` follows, but
`dataprism.oversight.approval-required-tools` matches the exact tool name and cannot name either: startup refuses with
`UNKNOWN_OVERSIGHT_TOOL`. So a caller with these capabilities reads without approval. If `get_entity_context` needs
approval, do not grant `GET_ENTITY_CONTEXTS`; if `follow` needs approval, do not grant `FOLLOW_BULK`.

- `get_entity_contexts` needs `GET_ENTITY_CONTEXTS` with its own sources. `tools/list` now always has the tool.
- `follow_bulk` needs `FOLLOW_BULK`, and is served only while links are on. It takes one permit for each link.
- A role that already holds `DESCRIBE_ENTITY_MODEL` can now call `describe_entity_model`.
- `LinkFollower.Refused` gains `exhausted`, `LinkFollower.Authorised` gains `expiry`, and `OrchestrationOptions` gains
  `batch` and `bulk`; its old constructors are kept.

## `real-names-scopes`

A bare `*` in `dataprism.catalog.real-names-scopes` opts in every scope, with no warning.
