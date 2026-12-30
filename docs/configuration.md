# Configuration contract

This is the deployment contract for Data Prism. It applies to both supported
surfaces:

- **Standalone server (primary product).** An operator runs the Streamable HTTP
  MCP server in front of existing APIs.
- **Spring Boot starter (embedded option).** An application supplies reviewed
  Java components and receives the same protected HTTP surface.

The two surfaces consume one `dataprism.*` vocabulary and construct one privacy
pipeline. They are not two implementations with subtly different security
rules. `data-prism-spring-boot-autoconfigure` binds and validates this contract
at startup. The example application's hand-built wiring is an implementation
detail, not a configuration API.

## Supported modes

| Mode | Supported use | Required inbound transport | Source integration |
|---|---|---|---|
| Standalone server | Protect existing APIs | Authenticated Streamable HTTP | Reviewed adapters added to the server with `-Dloader.path`, Java-first or the configuration-driven [JSON REST mode](#java-first-now-generic-json-as-a-separately-reviewed-extension) of the `data-prism-connectors-rest` jar |
| Spring Boot starter | Embed Data Prism in a Spring application | Authenticated Streamable HTTP | Application-owned `DataSourceAdapter` beans or `@DataPrismSource` declarations with annotated model types, or configured JSON sources; an `IdentityResolver` when two or more sources are served |
| Fixture development | Local examples and tests only | stdio, one fixed development principal | Fixture adapters only |

Stdio is never enabled for a protected API, never accepts production caller
credentials, and never represents multiple principals. A profile, environment
variable, Compose file, or agent configuration cannot turn it into a production
transport. Protected APIs use authenticated Streamable HTTP behind an OAuth2
resource server.

A non-servlet Spring application (`spring.main.web-application-type=none` or
WebFlux) using the starter at the default or explicit `mode: http` also
refuses startup rather than running with no MCP transport registered at all:
the Spring auto-configuration's `dataPrismMcpTransportPreflight` bean refuses
with `MCP_TRANSPORT_UNAVAILABLE` before any DataPrism singleton is
constructed. Four codes now mean "this deployment has no usable MCP
transport", each at a different layer: `STDIO_DEVELOPMENT_ONLY` (stdio
requested without fixture development), `STDIO_TRANSPORT_UNSUPPORTED` (stdio
requested inside a Spring context), `STANDALONE_HTTP_ONLY` (the standalone
server only supports protected HTTP), and `MCP_TRANSPORT_UNAVAILABLE` (HTTP
requested or defaulted, but the application is not a servlet web
application). A consumer keying on "no usable MCP transport" must match all
four.

## Configuration rules

- Configuration is server/operator controlled. MCP arguments cannot select a
  host, path, source, schema, field classification, caller, scope, purpose, or
  case identifier.
- A secret is supplied only by a reference to an approved secret provider or by
  the *name* of an environment variable. It is never a literal YAML value. A
  reference is sensitive operational metadata, but it is not secret material
  and may be logged only after review.
- A production deployment fails before accepting traffic when required
  configuration is absent, malformed, unsafe, or cannot be resolved. It must
  not start a server that silently protects no source.
- Names in this document use Spring's relaxed binding spelling. For example,
  `dataprism.security.caller-claims.principal` may bind to `callerClaims.principal` in Java.

### Strict keys in YAML configuration files

Six readers parse a YAML file by hand, not through Spring's property binding.
Each refuses a mistake at startup rather than loading a configuration that
protects less than the file says.

| Reader | Where the file comes from |
|---|---|
| `ModelDescriptors` | `dataprism.privacy.descriptor-file` |
| `ConfiguredJsonSources` | `dataprism.json-sources.config-location` |
| `PrivacyProfiles` | the bundled `privacy-profiles-default.yaml` (Spring), or `PrivacyProfiles.fromYaml(InputStream)` |
| `VocabularyRegistry` | the seven bundled vocabularies (Spring), or `VocabularyRegistry.builder().load(InputStream)` |
| `SecurityPolicy` | `SecurityPolicy.fromYaml(InputStream)`; the Spring path builds it from `dataprism.security-policy.*` properties instead |
| `RestSources` | `RestSources.fromYaml(InputStream)` |

Every refusal in the table below is an `IllegalArgumentException` whose
message starts with the stable code and `: `. The message names the kind of
file, the path to the mapping and the offending key (each path segment cut to
64 characters, control characters replaced), and never a value. Other
refusals from these readers keep their older messages, and some of those
(an unknown enum name, an unknown capability, a non-numeric band bound) do
repeat the configured schema value, which is useful to the operator; treat
those messages as operator-visible only. `ConfiguredJsonSources` is the
exception: its refusals do not show an unknown enum value.

| Code | Triggered by |
|---|---|
| `DUPLICATE_CONFIG_KEY` | a mapping, at any depth, with the same key twice. Before this, the last one silently won. This includes user-chosen names: two models, fields, profiles, sources or roles with the same name. |
| `UNKNOWN_CONFIG_KEY` | a key outside the allowed set of a fixed-schema mapping, at any depth: a root, a model, a field, a profile, a rule, a generalization rule, a source, `tls`, a vocabulary file, or `pools` (an unknown pool name is an unknown key). Before this, most readers ignored it. |
| `NON_STRING_CONFIG_SCALAR` | a string-typed field (a purpose, a path, a `base-url`, a `timeout`, a `subject`, `identifier`, `nonSensitive`, a `unit`, a vocabulary `id`, `locale`, `script` or pool entry, an enum name) written as a number, a boolean or an empty value. Quote it. |
| `INVALID_CONFIG_BOOLEAN` | a boolean-typed field (`exposed`, `descendable`, `override`, `identifier`) that is not exactly `true` or `false`. `yes`, `no`, `on`, `off`, `True` and `1` are refused: YAML 1.2 reads the first four as text, and 0.5.x read them as booleans. |
| `LEADING_ZERO_CONFIG_NUMBER` | a numeric-typed field (a band bound, a vocabulary `version`) written with a leading zero, such as `010`, `0777` or `-01`. 0.5.x read these as octal. A plain `0` and a decimal such as `0.5` are fine. The parser cannot tell a quoted `"010"` from `010`, so quoting does not help; write `10`. |
| `UNSUPPORTED_CONFIG_YAML` | an alias (`*name`), an anchor (`&name`) or an explicit tag (`!custom`, `!!int`). Only plain YAML is accepted: an alias would be read as the text of its anchor name, and a tag changes how a scalar resolves behind the readers' checks. An anchor on a key is refused too. A tag on a key cannot be seen by the parser; the key is still read as its plain text, so it has no effect. |
| `INVALID_CONFIG_SHAPE` | a section that is present but not the required shape: `classifications`, `generalization`, `fields`, `pools`, `roles` and `tls` must be mappings, and each pool must be a list. An empty value (`fields:` with nothing after it) is also refused; omit the key instead. Before this they were silently ignored. |
| `NULL_LIKE_CONFIG_SCALAR` | a string field whose text is `~`, `Null` or `NULL`. YAML 1.2 does not make these null here, and 0.5.x read `~` as absent. Quoting does not help (the parser cannot tell the two apart); write the text you mean. An empty value or lower-case `null` in a string field is `NON_STRING_CONFIG_SCALAR`. |
| `TRAILING_CONFIG_CONTENT` | a second YAML document (`---` followed by more), or anything after the first. A bare trailing `---` counts as a second, empty document and is refused; a `...` document-end marker is accepted. |

A file whose text is not YAML, or whose root is not a mapping, is still
reported as "could not be read". A configured JSON source file is refused with
`JSON_SOURCE_CONFIG_INVALID`, and the refusal gives the line of a YAML syntax
error.

A configuration that loaded on 0.5.x may now refuse to start. This is
intended: each of these used to change what the file meant without any error.

The Spring path reports a refusal from the descriptor file as
`INVALID_MODEL_DESCRIPTOR_FILE` and does not repeat the file's content. The
reader's inner code (for example `UNKNOWN_CONFIG_KEY` or `DUPLICATE_CONFIG_KEY`)
is chained as the cause, so the operator learns which rule the file broke. The
cause carries the code, the document path and the key name only, never a value;
a reader message that has no code is not chained.

**Quoting rule.** A value that must be text and could be read as something
else has to be quoted. `timeout: PT2S` and `model-version: customer-v1` are
fine as written, but `model-version: 1.0` is a number, so write
`model-version: "1.0"`. A value that starts a YAML number (`1`, `1.5`, `true`)
in a string field is `NON_STRING_CONFIG_SCALAR`.

`ConfiguredJsonSources` shares its tls and key handling with `RestSources`, so
it is subject to the same rules; unlike 0.5.x it also refuses an unknown root
key other than `json-sources` and `tls`.

## `dataprism.*` vocabulary

The table lists every `dataprism.*` group. A setting is **mandatory** when it has
no default and startup refuses without it, and **optional** when it has a default,
is derived from another setting, or is not needed. "Mandatory with X" applies only
once X is chosen. Future releases may add keys only with a contract update;
unknown keys are configuration errors for the relevant group.

### The mandatory settings

A protected HTTP deployment must give all of these. None has a default.

- `spring.security.oauth2.resourceserver.jwt.issuer-uri` and `.audiences`
  (`MISSING_JWT_ISSUER`, `MISSING_JWT_AUDIENCE`); `jwk-set-uri` is optional.
- `dataprism.security.caller-claims.principal`, `.roles` and `.investigation`
  (`MISSING_CALLER_CLAIM`).
- `dataprism.security-policy.purposes` and `.roles` (`EMPTY_PURPOSE_LIST`,
  `MISSING_ROLE_POLICY`), and `dataprism.security-policy.role-sources` for each
  role that can use a tool (`MISSING_ROLE_SOURCES`).
- A case authorisation decision: `case-authorisation: token-trusted` or a
  `CaseAuthorizer` bean (`MISSING_CASE_AUTHORIZER`).
- A client allowlist decision: `allowed-clients`, `client-allowlist: unrestricted`
  or a `ClientAllowlist` bean (`MISSING_CLIENT_ALLOWLIST`).
- `dataprism.privacy.hmac-key.key-id`, and one of `environment-variable` and
  `provider-reference` (`MISSING_HMAC_KEY_REFERENCE`).
- `dataprism.audit.sink` (`MISSING_AUDIT_SINK`).
- `dataprism.audit.writer-id`, unless `spring.application.name` is set
  (`MISSING_AUDIT_WRITER`).
- `dataprism.identity.resolver` or an `IdentityResolver` bean, only with two or
  more sources or an orchestrator of your own (`MISSING_IDENTITY_RESOLVER`).

A starter application also supplies two things that are beans rather than
settings: at least one source (`MISSING_SOURCE_ADAPTER`) and an
`HmacKeyReferenceResolver` (`MISSING_KEY_PROVIDER`). The packaged server brings
the key resolver; the starter does not.

Other settings become mandatory below a choice: one of `dataprism.audit.file-path`
and `dataprism.audit.directory` with `sink: hash-chained` (`directory` also needs
`checkpoint.file-path`), the cluster settings with `topology: embedded` unless your
application supplies its own `PrivacyCluster` bean, the settings of an enabled
surface (links, re-identification, the operator surface), and
`base-url` and `timeout` with each named source.

| Group | Mandatory or optional, and default | Secret-bearing | Invalid or absent value |
|---|---|---|---|
| `dataprism.transport` | Optional: `mode` defaults to `http` and `http.path` to `/mcp`. `mode: stdio` is refused unconditionally by the Spring auto-configuration, so it is not a reachable value for either the standalone server or the Spring Boot starter; the fixture-development stdio path is `data-prism-integration-tests`'s hand-built entry point, which never goes through this property | No | Refuse startup for an unknown mode, a non-rooted/invalid path, `mode: stdio` (`STDIO_TRANSPORT_UNSUPPORTED`), or `mode: http`/default on a non-servlet application, which has no MCP transport bean at all (`MCP_TRANSPORT_UNAVAILABLE`) |
| `dataprism.security.jwt` | **Retired.** The JWT settings are Spring's own `spring.security.oauth2.resourceserver.jwt.*`: `issuer-uri` and `audiences` are mandatory, `jwk-set-uri` is optional; see [Defaults and derived settings](#defaults-and-derived-settings). Any key under `dataprism.security.jwt` is refused | Location is not a secret; any client secret is out of scope and forbidden here | Refuse startup with `JWT_SETTINGS_MOVED` for any `dataprism.security.jwt` key; for a missing issuer or audience, an invalid HTTPS URI (`INVALID_JWT_LOCATION`; plain HTTP is refused, local addresses included), or an unreachable/mismatched issuer at validation time |
| `dataprism.security.caller-claims` | Mandatory: `principal`, `roles` and `investigation`, the trusted investigation or case attribute. Purpose remains server policy, not a caller-selected mapping | No | Refuse startup for blank, duplicate, or reserved mappings, or mappings that would derive scope/purpose/case from tool arguments |
| `dataprism.security-policy` | Mandatory: `purposes` and `roles` (at least one of each), and `role-sources` for every role with a capability other than `EXPOSE_SOURCE_NAMES`: see [`dataprism.security-policy`: role sources](#dataprismsecurity-policy-role-sources). Case authorisation and the client allowlist are each an explicit decision with no default: see [`dataprism.security-policy`: case authorisation and client allowlist](#dataprismsecurity-policy-case-authorisation-and-client-allowlist) | No | Refuse startup for an empty purpose list, an unknown capability, blank role/purpose, or a role with no capabilities; for a tool role with no source pattern (`MISSING_ROLE_SOURCES`), `role-sources` for a role that cannot use a source (`INVALID_SOURCE_ROLE`), a pattern outside the grammar (`INVALID_SOURCE_PATTERN`) or a full name that is not registered (`UNKNOWN_SOURCE_PATTERN`); for an application `SourceVisibility` bean (`FORBIDDEN_PRIVACY_OVERRIDE`); and for an undecided case authorisation or client allowlist, or an inconsistent decision (ten codes, listed in that section) |
| `dataprism.privacy` | Optional: `profile` defaults to `DEFAULT`; `locale` defaults to the locale-neutral vocabulary; no `dataprism.*` property loads a custom profile file; the server and starter load the bundled `privacy-profiles-default.yaml`, whose profiles `DEFAULT` and `STRICT` both set `unclassified: FAIL_REQUEST`, refusing the source whose record holds a field nobody classified (that source is withheld and marked `REFUSED`; the call is refused only when every source that answered is refused); `scope-lifetime` defaults to `PT8H`; `descriptor-file` is optional and, when unset, no descriptor file is ever read and classification comes from annotations alone | No | Refuse startup for an unknown profile, an application `PrivacyPolicyResolver` bean that would replace the framework's profile-backed resolver, unsupported locale, or non-positive scope lifetime. A configured `descriptor-file` also refuses startup — never falling back to the annotation-only resolver — if the path does not exist, does not name a readable file, has no `models` section, or declares `undeclaredFields: NON_SENSITIVE` for a type; each failure names the property, never a line of the file's contents |
| `dataprism.privacy.hmac-key` | Mandatory: `key-id` and exactly one of `environment-variable` and `provider-reference`; the selected key is pinned for each scope | **Yes, by reference** | Refuse startup if a literal key is configured, the reference is blank/unresolvable, the key is too weak, or `key-id` cannot be resolved; never fall back to a generated key |
| `dataprism.audit` | Mandatory: `sink`, one of `approved-sink`, `slf4j`, `hash-chained`, and `writer-id` unless `spring.application.name` is set, from which it is otherwise derived; `writer-id` applies to every sink. Mandatory with `sink: hash-chained`: exactly one of `file-path` and `directory`, and `checkpoint.file-path` with `directory`. Mandatory with `sink: approved-sink`: an `AuditSink` bean. The other keys are optional | Key material is **yes, by reference** | Refuse startup for `credential-reference` set at all (`INVALID_AUDIT_REFERENCE`: Data Prism does not read it), for an unknown sink, missing required sink reference, a hash-chained sink's file path missing or unusable, or an invalid writer identity, or none when both `writer-id` and `spring.application.name` are unset (`MISSING_AUDIT_WRITER`); do not downgrade to no or `slf4j` auditing; `entity-types` is optional, empty by default (see [`dataprism.audit`](#dataprismaudit)); an entry that does not match `[A-Za-z][A-Za-z0-9_-]{0,63}` refuses with `INVALID_AUDIT_ENTITY_TYPE` |
| `dataprism.correlation` | Optional. `inbound.header` is unset, which disables the feature; `inbound.format` `opaque`; `inbound.pattern` the strict default; `inbound.required` `false`; `outbound.header` unset. See [`dataprism.correlation`](#dataprismcorrelation) | No | Refuse startup for the refusals listed under [`dataprism.correlation`](#dataprismcorrelation) |
| `dataprism.limits` | Optional; each default is the framework default. See [`dataprism.limits`](#dataprismlimits) | No | Refuse startup for a zero or negative value, a response size that does not fit in an `int`, a `request-timeout` shorter than `per-source-timeout`, or a per-source cap out of range, with `INVALID_REQUEST_LIMITS`; and for an application `RequestLimits` bean, including one registered as a raw `FactoryBean` (`FORBIDDEN_PRIVACY_OVERRIDE`) |
| `dataprism.batch` | Optional. `default-size` is `16`, `ceiling` `64`; the other keys have the defaults in [`dataprism.batch`](#dataprismbatch) | No | Refuse startup for a size that is not a positive whole number or is above the ceiling, a scope size entry that cannot be read, a response size below `dataprism.limits.max-response-size`, or a deadline below `per-source-timeout`, with `INVALID_BATCH_SETTING` |
| `dataprism.bulk` | Optional. `max-links` is `100`; the other keys have the defaults in [`dataprism.bulk`](#dataprismbulk) | No | Refuse startup for a limit that is not a positive whole number, `max-exception-links` above `max-links`, or a deadline below `per-source-timeout`, with `INVALID_BULK_SETTING` |
| `dataprism.catalog` | Optional. `unselected-source-limit` is `8`; `real-names-scopes` is empty. See [`dataprism.catalog`](#dataprismcatalog) | No | Refuse startup for a non-positive limit, a limit above `dataprism.limits.max-sources`, or a malformed scope pattern (`INVALID_CATALOG_SETTING`); for a source description that breaks a catalog rule (`INVALID_SOURCE_DESCRIPTION`, `SOURCE_DESCRIPTION_LEAKS_NAME`); for a bad chainable declaration (`INVALID_CHAINABLE_FIELD`); and for an application catalog, options or query bean (`FORBIDDEN_PRIVACY_OVERRIDE`) |
| `dataprism.paging` | Optional. `list-sources.page-size` is `25`, `list-sources.max-page-size` is `100`, `lifetime` is `PT15M`. See [`dataprism.paging`](#dataprismpaging) | No | Refuse startup for a non-positive value, or a page size above the maximum (`INVALID_PAGING_SETTING`), and for more registered sources than one default page with no `dataprism.links.key-id` (`MISSING_PAGING_KEY`) |
| `dataprism.links` | Optional: `enabled` is `false`, so no result carries `_links` and `follow` is not registered. Mandatory with `enabled: true`: `key-id` and `keys.<key-id>.*`, which page links also need while links are off. The other keys have the defaults in [`dataprism.links`](#dataprismlinks) | **Yes, by reference** | Refuse startup for a key that does not resolve, or no key with links enabled (`LINK_KEY_UNRESOLVED`), is under 32 bytes (`LINK_KEY_WEAK`), or has the id or the material of the pseudonymisation key (`LINK_KEY_SHARED`), a lifetime that is not a duration of at least one second or `scope` (`INVALID_LINK_LIFETIME`), a limit out of range or a key id outside 1 to 16 characters of `A-Z`, `a-z`, `0-9`, `_` and `-` (`INVALID_LINK_LIMIT`), a `dataprism.paging.lifetime` above `dataprism.links.lifetime` with links enabled (`INVALID_PAGING_SETTING`), a link-issuing tool in `dataprism.oversight.approval-required-tools` without `follow`, or a gated `follow` without `follow_bulk` while a role has `FOLLOW_BULK` (`FOLLOW_NOT_APPROVAL_GATED`), a member that joins a cluster through `tcp-ip` or `kubernetes`, or supplies its own `PrivacyCluster` (even of one member), with sealed links in use and no limiter declared as `ClusterWideLinkAttemptLimiter` (`MISSING_SHARED_LINK_LIMITER`), and, for a cluster or name key with the id or material of a link key, `CLUSTER_KEY_SHARED` or `NAME_KEY_SHARED` |
| `dataprism.key-resolvers` | Optional. `max-targets` is `5`, `timeout` is `PT2S`, `budget-cost` is `1`. See [`dataprism.key-resolvers`](#dataprismkey-resolvers) | No | Refuse startup for a `max-targets` outside 1 to 16, a non-positive `timeout` or `budget-cost` (`INVALID_KEY_RESOLVER_SETTING`), two `KeyResolver` beans for one pair or one name (`DUPLICATE_KEY_RESOLVER`) and a malformed one (`INVALID_KEY_RESOLVER`) |
| `dataprism.metrics` | Optional: `sink` defaults to `micrometer` when Micrometer is on the classpath, and the starter brings a Micrometer registry, so `MISSING_METRICS_SINK` is met only without it; the framework's no-op implementation is for fixture development only; production requires an approved sink/registry binding | No: Data Prism reads no metrics credential | Refuse startup for `registry-reference` set at all (`INVALID_METRICS_REFERENCE`: Data Prism does not read it), and in production for an unknown or absent required sink; metrics failures after startup remain fail-safe and cannot change a privacy decision |
| `dataprism.hazelcast` | Optional: `topology` defaults to `single-node` and is one of two supported choices: `embedded` shares the read budget, pause state, approvals and rate limits across members that have joined one cluster, and is the one a multi-instance deployment must choose; `single-node` is the default and a real, supported choice, but its state is per process, so each replica runs alone and a configured budget of 100 becomes 100 times the number of running processes. Startup logs a WARN when the topology is defaulted and `KUBERNETES_SERVICE_HOST` is set. Mandatory with `embedded`, unless your application supplies its own `PrivacyCluster` bean, beside which these settings are refused (`CLUSTER_SETTINGS_IGNORED`): `cluster-name` and `join.mode`; with `join.mode` `tcp-ip` or `kubernetes` also `member.interface`, `trusted-network` and a cluster key and name key (see [`dataprism.hazelcast`](#dataprismhazelcast)). With `embedded`, `cluster-name` (never `dev`), `join.mode` (`tcp-ip`, `kubernetes` or `none`), `join.members`, `join.kubernetes.namespace`, `join.kubernetes.service-name` or `service-dns`, `member.port` (default 5701), `member.interface` and `approval-minimum-members` are the cluster properties, `lock-timeout` (default `PT2S`) bounds every cluster lock wait, and `approval-sweep-interval` (default `PT5M`) sets how often each member sweeps pending approvals; see [`dataprism.hazelcast`](#dataprismhazelcast). Identity-cache TTL follows the privacy scope regardless of topology; re-identification index defaults to `false`; persistence/MapStore defaults to disabled | No | Refuse startup for an unknown topology (`UNSUPPORTED_HAZELCAST_TOPOLOGY`), `embedded` with the optional Hazelcast dependency absent from the classpath (`MISSING_SHARED_BUDGET`, never a silent fall back to the per-process budget), persistence or a MapStore switched on, which no setting allows (`UNSAFE_HAZELCAST_PERSISTENCE`), TLS references (`HAZELCAST_TLS_UNSUPPORTED`: member TLS is not available in the open-source distribution), a missing or reserved cluster name (`MISSING_CLUSTER_NAME`, `RESERVED_CLUSTER_NAME`), a missing or unsupported join mode (`MISSING_CLUSTER_JOIN`, `UNSUPPORTED_CLUSTER_JOIN`), invalid members, Kubernetes join, port or interface (an invalid `member.interface`, or a `hazelcast.*` address property that makes a single member reachable; `INVALID_CLUSTER_MEMBERS`, `INVALID_KUBERNETES_JOIN`, `INVALID_CLUSTER_PORT`, `INVALID_CLUSTER_INTERFACE`), a member port shared with another listener (`CLUSTER_PORT_SHARED`), cluster settings that would be ignored, or an application-supplied `PrivacyCluster` bean without `embedded` (`CLUSTER_SETTINGS_IGNORED`), `identity-cache-ttl` set at all (`INVALID_HAZELCAST_TTL`: Data Prism does not read it), a lock timeout outside `PT100MS` to `PT30S` (`INVALID_LOCK_TIMEOUT`), an approval sweep interval outside `PT1S` to `P1D` (`INVALID_APPROVAL_SWEEP_INTERVAL`), an approval minimum that is below 1, above the listed members or set with `none`, or, with approvals in use, a `tcp-ip` member that cannot be counted (`INVALID_APPROVAL_QUORUM`), or, with approvals in use (approval-required tools set or re-identification enabled), `kubernetes` or a `tcp-ip` hostname member and no minimum (`MISSING_APPROVAL_QUORUM`), or an enabled index without its required controls (`MISSING_REIDENTIFICATION_CONTROLS`) |
| `dataprism.oversight` | Optional. `approval-required-tools` defaults to empty; `approval-ttl` `PT15M`; `caller-rate-limit.requests` unset (no limit); `caller-rate-limit.window` `PT1M`; `max-pending-per-requester` `5` | No | Refuse startup for an unknown tool name (`UNKNOWN_OVERSIGHT_TOOL`), a non-positive limit, window, TTL or cap (`INVALID_OVERSIGHT_LIMIT`), or approval-required tools or a rate limit without `dataprism.operator.enabled` (`OVERSIGHT_REQUIRES_OPERATOR_SURFACE`) |
| `dataprism.reidentification` | Optional: `enabled` defaults to `false`; `four-eyes` to `true`; `approval-ttl` `PT15M`; `max-pending-per-requester` `5`. Mandatory with `enabled`: `purposes`; a role with `APPROVE` in `roles` while `four-eyes` is `true`; `dataprism.hazelcast.topology: embedded`; `dataprism.hazelcast.reidentification-enabled: true`, which needs `reidentification-controls-reference`; and `dataprism.operator.enabled: true` | No | Refuse startup for the refusals listed under [`dataprism.reidentification`](#dataprismreidentification) |
| `dataprism.operator` | Optional: `enabled` defaults to `false`; `address` follows `server.address` when unset. Mandatory with `enabled`: `port`, `required-audience` and `required-scope` | No | Refuse startup for an enabled surface missing any of the required three (`MISSING_OPERATOR_SECURITY`), sharing `server.port` (`OPERATOR_PORT_SHARED`), using the MCP audience (`OPERATOR_AUDIENCE_SHARED`), or an `address` that does not resolve (`INVALID_OPERATOR_ADDRESS`); and `dataprism.reidentification.enabled=true` without the `data-prism-reidentification` module on the classpath (`REIDENTIFICATION_MODULE_MISSING`) |
| `dataprism.identity` | Optional while exactly one source is served: `resolver` defaults to `pass-through`. Mandatory (this setting or an `IdentityResolver` bean) with two or more sources, or with a custom orchestrator or none | No | Refuse startup for a value other than `pass-through` (`UNSUPPORTED_IDENTITY_RESOLVER`), or `MISSING_IDENTITY_RESOLVER`: see [`dataprism.identity.resolver`](#dataprismidentityresolver) |
| `dataprism.json-sources` | Optional: `config-location` is unset, so no configured JSON source exists | No | Refuse startup where it is set and not served (`JSON_SOURCES_NOT_SERVED`), and for a source file that breaks a rule: see [the JSON section](#java-first-now-generic-json-as-a-separately-reviewed-extension) |
| `dataprism.sources` | Optional group. Mandatory with each named source: a server-controlled HTTPS `base-url` and a positive `timeout`, one entry per configured Java-first REST adapter | mTLS key, trust material, and service credentials are **yes, by reference**. Data Prism does not read these references and gives the source no client certificate; only the deployment's own adapter can act on them | Refuse startup for duplicate names, an unapproved/non-HTTPS URL (local fixture exception only), user-info/query/fragment in a base URL, invalid timeout, one mTLS reference without the other (`INVALID_SOURCE_MTLS`), or a configured source without its explicit adapter bean |

`dataprism.sources.<name>` is intentionally limited to transport parameters
owned by a reviewed adapter: `base-url`, `timeout`, and mTLS/service credential
references. Data Prism checks the shape of those references and does not read
them: it gives the source no client certificate, and only the deployment's own
adapter can act on them. The entry is not a generic request template. An adapter owns
the endpoint path, response type, source-name aliasing, and conversion to an
annotated LLM-exposed model.

### Property reference for the keys the group table summarises

The jar ships Spring configuration metadata (`META-INF/spring-configuration-metadata.json`), so
an IDE completes and describes `dataprism.*` keys in YAML and properties files. This only
concerns the keys above: your own `@ConfigurationProperties` classes are unaffected. Their binding
happens at runtime and needs no processor; add `spring-boot-configuration-processor` to your own
build only if you want IDE metadata for your own properties. A build test keeps this
document and that metadata in step in both directions.

Each key below is also described in the group table above. Defaults here are the values in code.
The second column says whether a key is mandatory, mandatory with a choice, optional, or refused.
The keys of the other groups have their own tables further down, and are optional unless the text
there says otherwise.

| Property | Default | Mandatory or optional | Meaning |
|---|---|---|---|
| `dataprism.transport.mode` | `http` | optional | The inbound transport. `stdio` is refused |
| `dataprism.transport.http.path` | `/mcp` | optional | The rooted path of the MCP endpoint: one exact path, so `/` and any path containing `*` are refused (`INVALID_HTTP_PATH`) |
| `dataprism.transport.fixture-development` | `false` | optional | Local fixture development only; never for a protected deployment |
| `dataprism.security.jwt` | unset | refused | Retired: any key under it is refused with `JWT_SETTINGS_MOVED`. Use `spring.security.oauth2.resourceserver.jwt.*` |
| `dataprism.security.caller-claims.principal` | unset | mandatory | The claim carrying the caller principal |
| `dataprism.security.caller-claims.roles` | unset | mandatory | The claim carrying the caller roles |
| `dataprism.security.caller-claims.investigation` | unset | mandatory | The trusted claim carrying the investigation or case attribute |
| `dataprism.security-policy.purposes` | unset | mandatory | The permitted purposes; at least one |
| `dataprism.security-policy.roles` | unset | mandatory | Map of role name to the capabilities it holds; at least one role |
| `dataprism.security-policy.role-sources` | empty | mandatory for each role that can use a tool | Map of role name to the source patterns it may use. Required for every role with a capability other than `EXPOSE_SOURCE_NAMES`; a source that no pattern matches is denied. See [role sources](#dataprismsecurity-policy-role-sources) |
| `dataprism.security-policy.case-authorisation` | unset (no default) | mandatory without a `CaseAuthorizer` bean | Only `token-trusted`: trust the case claim in the token without assignment checks. Unset, supply a `CaseAuthorizer` bean |
| `dataprism.security-policy.allowed-clients` | unset (no default) | mandatory without `client-allowlist` or a bean | The clients allowed to call, each matched exactly. Unset, supply a `ClientAllowlist` bean or set `client-allowlist` |
| `dataprism.security-policy.client-allowlist` | unset (no default) | mandatory without `allowed-clients` or a bean | Only `unrestricted`: allow every client. Cannot be combined with `allowed-clients` |
| `dataprism.privacy.profile` | `DEFAULT` | optional | The privacy profile, `DEFAULT` or `STRICT` |
| `dataprism.privacy.locale` | `neutral` | optional | The vocabulary locale; `neutral` selects the locale-neutral vocabulary |
| `dataprism.privacy.scope-lifetime` | `PT8H` | optional | The privacy scope lifetime; positive. See [Defaults and derived settings](#defaults-and-derived-settings) for what it caps |
| `dataprism.privacy.hmac-key.key-id` | unset | mandatory | The HMAC key pinned for each scope. Required |
| `dataprism.privacy.hmac-key.environment-variable` | unset | mandatory without `provider-reference` | The name of the environment variable holding the key |
| `dataprism.privacy.hmac-key.provider-reference` | unset | mandatory without `environment-variable` | A reference to a key provider |
| `dataprism.privacy.hmac-key.value` | unset | refused | Refused if set: a literal key is never accepted |
| `dataprism.audit.sink` | unset | mandatory | `approved-sink`, `slf4j` or `hash-chained`. Required in production |
| `dataprism.audit.writer-id` | unset | mandatory without `spring.application.name` | The writer identity in the audit trail, used by every sink. Derived from `spring.application.name` when unset; with both unset, startup refuses with `MISSING_AUDIT_WRITER` |
| `dataprism.audit.credential-reference` | unset | refused | Refused if set: Data Prism does not read it |
| `dataprism.audit.entity-types` | empty | optional | Optional entity type names; each matches `[A-Za-z][A-Za-z0-9_-]{0,63}` |
| `dataprism.metrics.sink` | `micrometer` | optional | `micrometer`. The default applies only when Micrometer is on the classpath; with it absent and no value set, startup refuses `MISSING_METRICS_SINK`. The starter brings Micrometer, so a starter application meets this refusal only if it excludes it |
| `dataprism.metrics.registry-reference` | unset | refused | Refused if set: Data Prism does not read it |
| `dataprism.hazelcast.topology` | `single-node` | optional | `embedded` or `single-node`. With `single-node` each replica runs alone |
| `dataprism.hazelcast.cluster-name` | unset | mandatory with `embedded`; refused beside your own `PrivacyCluster` | The cluster name for `embedded`; never `dev` |
| `dataprism.hazelcast.identity-cache-ttl` | unset | refused | Refused if set: Data Prism does not read it. The identity cache follows the privacy scope lifetime |
| `dataprism.hazelcast.join.mode` | unset | mandatory with `embedded`; refused beside your own `PrivacyCluster` | `tcp-ip`, `kubernetes` or `none` |
| `dataprism.hazelcast.join.members` | empty | mandatory with `tcp-ip` | `host` or `host:port` entries for `tcp-ip` |
| `dataprism.hazelcast.join.kubernetes.namespace` | unset | mandatory with `kubernetes` | The Kubernetes namespace to join in |
| `dataprism.hazelcast.join.kubernetes.service-name` | unset | mandatory with `kubernetes`, or `service-dns` | The service name (API mode); exactly one of this and `service-dns` |
| `dataprism.hazelcast.join.kubernetes.service-dns` | unset | mandatory with `kubernetes`, or `service-name` | The service DNS name (DNS mode) |
| `dataprism.hazelcast.member.port` | unset | optional | The member port; 5701 when unset |
| `dataprism.hazelcast.member.interface` | unset | mandatory with `tcp-ip` or `kubernetes` | The network interface the member binds. Required for `tcp-ip` and `kubernetes` (`MISSING_MEMBER_INTERFACE`); a value that matches every address is refused (`UNBOUNDED_MEMBER_INTERFACE`). Refused with `none` |
| `dataprism.hazelcast.trusted-network` | `false` | mandatory with `tcp-ip` or `kubernetes` | Your assertion that only Data Prism members can reach the member port (`dataprism.hazelcast.member.port`, 5701 by default). Required for `tcp-ip` and `kubernetes` (`MISSING_TRUSTED_NETWORK`). Approvals and counters on that port are unsealed, so anyone else who can reach it can read and forge them; a private address is not a trusted network. On Kubernetes the shipped NetworkPolicy admits every pod labelled `app: data-prism`, so there "only Data Prism members" means anyone who can create pods in the namespace: run the members in a dedicated namespace. The policy protects only where the cluster's network plugin enforces NetworkPolicy (some, such as flannel and kind's default, do not) and no pod uses `hostNetwork`. Setting it, to either value, is refused (`CLUSTER_SETTINGS_IGNORED`) with `single-node`, with `none` and beside your own `PrivacyCluster` |
| `dataprism.hazelcast.member.trusted-ranges` | empty | optional | IPv4 CIDR blocks you trust beyond the private ones (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `127.0.0.0/8`), for the member interface and the advertised addresses. A block outside the private ones must be `/24` or longer; an entry that does not parse or is wider is refused (`INVALID_TRUSTED_RANGE`, naming the entry's index). Read only where `trusted-network` is `true`; refused (`CLUSTER_SETTINGS_IGNORED`) where that property is. A member started with one outside the private blocks logs one WARN line with the count |
| `dataprism.hazelcast.security.cluster-key.key-id` | unset | mandatory with `tcp-ip` or `kubernetes` | The identifier of the current cluster key. Required for `tcp-ip` and `kubernetes`, with exactly one of the two sources below; optional with `none`, but then the name key is required too. No dot |
| `dataprism.hazelcast.security.cluster-key.environment-variable` | unset | mandatory with `tcp-ip` or `kubernetes`, or `provider-reference` | The environment variable that holds the current cluster key, resolved by the same reviewed resolver as the privacy HMAC key. Exactly one of this and `provider-reference` |
| `dataprism.hazelcast.security.cluster-key.provider-reference` | unset | mandatory with `tcp-ip` or `kubernetes`, or `environment-variable` | A reference to the current cluster key in the key provider. Exactly one of this and `environment-variable` |
| `dataprism.hazelcast.security.cluster-key.value` | unset | refused | Refused if set (`LITERAL_SECRET_FORBIDDEN`): a literal key is never accepted |
| `dataprism.hazelcast.security.cluster-key.next.key-id` | unset | optional | Optional, for a rotation: a cluster key every member reads and none writes. Needs a current key; must differ from every other key id |
| `dataprism.hazelcast.security.cluster-key.next.environment-variable` | unset | optional | The environment variable that holds the `next` key. Exactly one of this and `next.provider-reference`, with a `next.key-id` |
| `dataprism.hazelcast.security.cluster-key.next.provider-reference` | unset | optional | A reference to the `next` key in the key provider. Exactly one of this and `next.environment-variable`, with a `next.key-id` |
| `dataprism.hazelcast.security.cluster-key.previous.key-id` | unset | optional | Optional, for a rotation: the cluster key being retired. Needs a current key; must differ from every other key id |
| `dataprism.hazelcast.security.cluster-key.previous.environment-variable` | unset | optional | The environment variable that holds the `previous` key. Exactly one of this and `previous.provider-reference`, with a `previous.key-id` |
| `dataprism.hazelcast.security.cluster-key.previous.provider-reference` | unset | optional | A reference to the `previous` key in the key provider. Exactly one of this and `previous.environment-variable`, with a `previous.key-id` |
| `dataprism.hazelcast.security.cluster-key.next.value` | unset | refused | Refused if set (`LITERAL_SECRET_FORBIDDEN`): a literal key is never accepted |
| `dataprism.hazelcast.security.cluster-key.previous.value` | unset | refused | Refused if set (`LITERAL_SECRET_FORBIDDEN`): a literal key is never accepted |
| `dataprism.hazelcast.security.name-key.key-id` | unset | mandatory with `tcp-ip` or `kubernetes` | The identifier of the name key, a separate key from every cluster key. Required for `tcp-ip` and `kubernetes`; optional with `none`, but then the cluster key is required too. No dot |
| `dataprism.hazelcast.security.name-key.environment-variable` | unset | mandatory with `tcp-ip` or `kubernetes`, or `provider-reference` | The environment variable that holds the name key. Exactly one of this and `provider-reference` |
| `dataprism.hazelcast.security.name-key.provider-reference` | unset | mandatory with `tcp-ip` or `kubernetes`, or `environment-variable` | A reference to the name key in the key provider. Exactly one of this and `environment-variable` |
| `dataprism.hazelcast.security.name-key.value` | unset | refused | Refused if set (`LITERAL_SECRET_FORBIDDEN`): a literal key is never accepted |
| `dataprism.hazelcast.lock-timeout` | `PT2S` | optional | How long a call waits for a cluster lock before it is refused with `CLUSTER_LOCK_TIMEOUT`; from `PT100MS` to `PT30S`. Every lock is leased for five times this, so none is held for ever; locks bound waits only. A lock or lease Hazelcast rejects is refused with `CLUSTER_OPERATION_REFUSED` |
| `dataprism.hazelcast.approval-sweep-interval` | `PT5M` | optional | How often each member sweeps the pending-approval entries and approval-id claims it owns; from `PT1S` to `P1D`, a `Duration`. A shorter interval clears leftovers sooner at the cost of more cluster calls. Fixed when the cluster is built, so it is refused with `single-node` and beside an application-supplied `PrivacyCluster` (`CLUSTER_SETTINGS_IGNORED`) |
| `dataprism.hazelcast.approval-minimum-members` | unset | optional; mandatory in some clusters with approvals (see its meaning) | The fewest members that must see each other for approvals to change. Unset: a majority of the distinct `join.members` with `tcp-ip`, 1 with `none`; required with `kubernetes`, and with a hostname among `tcp-ip` members, when approvals are in use (`dataprism.oversight.approval-required-tools` set or `dataprism.reidentification.enabled`); the quorum is not computed or required otherwise |
| `dataprism.hazelcast.reidentification-enabled` | `false` | optional; must be `true` with re-identification | Keeps the re-identification index in the cluster |
| `dataprism.hazelcast.persistence-enabled` | `false` | optional | Leave it `false`: `true` is refused with `UNSAFE_HAZELCAST_PERSISTENCE`, and no setting allows it |
| `dataprism.hazelcast.map-store-enabled` | `false` | optional | Leave it `false`: `true` is refused with `UNSAFE_HAZELCAST_PERSISTENCE`, and no setting allows it |
| `dataprism.hazelcast.reidentification-controls-reference` | unset | mandatory with `reidentification-enabled` | A reference to the reviewed re-identification controls |
| `dataprism.hazelcast.tls-key-reference` | unset | refused | Refused if set: member TLS is not available in the open-source distribution |
| `dataprism.hazelcast.tls-trust-reference` | unset | refused | Refused if set: member TLS is not available in the open-source distribution |
| `dataprism.sources.<name>.base-url` | unset | mandatory with each named source | The server-controlled HTTPS base URL of one source. For a `@DataPrismSource` source: the path of `base-url` is sent as you configure it. A percent-encoding is kept byte for byte, a character that a URI cannot carry is percent-encoded as UTF-8, and `//` is merged into `/`. An encoded dot segment (`%2e`) in it is refused like a plain one |
| `dataprism.sources.<name>.timeout` | unset | mandatory with each named source | The positive request timeout of one source |
| `dataprism.sources.<name>.service-credential-reference` | unset | optional | A reference to the service credential of one source. Data Prism does not read it; only the deployment's own adapter can act on it |
| `dataprism.sources.<name>.mtls.key-reference` | unset | optional | A reference to the mTLS client key material of one source. Data Prism does not read it and gives the source no client certificate; only the deployment's own adapter can act on it |
| `dataprism.sources.<name>.mtls.trust-reference` | unset | optional | A reference to the mTLS trust material of one source. Data Prism does not read it and gives the source no client certificate; only the deployment's own adapter can act on it |

### Representative protected deployment

This illustrates names and shape only. The values named with `*_REF` are
references, not secrets, and the configuration binder must reject a literal
key, password, token, or private-key value.

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: https://issuer.example.internal
          audiences: data-prism-mcp
          jwk-set-uri: https://issuer.example.internal/.well-known/jwks.json
dataprism:
  transport:
    mode: http
    http:
      path: /mcp
  security:
    caller-claims:
      principal: sub
      roles: roles
      investigation: investigation_id
  security-policy:
    # A real deployment supplies a CaseAuthorizer bean and lists its allowed clients here
    # (allowed-clients: [client-a, client-b]); these two settings are the explicit opt-out.
    case-authorisation: token-trusted
    client-allowlist: unrestricted
    purposes: [investigation]
    roles:
      investigator: [GET_ENTITY_CONTEXT]
    role-sources:
      # The sources the role may use. "*" (with the quotes) is every source.
      investigator: ["customer"]
  privacy:
    profile: DEFAULT
    locale: neutral
    scope-lifetime: 8h
    hmac-key:
      key-id: v1
      environment-variable: DATAPRISM_HMAC_KEY_REF
  audit:
    sink: approved-sink
    writer-id: ${HOSTNAME}
  metrics:
    sink: micrometer
  hazelcast:
    topology: single-node   # see multiple-instances.md for embedded and its cluster settings
    reidentification-enabled: false
  sources:
    customer:
      base-url: https://customer-api.internal
      timeout: 2s
      # Data Prism does not read these references and gives the source no client
      # certificate. Only your own adapter can act on them.
      mtls:
        key-reference: CUSTOMER_MTLS_KEY_REF
        trust-reference: CUSTOMER_MTLS_TRUST_REF
```

The Spring Boot starter additionally requires an application adapter bean for
every configured source. An `IdentityResolver` bean is needed only with two or
more sources; with exactly one source and no resolver configured, the defaulted
pass-through applies (see [`dataprism.identity.resolver`](#dataprismidentityresolver)).
The standalone server uses the same validation, but can only expose adapters
packaged and reviewed with that distribution. In either mode, a missing adapter
is a startup refusal, and so is a missing resolver when two or more sources are
served.

### `dataprism.security-policy`: case authorisation and client allowlist

Two decisions have no default, and a deployment that has not made them refuses to start.

- **Case authorisation.** Who may open which case. Supply a `CaseAuthorizer` bean, or set
  `dataprism.security-policy.case-authorisation: token-trusted`, which trusts the case claim in the token
  without assignment checks and logs one `WARN` at startup naming the setting (never a claim value). `token-trusted`
  is the only accepted value.
- **Client allowlist.** Which clients may call. Supply a `ClientAllowlist` bean, or list the clients in
  `dataprism.security-policy.allowed-clients`, or set `dataprism.security-policy.client-allowlist: unrestricted`,
  which allows every client and logs one `WARN` naming the setting. `unrestricted` is the only accepted value of
  `client-allowlist`.

None of the three properties has a default. A setting together with an application bean of the same type is
refused rather than one silently winning. The client allowlist does not control which model endpoint a client
sends output to, or where the data is transferred; enforcing those belongs to an API gateway or egress control
outside Data Prism.

The default `ScopeResolver` and `AuthorizationService` take the bean through Spring's ordinary injection, so Spring
refuses the cases it refuses for any dependency: two beans of either type fail with Spring's own
`NoUniqueBeanDefinitionException` unless one is `@Primary`. Once the context is built, Data Prism checks the outcome:
every `ScopeResolver` and `AuthorizationService` in the context and its ancestors must hold the bean Spring injects,
so an application resolver or service built around another authoriser or allowlist is refused while one built with
the injected bean starts. The bean must be a singleton (a request-scoped `CaseAuthorizer` behind a scoped proxy
qualifies, because the proxy is a singleton). The check sees beans only: an `HttpTransport` built by hand around its
own resolver or service is not inspected.

A standalone-server deployment has no Java to write in the image. It supplies a `CaseAuthorizer` the way it supplies
any reviewed extension: an extension jar on `loader.path`, as `data-prism-quickstart-extension` does for its
identity resolver. The jar's `@Bean CaseAuthorizer` is then the only one, and the `case-authorisation` setting stays
unset. The published server image bakes `case-authorisation: token-trusted` and `client-allowlist: unrestricted`
into `/app/config/application.yaml`, so with that image an extension jar or an `allowed-clients` list is refused as a
conflict (`CASE_AUTHORISATION_CONFLICT`, `CLIENT_ALLOWLIST_CONFLICT`): override `/app/config/application.yaml`, or
build your own image, so that only your decision is set.

Data Prism checks that a decision was made, not what it decides. A bean that is itself
`CaseAuthorizer.tokenTrusted()`, always answers `true`, or a `ClientAllowlist` that admits everyone, passes. A parent
context that opts out explicitly while the deployer's bean lives only in a child where the auto-configuration does not
run does not consult that bean, by the parent's own explicit setting.

| Code | Condition |
|---|---|
| `UNSUPPORTED_CASE_AUTHORISATION` | `case-authorisation` is set to anything but `token-trusted` |
| `CASE_AUTHORISATION_CONFLICT` | `case-authorisation: token-trusted` together with an application `CaseAuthorizer` bean |
| `MISSING_CASE_AUTHORIZER` | No `CaseAuthorizer` bean Spring can inject and no `case-authorisation` setting, including when an application `ScopeResolver` skips the default. The message names the property and the bean type |
| `UNSUPPORTED_CLIENT_ALLOWLIST` | `client-allowlist` is set to anything but `unrestricted` |
| `CLIENT_ALLOWLIST_CONFLICT` | Both `allowed-clients` and `client-allowlist` set, or either together with an application `ClientAllowlist` bean |
| `MISSING_CLIENT_ALLOWLIST` | No `ClientAllowlist` bean Spring can inject and neither setting, including when an application `AuthorizationService` skips the default. The message names both properties and the bean type |
| `EMPTY_CLIENT_ALLOWLIST` | `allowed-clients` is set and empty |
| `BLANK_ALLOWED_CLIENT` | An `allowed-clients` entry is blank |
| `CASE_AUTHORIZER_BYPASSED` | A `ScopeResolver` bean does not hold the injected `CaseAuthorizer`, or that bean is not a singleton (or scoped proxy) |
| `CLIENT_ALLOWLIST_BYPASSED` | An `AuthorizationService` bean does not hold the injected `ClientAllowlist`, or that bean is not a singleton |

### `dataprism.security-policy`: role sources

A role names the sources it may use. A source that no pattern grants is denied.

```yaml
dataprism:
  security-policy:
    roles:
      investigator: [GET_ENTITY_CONTEXT, LIST_SOURCES]
      auditor: [LIST_SOURCES]
    role-sources:
      investigator: ["orders", "crm-*"]
      auditor: ["*"]
```

| Pattern | Matches |
|---|---|
| a source name, `[a-z][a-z0-9-]{0,63}` | that source |
| a prefix in the same grammar followed by one `*` | every name that starts with the prefix: `crm*` matches `crm` and `crm-eu`, `crm-*` does not match `crm` |
| `*` | every source |

Matching is case-sensitive, with no trimming, regular expression or negation. Write `"*"` with quotes in
YAML: an unquoted `*` is YAML syntax for an alias. A source that is added later is granted if an existing
pattern matches it.

- **One role must grant both.** A caller may use a source through a tool only if one role it holds has the
  tool's capability and a pattern that matches the source. A tool from one role and a source from another do
  not combine. So two tools can show one caller different sources: what `list_sources` shows is what the
  `LIST_SOURCES` roles grant, and `get_entity_context` asks what the `GET_ENTITY_CONTEXT` roles grant.
- **Links** are issued only to sources the issuing tool may use, and `follow` checks the target again under
  its own grant. A link whose target `follow` may not use, also because the policy narrowed after the link was
  issued, is refused as `LINK_INVALID`. So is a `list_sources` page link once the list it pages has changed.
- **Real names.** `EXPOSE_SOURCE_NAMES` is not a tool: it can come from any role, and names only sources the
  caller may already use. A caller with it from one role sees real names for sources another role grants.
- **A refused call.** A source the caller may not use is `SOURCE_NOT_AVAILABLE`, and so is a call that names
  no source when no permitted source serves the entity type.

At startup, a tool role with no pattern is refused with `MISSING_ROLE_SOURCES`, an entry for a role that
`roles` lacks or that holds only `EXPOSE_SOURCE_NAMES` with `INVALID_SOURCE_ROLE`, and a pattern outside the
grammar with `INVALID_SOURCE_PATTERN`; plain Java refuses the same three when the `SecurityPolicy` is built.
The Spring auto-configuration also checks the patterns against the registered sources. A full name that is
not registered is refused with `UNKNOWN_SOURCE_PATTERN`. A prefix that matches no source starts with one
`WARN`, and so does a registered source that no pattern matches, listing the names.

A policy written for 0.8 has no `role-sources` and is refused. `"*"` for every role with a capability other
than `EXPOSE_SOURCE_NAMES` keeps the 0.8 behaviour.

### `dataprism.identity.resolver`

Selects a built-in `IdentityResolver` bean for an operator with no Java to
write. `pass-through` is the one accepted value: it selects
`PassThroughIdentityResolver`, correct only when every configured source
genuinely shares the same identifier already. An `IdentityResolver` bean that
the application or an extension declares with a visible type wins over it,
never producing two, because the starter loads last (see
[Load order](#load-order)). Any other non-blank value refuses startup with
`UNSUPPORTED_IDENTITY_RESOLVER`.

A blank value (for example an empty environment variable) is not the same as
unset: it selects no built-in resolver and does not enable the default, so
without an `IdentityResolver` bean startup refuses with
`MISSING_IDENTITY_RESOLVER` ("provide an IdentityResolver bean"), even with one
source. Unset the variable or give it the value `pass-through`.

Left unset, `pass-through` is the default, but only while exactly one source is
served. With two or more sources and no resolver configured, startup refuses
with `MISSING_IDENTITY_RESOLVER`: a pass-through resolver would use one key for
every source and silently join records from sources that key a person
differently. Set `dataprism.identity.resolver: pass-through` to accept that
explicitly, or supply an `IdentityResolver` bean. With the default in use, a
second `IdentityResolver` bean that was not visible while the definitions were
registered (a `@Bean` method declared to return `Object`) also refuses with
`MISSING_IDENTITY_RESOLVER`, because the default would silently replace it.
The rule is presence, not selection: it refuses even when that bean is
`@Primary` or was created first and is the one actually used. Declare it with a
type that names `IdentityResolver`, or set the property. A
custom `ContextOrchestrator`
(any that is not the framework's `DefaultContextOrchestrator`) also needs the
property or a bean, because the framework cannot see how many sources it
serves; so does a context with no orchestrator, which is usually a context with
no data source configured.

### `dataprism.audit`

This section describes the protected-deployment path: `mode: http`, in both
the standalone server and the Spring Boot starter. It is not describing
`mode: stdio`. Requested without `fixture-development=true`, that is itself
refused before any of this section's checks run, with `STDIO_DEVELOPMENT_ONLY`
(see "Supported modes" above). Requested with `fixture-development=true`
inside a Spring application, the Spring auto-configuration always refuses
startup, normally with `STDIO_TRANSPORT_UNSUPPORTED` — that combination
never reaches a usable, protected deployment either.

`sink` is required; a missing value refuses startup with `MISSING_AUDIT_SINK`.
It accepts exactly three values:

- `approved-sink` — the deployment must supply its own `AuditSink` bean;
  absent one, startup refuses with `AUDIT_SINK_BEAN_REQUIRED`.
- `slf4j` — the built-in `Slf4jAuditSink`, safe to ship to ordinary log
  infrastructure because nothing read from a source payload reaches it.
- `hash-chained` — the built-in hash-chained `FileAuditSink`. Requires one of
  `dataprism.audit.file-path` and `dataprism.audit.directory`; with neither,
  startup refuses with `MISSING_AUDIT_FILE_PATH`, and a path that cannot be opened (a parent
  directory that does not exist, or one this process cannot write to)
  refuses with `AUDIT_SINK_FILE_UNUSABLE` — startup never falls back to no or
  `slf4j` auditing either way. See [`docs/audit.md`](audit.md) for the chain
  itself, `instanceId`, and the offline verifier.

An unrecognised `sink` value refuses startup with `UNKNOWN_AUDIT_SINK`.

`entity-types` is an optional list of entity type names. It decides what an
audit record's `entityType` field may hold, because the tool argument is free
text and can carry personal data. The caller's response is not affected: it
still echoes the `entityType` that was sent.

- With a list set, the field holds the argument only when it is exactly one of
  the names (case-sensitive). Anything else is recorded as the fixed value
  `<unregistered>`. Each name must match `[A-Za-z][A-Za-z0-9_-]{0,63}`; any other
  entry, including `<unregistered>` itself, refuses startup with
  `INVALID_AUDIT_ENTITY_TYPE`. The message never repeats the entry.
- With the list unset or empty (the default), a shape fallback applies: the
  field holds the argument only when it matches `[A-Z][A-Z0-9_]{0,63}`, an
  upper-case identifier with no hyphen, space, `@`, `.` or lower case. Anything
  else is recorded as `<unregistered>`. Startup logs one INFO line saying so.
- Residual risk of the fallback: an upper-case token such as `MURPHY` or
  `ACC123` passes the shape and is recorded. Set `entity-types` to the exact
  types in use to close that gap.

#### Audit event listeners

| Property | Default | Meaning |
|---|---|---|
| `dataprism.audit.listeners.queue-capacity` | `1024` | How many audit events may wait for the listener thread. When the queue is full, further events are dropped for listeners only and logged as `AUDIT_LISTENER_DROPPED`; the audit log is unaffected. Used only when an `AuditEventListener` bean exists. See [audit.md](audit.md#audit-event-listeners). |

Refusal code, at startup:

- `INVALID_AUDIT_LISTENER_QUEUE_CAPACITY` -- `listeners.queue-capacity` is zero or negative.
- `AUDIT_EVENT_LISTENERS_NOT_REPLACEABLE` -- an application declares a second dispatcher bean (`AuditEventListeners`). Add `AuditEventListener` beans instead.

#### Segmented files, checkpoints and retention

| Property | Default | Meaning |
|---|---|---|
| `dataprism.audit.directory` | unset | With `hash-chained`: write one `audit-YYYY-MM-DD.log` segment per UTC day into this directory, instead of one file. Mutually exclusive with `file-path`. |
| `dataprism.audit.checkpoint.file-path` | unset | A separate file receiving `BOOT`, `PERIODIC`, `SHUTDOWN` and `RETENTION_ANCHOR` checkpoints. Required with `directory`. Put it behind different access controls from the audit files, or it protects nothing. |
| `dataprism.audit.checkpoint.interval` | `PT5M` | How often a `PERIODIC` checkpoint is written, the first soon after boot (within ten seconds). A `SHUTDOWN` checkpoint is written when the context closes. |
| `dataprism.audit.retention` | `P6M` | With `directory`: segments dated before today minus this period are deleted, after a `RETENTION_ANCHOR` is recorded for each writer's last record in them. Run once at startup, then every 24 hours. |
| `dataprism.audit.retention-override` | `false` | Must be `true` to accept a `retention` shorter than six months. Inert with a value of six months or more. |
| `dataprism.audit.segment-max-size` | unset | With `directory`: a day's segment is closed and the next one opened (`audit-YYYY-MM-DD.0001.log`, then `.0002.log`) before a write that would take it past this size. A Spring `DataSize` such as `64MB`; at least `1MB`. A record larger than the cap is written whole into a fresh segment, never split. The hash chain is unaffected. Unset means one segment per day. |

Refusal codes, each at startup:

- `AMBIGUOUS_AUDIT_LOCATION` -- `directory` and `file-path` are both set.
- `RETENTION_REQUIRES_CHECKPOINT` -- `directory` is set without `checkpoint.file-path`, whatever `sink` is.
- `AUDIT_RETENTION_BELOW_MINIMUM` -- `retention` is under six months and `retention-override` is not `true`.
- `INVALID_AUDIT_CHECKPOINT_INTERVAL` -- `checkpoint.interval` is zero or negative.
- `AUDIT_CHECKPOINT_SAME_AS_AUDIT_FILE` -- the checkpoint path is the audit `file-path`, or is the audit `directory` or any path inside it. Paths are compared normalised, with symbolic links resolved where they exist.
- `AUDIT_CHECKPOINT_FILE_UNUSABLE` -- the checkpoint path cannot be opened. The path is logged server-side only, never in the message.
- `AUDIT_SEGMENT_SIZE_REQUIRES_DIRECTORY` -- `segment-max-size` is set without `directory`.
- `INVALID_AUDIT_SEGMENT_SIZE` -- `segment-max-size` is under 1MB.

#### Keyed audit chain

The hash chain is plain SHA-256 by default. An operator can switch it to HMAC-SHA256 under a key of their own.
This is opt-in and off by default. The keyed chain resists a writer who does not have the key: such a writer
cannot recompute the hashes, so a changed or inserted record is detected in the hashed fields. Deleting a writer's most recent records
(including whole trailing segments) still verifies; catching that needs the checkpoint file (`--checkpoints`). It does not resist anyone who holds the key,
the operator and the process that writes the file included. It is not tamper-proof, immutable, or evidence against
the operator. Nothing written to the audit file records whether it is keyed; the verifier is told by its caller.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.audit.hmac-key.key-id` | unset | The audit key's id. Unset means the chain is unkeyed. Required when the group is set. |
| `dataprism.audit.hmac-key.environment-variable` | unset | Name of the environment variable holding the key. A name only. Exactly one of this and `provider-reference`. |
| `dataprism.audit.hmac-key.provider-reference` | unset | Reference resolved by the application's `HmacKeyReferenceResolver`. Exactly one of this and `environment-variable`. |
| `dataprism.audit.retired-hmac-keys` | none | A map from a retired key's id to its reference, set below as `retired-hmac-keys.<key-id>.environment-variable` or `.provider-reference`. Verification only; the recorder never signs with one. |
| `dataprism.audit.retired-hmac-keys.<key-id>.environment-variable` | none | A verification-only key of an earlier chain, by its key id. Exactly one of this and `provider-reference`. |
| `dataprism.audit.retired-hmac-keys.<key-id>.provider-reference` | none | As above, resolved by the `HmacKeyReferenceResolver`. |

There is no property that takes key material: a key is only ever a reference, and the material must be at least
32 bytes. The audit key must be a different key from the pseudonymisation key (`dataprism.privacy.hmac-key`) and
from the cluster and name keys. The recorder signs with the current key only, and it is the built-in one: an application `AuditRecorder` bean with `hmac-key` set is refused. Retention verifies expiring segments
with the current key and every retired key, and does not delete a segment written under any other key (or none),
so keep a retired key configured until every segment written under it has been purged; otherwise the purge stops
and `auditIntegrity` health reports DOWN with `AUDIT_RETENTION_CHAIN_UNVERIFIED`. Rotation is a procedure, not code.

Refusal codes, each at startup, none of which repeats a reference or any key byte:

- `AUDIT_HMAC_REQUIRES_HASH_CHAINED` -- `hmac-key` or `retired-hmac-keys` is set with a `sink` other than `hash-chained`.
- `AUDIT_RECORDER_REPLACED_WITH_HMAC_KEY` -- `hmac-key` is set and the application supplies its own `AuditRecorder` bean, so the built-in recorder backs off and the key would sign nothing. The message names the property and the bean type only. An application recorder with no key starts as before.
- `AUDIT_RETIRED_KEYS_REQUIRE_HMAC_KEY` -- `retired-hmac-keys` is set without `hmac-key`.
- `MISSING_AUDIT_HMAC_KEY_REFERENCE` -- `key-id` is missing, or not exactly one of `environment-variable` and `provider-reference` is set, for `hmac-key` or a retired key.
- `DUPLICATE_AUDIT_KEY_ID` -- a retired key has the same id as the current key.
- `AUDIT_HMAC_KEY_UNRESOLVED` -- a reference resolves to nothing, or the resolver fails.
- `AUDIT_HMAC_KEY_TOO_SHORT` -- the key material is shorter than 32 bytes.
- `AUDIT_KEY_REUSES_PSEUDONYMISATION_KEY` -- an audit key (current or retired) has the same reference string or the same material as `dataprism.privacy.hmac-key`. Material is compared in constant time.

The six-month default follows EU AI Act Art. 19, which sets a floor of six
months for automatically generated logs "unless provided otherwise in
applicable Union or national law". Other periods may be lawful under Union or
national law; setting `retention-override` is the operator's own legal
responsibility, and Data Prism does not judge whether such a law applies.

While a checkpoint cannot be written, audited calls are refused until the next checkpoint succeeds. An allowed
`get_entity_context`, `compare_entity_sources` or `follow` call answers with a generic error that carries no code,
not `AUDIT_UNAVAILABLE` (`AUDIT_CHECKPOINT_UNAVAILABLE` names the exception inside the server, not a code a client
receives). A purge that
cannot anchor, or whose chain does not verify, deletes nothing and logs the
error.

A purge failure keeps the server running and deletes nothing, and is made
visible two ways. A counter named for the refusal code is incremented:
`dataprism.audit.retention.unverified` (`AUDIT_RETENTION_CHAIN_UNVERIFIED`, a
chain in an expiring segment does not verify, which can be evidence of
tampering), `dataprism.audit.retention.anchor_failed`,
`dataprism.audit.retention.delete_failed` or `dataprism.audit.retention.failed`.
With Spring Boot Actuator present, the `auditIntegrity` health contributor
reports `DOWN` with only `code` and, where the failure names one, `segmentDate`
as details (no paths, no writer ids), until a later purge succeeds, when it
returns to `UP`. Purge runs at startup and then every 24 hours, so a failure
persists at least until the next run.

`auditIntegrity` is part of the aggregate `/actuator/health`, so a tamper
finding turns that aggregate `DOWN`. Do not point a liveness probe at the
aggregate: an orchestrator would restart the process in a loop while the
finding, which a restart does not clear, persists. Use Spring Boot's
liveness and readiness health groups (`/actuator/health/liveness`,
`/actuator/health/readiness`), or the server's own `/health`, for probes, and
alert on `auditIntegrity` or the counter instead. The shipped server exposes
no actuator endpoints, so there the contributor is visible only to an
application that adds Actuator and exposes the health endpoint itself.

With `file-path` (a single file), retention is not enforced in-process: it is
an operator task.

#### Output: field names, routing and a JSON projection

`dataprism.audit.output.*` shapes the JSON rendering of an audit event. It
supports a deployer who ships audit events to a log platform that expects
particular field names; it does not change what is audited, it adds no value
that is not in the event, and it never touches the hash-chained `.log`
segments, which stay authoritative.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.audit.output.field-preset` | `canonical` | `canonical` renders each field under its own name. `ecs` renders Elastic Common Schema names (`@timestamp`, `event.id`, `event.action`, `user.id`, `trace.id`), the remaining fields under `dataprism.*`, and a derived `event.outcome`. |
| `dataprism.audit.output.field-names.<field>` | none | Overrides the output path of one canonical field, for example `field-names.tool=custom.action`. A dot nests. A path matches `[A-Za-z_@][A-Za-z0-9_@]*(\.[A-Za-z0-9_@]+)*`. |
| `dataprism.audit.output.routing.event-dataset` | unset | A constant written as `event.dataset`: 1 to 100 characters of `[a-z0-9_.]`. |
| `dataprism.audit.output.routing.data-stream-type` | unset | A constant written as `data_stream.type`: `logs`. |
| `dataprism.audit.output.routing.data-stream-dataset` | unset | A constant written as `data_stream.dataset`: `[a-z0-9_.]`, 1 to 100 characters. |
| `dataprism.audit.output.routing.data-stream-namespace` | unset | A constant written as `data_stream.namespace`: `[a-z0-9_]`, 1 to 100 characters. |
| `dataprism.audit.output.json-directory` | unset | Also write each event, rendered with the mapping and routing above, to `audit-YYYY-MM-DD.ndjson` segments in this directory. Needs `sink: hash-chained` with `directory`. |

With `sink: slf4j`, a configured `field-preset`, `field-names` or `routing`
adds the mapped values to each log event as key-value pairs. With none of them
set, the message is unchanged and carries no key-value pairs. With
`approved-sink`, these properties have no effect, because the deployment's own
sink renders its own events.

With `json-directory`, the `AuditSink` bean writes the native segment first and
then the `.ndjson` line, with the same `eventHash` in both. If the projection
write fails, the native event is already on disk, so the sink then refuses
every later audited call with `AUDIT_PROJECTION_FAILED` until the process
restarts, rather than write a second event under a sequence number already
used. The `.ndjson` segments are not chained and are verified by nothing; verify
the native directory with the offline verifier. Expired `.ndjson` segments are
deleted on the same schedule as the native ones, once at startup and then every
24 hours, with the same `retention` and `retention-override`. Today's segment is
never deleted. A failed projection purge is logged and does not stop the native
purge.

Refusal codes, each at startup:

- `INVALID_AUDIT_FIELD_PRESET` -- `field-preset` is neither `canonical` nor `ecs`.
- `UNKNOWN_AUDIT_FIELD` -- a `field-names` key is not an audit field.
- `INVALID_AUDIT_FIELD_PATH` -- an output path does not match the pattern above.
- `AUDIT_FIELD_MAPPING_CONFLICT` -- two output paths are equal, or one is a prefix segment of another, including a routing path and the derived `event.outcome`.
- `INVALID_AUDIT_ROUTING_VALUE` -- a `routing` value does not follow its naming rule.
- `AUDIT_JSON_REQUIRES_SEGMENTED_SINK` -- `json-directory` is set without `sink: hash-chained` and `directory`.
- `AUDIT_JSON_DIRECTORY_SAME_AS_AUDIT` -- `json-directory` is the audit `directory`, or inside it, or contains it.
- `AUDIT_JSON_DIRECTORY_UNUSABLE` -- `json-directory` cannot be opened for writing. The path is logged server-side only, never in the message.

`writer-id` applies to **every** sink, not only `hash-chained`. When unset it is
derived from `spring.application.name`; with both unset, startup refuses with
`MISSING_AUDIT_WRITER` regardless of which sink is configured. It need not be unique per boot: each boot mints its own
`instanceId` as `<writer-id>/<uuid>` (see `docs/audit.md`), so the same
`writer-id` across restarts is expected, not a collision. It must not itself
contain `/` — `AuditRecorder` splits `instanceId` on that character, so a
`writer-id` containing one would make the split ambiguous — and one that does
refuses startup with `INVALID_AUDIT_WRITER`. `${HOSTNAME}` in the example
above is one convenient, non-unique-per-boot choice; it is not a requirement.

`dataprism.audit.credential-reference` is refused if set, because Data Prism does
not read it: any value, blank included, refuses startup with
`INVALID_AUDIT_REFERENCE`. Remove the key.

The diagram below shows the three outcomes a field's classification can lead
to.

[![Fail-closed field decisions: a classified field is pseudonymised, redacted or removed according to its classification; an unclassified field refuses the source whose record holds it (FAIL_REQUEST), and the call only when every source that answered is refused; and a response where something looks like a sensitive identifier shape is also refused.](assets/diagrams/fail-closed-decisions.svg)](assets/diagrams/fail-closed-decisions.svg)
Select the diagram to open it full size.

### `dataprism.correlation`

A caller's own correlation id, such as the id a gateway puts on every request,
can be recorded on the audit event as `externalCorrelationId` and passed to
sources, so that an event in one system can be matched to a request in another.
This supports that matching. It does not establish who the caller is, and it
adds no claim about the audit trail's legal standing.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.correlation.inbound.header` | unset | The HTTP request header carrying the id. Unset disables the feature. Must be an RFC 9110 token, and not `Authorization`, `Cookie` or `Proxy-Authorization`. |
| `dataprism.correlation.inbound.format` | `opaque` | `opaque` accepts a value matching `pattern`. `traceparent` accepts a W3C `traceparent` value and records its trace id. |
| `dataprism.correlation.inbound.pattern` | the strict default | A regular expression the whole value must match, with `format: opaque`. The default accepts only a UUID, 16 to 128 hex characters containing at least one letter a to f, or a W3C `traceparent`. |
| `dataprism.correlation.inbound.required` | `false` | If `true`, a call without a valid id is refused and audited before any source is called: `EXTERNAL_CORRELATION_ID_REQUIRED` when the header is absent, `EXTERNAL_CORRELATION_ID_INVALID` when it is present but rejected. |
| `dataprism.correlation.outbound.header` | unset | The header name that sends the id to a source. A per-source `correlation-header` overrides it. Setting it sends the id to every configured source. |
| `dataprism.correlation.mdc-key` | unset (off) | The SLF4J MDC key under which the validated id is put for the duration of a tool call. Needs `inbound.header`. Must match `[A-Za-z][A-Za-z0-9_.-]{0,63}` and must not be a reserved name. Unset means MDC is never touched. |

A value is accepted only if it passes a fixed ceiling (at most 256 characters,
each in `[A-Za-z0-9._:/+=-]`) and then the pattern. A repeated header is
rejected. A rejected value is dropped, so the call proceeds as if no id had
been sent unless `required` is `true`. It is logged at WARN as the code
`EXTERNAL_CORRELATION_ID_DROPPED`, and the rejected text is never logged.

The pattern limits an id's shape and cannot limit its meaning. A pattern broad
enough to admit a name-like token such as `jane.doe` lets personal data be
supplied as an id, and the id is then written to the audit trail and sent to
sources. A deployer should choose a pattern that admits only generated
identifiers. The strict default is that choice; widening it is the deployer's
decision.

Refusal codes, each at startup:

- `INVALID_CORRELATION_HEADER` -- `inbound.header` or `outbound.header` is not an RFC 9110 token, or is `Authorization`, `Cookie` or `Proxy-Authorization`.
- `INVALID_CORRELATION_FORMAT` -- `inbound.format` is neither `opaque` nor `traceparent`.
- `INVALID_CORRELATION_PATTERN` -- `inbound.pattern` does not compile.
- `CORRELATION_PATTERN_NOT_APPLICABLE` -- `inbound.pattern` is set with `format: traceparent`.
- `CORRELATION_REQUIRED_WITHOUT_HEADER` -- `inbound.required` is `true` without `inbound.header`.
- `CORRELATION_REQUIRES_HTTP_TRANSPORT` -- `inbound.required` is `true` and the transport is not HTTP.

#### `mdc-key`: correlated logging

Organisations commonly put a transaction id into the SLF4J MDC, propagate it
between services in a header, and filter on it in Kibana. With `mdc-key` set,
Data Prism supports that: its own log lines on a tool call's threads,
including the parallel source-fetch threads and library logs on those threads,
carry the call's validated external id under that key. A recipe is in
`examples/log-shipping/mdc/README.md`.

Only the validated id is ever placed in the MDC. A rejected or absent id
places nothing, and nothing is removed from a key the call did not set: when
the call ends the key returns to the value it had before, or is removed if it
had none. Whatever the inbound pattern admits appears in every log line on
those threads, the `slf4j` audit sink's lines included, so the pattern should
admit generated ids only.

The reserved names, compared case-insensitively, are `traceId`, `spanId`,
`trace_id`, `span_id`, `trace_flags`, `trace.id`, `span.id`, `transaction.id`
and `message`, and any name starting `ecs.`, `log.`, `process.`, `service.`,
`error.` or `event.`. They are the keys that tracing integrations and Spring
Boot's ECS structured logging already write. `transaction_id` and
`x_correlation_id` are accepted.

MDC codes, each at startup:

- `INVALID_CORRELATION_MDC_KEY` -- `mdc-key` does not match `[A-Za-z][A-Za-z0-9_.-]{0,63}` (blank, a leading digit, a space, `@timestamp` and 65 characters are all refused).
- `CORRELATION_MDC_KEY_RESERVED` -- `mdc-key` is one of the reserved names or starts with a reserved prefix.
- `CORRELATION_MDC_KEY_WITHOUT_HEADER` -- `mdc-key` is set while `inbound.header` is unset.

### `dataprism.limits`

The limits one request runs under. Each key sets one field of the framework's
`RequestLimits`, and the defaults are the framework's own, so a deployment that
sets none has the values below. Only a positive value is accepted. The same limits
apply wherever the orchestrator is built, including with
`dataprism.json-sources.config-location`.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.limits.max-sources` | `8` | The most sources one request may call. A selection over it is refused as `SOURCE_SELECTION_TOO_LARGE` before any source is called; no source is silently skipped. |
| `dataprism.limits.max-records` | `500` | The most records one request may take from sources. |
| `dataprism.limits.max-response-size` | `512KB` | The largest compact body returned to the client for one request, as a size such as `512KB` or `1MB`. It bounds what the client receives (every returned source's tree, the source statuses and the findings, and for `compare_entity_sources` its projection too), not one source's response and not the MCP envelope. A larger body refuses with `RESPONSE_TOO_LARGE` (see below for one source that is too large alone); equality is allowed. It must fit in an `int` number of bytes. |
| `dataprism.limits.per-source-timeout` | `3s` | The time allowed to one source's call, measured from the moment that call starts, after it holds a concurrency permit. A source that waits for a permit does not spend its timeout waiting; the whole request is bounded by `request-timeout`. |
| `dataprism.limits.max-concurrency` | `4` | The most downstream calls in flight at once across one request. |
| `dataprism.limits.scope-read-budget` | `100` | The source reads of one subject allowed within one privacy scope. The next read is refused with `SCOPE_READ_BUDGET`. With `dataprism.hazelcast.topology: single-node` the count is per process. |
| `dataprism.limits.request-timeout` | `PT10S` | The deadline for the whole of one request, from its start. It may not be shorter than `per-source-timeout`: a deployment that raises `per-source-timeout` above `PT10S` must raise this too, or startup is refused. |
| `dataprism.limits.scope-total-read-budget` | `50000` | The source reads allowed within one privacy scope across all subjects. The next read is refused. |
| `dataprism.limits.max-records-per-source` | unset (`60`, or `max-records` if that is smaller) | The most records one source may contribute to a `get_entity_context`, an item of a batch or a `follow` before it is cut (see below). At least `2` (with `1`, every next page is refused) and at most `max-records`. A default taken from a `max-records` of `1` still starts. |
| `dataprism.limits.max-source-response-size` | unset (`64KB`, or `max-response-size` if that is smaller) | The largest body one source may contribute before it is cut, as a size such as `64KB`. Positive and at most `max-response-size`. |

In `get_entity_context`, each item of `get_entity_contexts`, and `follow`, a source that passes `max-records` or
`max-response-size` by itself is never cut at those whole-call caps. While links are off, or for a caller without
`FOLLOW`, it is refused alone (its status is `REFUSED`) and the other sources still answer. With links on and a
caller that holds `FOLLOW`, it is instead cut at the per-source caps and marked, as described below. The call is
refused when every source that answered is refused, or when the assembled response is still over a cap. 0.8 refused
the whole call for one over-large source; where such a source is now refused, it is refused alone.

The two per-source caps cut only while `dataprism.links.enabled` is `true`, and only for a caller that holds `FOLLOW`:
a caller without it could not open the link to the next page, so only the two whole-call caps apply to it. For a
caller that holds `FOLLOW`, a source read by `get_entity_context`, an item of a batch or a direct `follow` that is over
a per-source cap is cut, marked `_truncated` and continued by a `next` link that `follow` accepts; where it cannot be
cut or the link cannot be issued, it is refused alone. An item of a translated `follow` over it is refused.
`compare_entity_sources` is never cut, and the two whole-call caps apply to it as a whole.

A role that grants `FOLLOW` must also name the source in `dataprism.security-policy.role-sources` for its next page
to open. A caller that holds `FOLLOW` only through a role that does not name the source gets the source cut, its next
page link is refused as `LINK_INVALID`, and the records past the cut are not available to that caller.

A zero or negative value, a response size that does not fit in an `int`, a
`request-timeout` shorter than `per-source-timeout`, or a per-source cap out of range refuses startup with
`INVALID_REQUEST_LIMITS`. The message names the property and not the value. The limits are one bean, `dataPrismRequestLimits`, built from
these keys. It carries the read budget, so an application cannot supply its own
`RequestLimits` bean: startup is refused with `FORBIDDEN_PRIVACY_OVERRIDE`, also when
the bean is registered as a raw `FactoryBean` (one with no generic type) whose
product is a `RequestLimits`. The `PrivacyPolicyResolver` guard refuses a raw
`FactoryBean` the same way.

### `dataprism.batch`

The limits of `get_entity_contexts`. A value that cannot be read, or that breaks a rule below, refuses startup with
`INVALID_BATCH_SETTING`; the message names the property and never the value. A size is a whole number.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.batch.default-size` | `16` | The most items of a batch in a scope that no `scope-sizes` pattern matches. Positive and at most `ceiling`; a `ceiling` set below `16` therefore needs this set too. |
| `dataprism.batch.ceiling` | `64` | No batch size may be above it. Positive. |
| `dataprism.batch.scope-sizes` | empty | Batch sizes by privacy scope, a list of `<scope pattern>=<size>` entries, split at the last `=`. A pattern is an exact scope id, or a prefix ending in one `*`. The first entry, in list order, whose pattern matches the scope wins. Each size is positive and at most `ceiling`. |
| `dataprism.batch.max-response-size` | unset (`dataprism.limits.max-response-size`) | The largest body of a whole batch. The items past it are deferred. At least `dataprism.limits.max-response-size`, and it must fit in an `int` number of bytes. |
| `dataprism.batch.deadline` | unset (`PT30S`, or `per-source-timeout` if that is longer) | The time allowed to the reads of a whole batch, from the start of the first one; items that have not started by then are deferred. It does not bound the final scan of the batch. Not below `dataprism.limits.per-source-timeout`; a value above 365 days counts as 365 days. |

### `dataprism.bulk`

The limits of `follow_bulk`. A value that cannot be read, or that breaks a rule below, refuses startup with
`INVALID_BULK_SETTING`; the message names the property and never the value. A limit is a whole number.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.bulk.max-links` | `100` | The most links one call follows; a call with more is refused. Positive. |
| `dataprism.bulk.max-exception-links` | unset (`20`, or `max-links` if that is smaller) | The most drill-in links one answer holds. Positive and at most `max-links`. |
| `dataprism.bulk.deadline` | unset (`PT30S`, or `per-source-timeout` if that is longer) | The time allowed to a whole call, from the first link that reads: it ends the reads that are running, and links not started by then are deferred. Not below `dataprism.limits.per-source-timeout`; a value above 365 days counts as 365 days. |

### `dataprism.catalog`

What a call that names no sources may reach, and which scopes may be shown real
source names. The catalog behind `list_sources` and `describe_source` is built
once at startup from every `DataSourceAdapter` bean and the base-url host of
every configured source (`dataprism.json-sources.config-location`), and the
configured orchestrator uses the same catalog and the same settings.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.catalog.unselected-source-limit` | `8` | The most permitted sources a call without `targetSources` may ask. Positive, and at most `dataprism.limits.max-sources`. |
| `dataprism.catalog.real-names-scopes` | empty | Privacy scope ids that may be shown real source names. An entry is an exact scope id, or a prefix ending in one `*`; a bare `*` therefore opts in every scope, and nothing warns of it. A caller also needs `EXPOSE_SOURCE_NAMES`; with the list empty no scope shows real names. |

A non-positive limit, a limit above `dataprism.limits.max-sources`, or a malformed
scope pattern refuses startup with `INVALID_CATALOG_SETTING`. A description that
breaks a catalog rule refuses startup with `INVALID_SOURCE_DESCRIPTION`, or with
`SOURCE_DESCRIPTION_LEAKS_NAME` when an alias description names a source, an adapter
class or a configured base-url host, or a real description names another source. A
role may be granted some sources and not others (task 354), so no description may
tell its reader of a second one. A bad chainable declaration refuses with
`INVALID_CHAINABLE_FIELD`. No message carries description text. Startup logs one
INFO line giving how many sources use the generated fallback description, with their
real names. A source name outside `[a-z][a-z0-9-]{0,63}` (at most 64 characters)
refuses startup with `INVALID_SOURCE_NAME`, whether it comes from `@DataPrismSource`,
`DataSourceAdapter.sourceName()` or a `json-sources:` key. The catalog, the options built from these keys and the
queries are not replaceable: an application bean of those types is refused with
`FORBIDDEN_PRIVACY_OVERRIDE`.

### `dataprism.paging`

How `list_sources` pages.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.paging.list-sources.page-size` | `25` | Entries on a page when the caller asks for no size. Positive, and at most `max-page-size`. |
| `dataprism.paging.list-sources.max-page-size` | `100` | The largest page a caller may ask for. 1 to 65535. |
| `dataprism.paging.lifetime` | `PT15M` | How long a page link stays valid. Positive. |

A non-positive value, or a page size above the maximum, refuses startup with
`INVALID_PAGING_SETTING`. When more sources are registered than the default page size
and `dataprism.links.key-id` is not set, startup is refused with `MISSING_PAGING_KEY`;
at exactly the page size it starts.

### `dataprism.links`

The agent-led surface: `_links` on results, the `follow` tool and the page links of `list_sources`. A link is a sealed
token that names no real value. Everything below defaults to off or to a conservative bound.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.links.enabled` | `false` | Whether results carry `_links` and `follow` is registered. With `false` the `tools/list` answer has no `follow`. Requires `key-id`. |
| `dataprism.links.key-id` | unset | The id of the key that seals new links: 1 to 16 characters of `A-Z`, `a-z`, `0-9`, `_` and `-`. It must be a key of `keys` below. Page links need it even while links are off. |
| `dataprism.links.keys.<key-id>.environment-variable` | none | The environment variable holding that key. Exactly one of this and `provider-reference`. |
| `dataprism.links.keys.<key-id>.provider-reference` | none | As above, resolved by the `HmacKeyReferenceResolver` (`resolveProviderReference`). |
| `dataprism.links.lifetime` | `PT30M` | How long a link stays valid: a duration of at least one second, or `scope` (up to the scope's expiry). `INVALID_LINK_LIFETIME` otherwise. |
| `dataprism.links.max-per-response` | `50` | The most `_links` across one response. 1 to 500. The `next` page links of `_truncated` are not counted in it and come on top. |
| `dataprism.links.max-length` | `1024` | The longest link, in characters, accepted or issued. 616 to 4096. It is also the length the `page` and `link` arguments allow. |
| `dataprism.links.invalid-attempt-limit` | `20` | Counted failed attempts a caller may make within the window before it is locked, valid links included. Positive. |
| `dataprism.links.invalid-attempt-window` | `PT10M` | The window of that count. A positive duration. |
| `dataprism.links.clock-skew` | `PT5S` | The tolerance for link expiry and issue time. 0 to `PT30S`. |
| `dataprism.links.bind-caller` | `true` | Whether the caller is bound into the link, so that another principal in the scope cannot use it. |

`keys` holds the current key and any key being retired: each is held for
verification, and only `key-id` seals. The `linkKeys` health contributor lists the
held key ids (never a reference or a key byte), so that a member can be confirmed to
hold a new key before it signs; the gauge dataprism.links.keys.loaded is the count.
A reference that does not resolve refuses startup with `LINK_KEY_UNRESOLVED` (so does
`enabled: true` with no key), material under 32 bytes with `LINK_KEY_WEAK`, and the
pseudonymisation key's id or bytes (compared in constant time, for every key in
`keys`) with `LINK_KEY_SHARED`. A limit out of its range, or a key id outside the
allowed shape, is `INVALID_LINK_LIMIT`. With links enabled, `dataprism.paging.lifetime`
above `dataprism.links.lifetime` is `INVALID_PAGING_SETTING`. No message contains a
reference, a value or a key byte. The link keys, the codec built from them and the
attempt gate are not replaceable (`FORBIDDEN_PRIVACY_OVERRIDE`).

With links enabled, a tool that issues a link (`get_entity_context`, `get_entity_contexts`, `list_sources`)
listed in `dataprism.oversight.approval-required-tools` needs `follow` listed too, or
startup is refused with `FOLLOW_NOT_APPROVAL_GATED`: a link is not an authorisation, and
`follow` would otherwise reach what the gated tool does not. `follow_bulk` reads what `follow`
reads, so where a role has `FOLLOW_BULK` and `follow` or a tool that issues links is listed,
`follow_bulk` must be listed too, or startup is refused with the same code. The roles are those of
the `SecurityPolicy` in force, which may be your own.
The startup check reads the roles of the `SecurityPolicy` bean, so an application that replaces `AuthorizationService`
and keeps its policy out of the context must list `follow_bulk` itself.

**The failed-attempt limiter.** A sealed-token consumer is active when
`dataprism.links.enabled` is `true` or a link key is configured: a page link on
`list_sources` is a sealed link too. While one is active, every link is opened through
one gate that counts failed attempts per caller. On `single-node`, and on `embedded` with
`join.mode: none`, the count is kept in memory from `invalid-attempt-limit` and
`invalid-attempt-window`; an application may supply its own `LinkAttemptLimiter` bean
instead. On `embedded` with `join.mode` `tcp-ip` or `kubernetes` the count must be shared
by every member, or a caller could try the limit again on each one. The same holds on
`embedded` with an application-supplied `PrivacyCluster`, even when it has one member. No
cluster-wide limiter ships in 1.0, so on such a member startup is refused with
`MISSING_SHARED_LINK_LIMITER` unless the application supplies a limiter declared as
`ClusterWideLinkAttemptLimiter`, by its `@Bean` return type or by its class; a bean declared
only as `LinkAttemptLimiter`, or whose type cannot be read without building it, is refused.
The message names the condition and never a value. With no
consumer active (links off and no link key) there is no refusal on any topology. The
code covers page links as well as follow links.

### `dataprism.key-resolvers`

How `follow` translates a key from one namespace into another through an application
`KeyResolver`. Resolvers are registered as beans only; no property names a class.

| Property | Default | Meaning |
|---|---|---|
| `dataprism.key-resolvers.max-targets` | `5` | The most keys one resolver may return for one key. 1 to 16. |
| `dataprism.key-resolvers.timeout` | `PT2S` | The longest a resolver call may take. A positive duration. |
| `dataprism.key-resolvers.budget-cost` | `1` | The reads one resolver call is charged against the scope budget. Positive. |

A value out of range refuses startup with `INVALID_KEY_RESOLVER_SETTING`, naming the
property and never the value. Every `KeyResolver` bean is collected while links are enabled
and reaches `follow()` ordered by name. Two beans for one `(from, to)` pair, or with one name, refuse
startup with `DUPLICATE_KEY_RESOLVER`; a name outside `[a-z][a-z0-9-]{0,31}`, a resolver
into its own namespace or one that cannot be read refuses it with
`INVALID_KEY_RESOLVER`. A pair that joins a namespace no source or chainable field uses
is logged once at WARN, with the count and the pair's namespace names only.

### `dataprism.hazelcast`

With `topology: embedded`, each instance starts an embedded Hazelcast member, and
the state the members share (identity cache, read budget, pause flags,
approvals, caller-rate windows and, if enabled, the re-identification index) is
shared across members that have joined one cluster. Membership is explicit:
`cluster-name` and `join.mode` are required unless your application supplies its
own `PrivacyCluster` bean, and auto-detection, multicast and phone-home are
always off.

- `join.mode: tcp-ip` takes `join.members`, a list of `host` or `host:port`.
- `join.mode: kubernetes` takes `join.kubernetes.namespace` and exactly one of
  `service-name` (API mode) or `service-dns` (DNS mode).
- `join.mode: none` is an explicit single member, bound to `127.0.0.1`, that
  neither discovers nor accepts other members. Its internal cluster name adds a
  a new random suffix each time the member starts, which appears in logs.
- `members` with a mode other than `tcp-ip` is refused (`INVALID_CLUSTER_MEMBERS`),
  and `kubernetes.*` with a mode other than `kubernetes` is refused
  (`INVALID_KUBERNETES_JOIN`).
- A `tcp-ip` or `kubernetes` member requires `member.interface` and listens only
  there; one that matches every address is refused. Member traffic is not
  encrypted or authenticated, so isolate it on a private network.
- A `tcp-ip` or `kubernetes` member also requires `trusted-network: true` and
  starts only if everything it listens on and advertises is private. Every
  address `member.interface` can match, the `hazelcast.local.localAddress` and
  `hazelcast.local.publicAddress` system properties, and the network config's
  public address must lie in `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` or
  `127.0.0.0/8`, or in a `member.trusted-ranges` entry; a pattern that spans two
  blocks without lying inside one (`172.15-16.*.*`) is refused. Either of
  `hazelcast.socket.bind.any` and `hazelcast.socket.server.bind.any` set to
  `true` is refused. All of these are `PUBLIC_MEMBER_INTERFACE`. Multi-member
  is supported on a trusted network only: approvals and counters are unsealed,
  and `trusted-network: true` is your assertion that nobody else can reach the
  member port. It does not make a network safe. A joining member that starts
  logs the assertion and the member port once at INFO, with no address.

Every cluster that joins other members needs a cluster key and a separate name
key, each given as a key id and a reference. They are checked at startup, before a
member starts. The message names the property and never a value. A solo member
(`join.mode: none`) may leave both out. When it gives either, all of
this applies to it as well, and it must give both. With `topology: single-node`, or
beside your own `PrivacyCluster` bean, any `dataprism.hazelcast.security.*` key is
refused (`CLUSTER_SETTINGS_IGNORED`) because nothing would read it.

A solo member listens on loopback only. A `hazelcast.*` address property that would make a single member reachable
elsewhere is refused: `INVALID_CLUSTER_INTERFACE` for a solo member that holds keys, and `MISSING_CLUSTER_KEY` for a
keyless one. A keyless member's `hazelcast.local.localAddress` and `hazelcast.local.publicAddress` must each be a
literal loopback address; `localhost` is refused.

A member without keys is always solo: it listens on `127.0.0.1` only, under a
cluster name with a random suffix, so no keyed member can join it. This holds for
a `Config` passed to `PrivacyCluster.embedded` too. A `PrivacyCluster` or Hazelcast
instance you supply without keys must be isolated the same way by you. One that is
reachable from other hosts is refused (`MISSING_CLUSTER_KEY`): it must have `bind.any` false (both
`hazelcast.socket.bind.any` and `hazelcast.socket.server.bind.any`), interfaces enabled and listing
only loopback entries, no public address, and a loopback member address. The same code refuses an
instance that already has more than one member.

A late join is detected, not prevented. If a member joins a keyless wrapper anyway (or was already
present when the wrapper registered its listener), the wrapper logs `MISSING_CLUSTER_KEY`, refuses
every later operation, and shuts the instance down only if `PrivacyCluster` started it. Partition
replicas reach the joiner before any listener runs, and a supplied instance keeps running, so this
limits what the wrapper goes on serving; it does not undo any exposure. Isolation at start is the
control.

The packaged server reads cluster and name keys from environment variables only. A key
given as `provider-reference` there is refused (`MISSING_KEY_PROVIDER`, naming the
property) and is never looked up as the name of an environment variable. A custom
`HmacKeyReferenceResolver` serves provider references by overriding
`resolveProviderReference`; by default that refuses with `MISSING_KEY_PROVIDER`, so a resolver
that has not opted in never treats a provider reference as a variable name. The privacy HMAC key follows the same
rule: a `dataprism.privacy.hmac-key.provider-reference` is read through `resolveProviderReference`
and an `environment-variable` through `resolve`.

The first failing check is the one reported, and the checks run in this order:

| Step | Code | When |
|---|---|---|
| 1 | `MISSING_CLUSTER_KEY` | A key id or its source is missing, both sources are set, one of the two keys is set without the other, or `next` or `previous` is set without a current key. Checked for the cluster key, the name key, `next`, then `previous` |
| 2 | `LITERAL_SECRET_FORBIDDEN` | A `value` is set on the cluster key, the name key, `next` or `previous` |
| 3 | `MISSING_MEMBER_INTERFACE`, `UNBOUNDED_MEMBER_INTERFACE`, `INVALID_CLUSTER_INTERFACE` | `member.interface` is missing for `tcp-ip` or `kubernetes`, matches every address, or is not an IPv4 literal or wildcard pattern |
| 4 | `INVALID_TRUSTED_RANGE`, `PUBLIC_MEMBER_INTERFACE` | A `trusted-ranges` entry does not parse or is wider than a `/24` outside the private blocks; then the interface, an advertised address or a bind-any setting reaches beyond the private blocks and the ranges |
| 5 | `MISSING_TRUSTED_NETWORK` | `trusted-network` is not `true` for `tcp-ip` or `kubernetes` |
| 6 | `CLUSTER_KEY_UNRESOLVED`, `NAME_KEY_UNRESOLVED` | A key id contains a dot (a blank key id is step 1). Checked for the cluster key, `next`, `previous`, then the name key |
| 7 | `CLUSTER_KEY_UNRESOLVED`, `CLUSTER_KEY_WEAK`, `NAME_KEY_UNRESOLVED`, `NAME_KEY_WEAK` | A reference does not resolve, or resolves to material shorter than 32 bytes. Each key is resolved and measured in turn: the cluster key, `next`, `previous`, then the name key |
| 8 | `HMAC_KEY_UNRESOLVED` | The privacy HMAC key cannot be resolved again to compare the cluster keys with it |
| 9 | `CLUSTER_KEY_SHARED`, `NAME_KEY_SHARED` | A cluster key (current, `next`, `previous`), then the name key, has the key id or the material of the privacy HMAC key |
| 10 | `AUDIT_HMAC_KEY_UNRESOLVED`, `AUDIT_HMAC_KEY_TOO_SHORT`, `CLUSTER_KEY_SHARED`, `NAME_KEY_SHARED` | Only with `dataprism.audit.hmac-key` set. An audit key (current or retired) does not resolve or is shorter than 32 bytes; then a cluster key (current, `next`, `previous`), then the name key, has the key id or the material of an audit key (current or retired) |
| 11 | `CLUSTER_KEY_SHARED`, `NAME_KEY_SHARED` | Only with `dataprism.links.keys` set. A cluster key (current, `next`, `previous`), then the name key, has the key id or the material of a link key (current or retiring). A link key that does not resolve here is left to `LINK_KEY_UNRESOLVED` |
| 12 | `NAME_KEY_SHARED` | The name key has the material of a cluster key |
| 13 | `DUPLICATE_CLUSTER_KEY_ID` | The `current`, `next`, `previous` and name key ids are not pairwise distinct |

The full property list, every refusal code, the Compose and Kubernetes examples
and the network isolation you must supply are on
[Running multiple instances](multiple-instances.md).

### Logging

The MCP SDK logs the raw JSON-RPC message at DEBUG, including client-supplied
arguments such as `subjectId`, and `Client initialize request` at INFO with the
client-supplied `clientInfo`. Data Prism pins the whole `io.modelcontextprotocol`
logger prefix to **WARN**, so neither line is written, on stdio and on
streamable HTTP, and any line a later SDK version adds is covered too.

- **Spring applications** (the server, the images and every starter
  application): `McpSdkLogPin`, an `EnvironmentPostProcessor` registered in
  `spring.factories`, adds `logging.level.io.modelcontextprotocol=WARN` as the
  lowest-precedence property source. Turning on `logging.level.root=DEBUG` does
  not undo it, and neither does a custom `logback-spring.xml`.
- **Plain-Java stdio** (`ExampleApplication`, on slf4j-simple):
  `org.slf4j.simpleLogger.log.io.modelcontextprotocol=warn` in
  `simplelogger.properties`.
- **A plain-Java embedder of `DataPrismMcpServer`** that uses its own SLF4J
  binding must set the same level itself.

Naming `io.modelcontextprotocol` (or one of its loggers) at DEBUG or INFO
yourself overrides the pin. That is unsupported in production, because it logs
client arguments.

## Defaults and derived settings

A Spring Boot developer sets only what is a security decision. The settings
below are defaulted or taken from Spring's own properties, and every one of
them is printed once at startup, at INFO, with its origin, so that nothing is
silent. A value you set yourself is not listed, except the topology, which is
always listed. The report never prints a secret or a key reference. It prints
the JWT issuer, and never the JWKS location.

| Setting | Default or derivation | Origin shown in the startup report |
|---|---|---|
| `dataprism.privacy.profile` | `DEFAULT` | `default` |
| `dataprism.privacy.scope-lifetime` | `PT8H` | `default` |
| `dataprism.identity.resolver` | `pass-through`, only while exactly one source is served | `default: one source served` |
| `dataprism.hazelcast.topology` | `single-node` | `default; each replica runs alone, so budgets and limits are per replica`, or `set` |
| `dataprism.transport.mode` | `http` | `default` |
| `dataprism.metrics.sink` | `micrometer`, only when Micrometer is on the classpath | `default: Micrometer on the classpath` |
| `dataprism.audit.writer-id` | the value of `spring.application.name`, when `writer-id` is not set | `derived from spring.application.name` |
| JWT issuer | `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `derived from spring.security.oauth2.resourceserver.jwt.issuer-uri` |
| JWT audiences | `spring.security.oauth2.resourceserver.jwt.audiences` | `derived from spring.security.oauth2.resourceserver.jwt.audiences` |
| JWT keys | `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` when set; otherwise issuer discovery through the issuer | `derived from spring.security.oauth2.resourceserver.jwt.jwk-set-uri`, or `derived: spring.security.oauth2.resourceserver.jwt.jwk-set-uri is unset, so keys are found through spring.security.oauth2.resourceserver.jwt.issuer-uri` |

Still mandatory, with no default: the HMAC key reference
(`dataprism.privacy.hmac-key`), the caller-claim mappings
(`dataprism.security.caller-claims`), the security policy
(`dataprism.security-policy`, including `role-sources`, case authorisation and
the client allowlist), the audit sink (`dataprism.audit.sink`), the JWT issuer
and audiences, the audit writer id where `spring.application.name` is unset, an
`IdentityResolver` or `dataprism.identity.resolver` with two or more sources, and,
in a starter application, a source and an `HmacKeyReferenceResolver` bean. See
[The mandatory settings](#the-mandatory-settings).

### Empty settings

A default applies only to a setting that is absent. Each setting below, set but
empty or only spaces, refuses startup, whichever source it comes from: an
environment variable, a system property, a YAML `key:` with nothing after it,
or a placeholder that resolves to nothing, such as `${NAME:}`. Give it a value
or remove it. `dataprism.hazelcast.identity-cache-ttl` can only be removed,
because any value refuses too.

| Setting, present and empty | Refusal |
|---|---|
| `dataprism.privacy.scope-lifetime` | [`INVALID_SCOPE_LIFETIME`](#invalid_scope_lifetime) |
| `dataprism.limits.max-response-size`, `.per-source-timeout`, `.request-timeout`, `.max-records-per-source`, `.max-source-response-size` | [`INVALID_REQUEST_LIMITS`](#invalid_request_limits) |
| `dataprism.batch.default-size`, `.ceiling`, `.max-response-size`, `.deadline`, and a blank entry of `.scope-sizes` | [`INVALID_BATCH_SETTING`](#invalid_batch_setting) |
| `dataprism.bulk.max-links`, `.max-exception-links`, `.deadline` | [`INVALID_BULK_SETTING`](#invalid_bulk_setting) |
| `dataprism.oversight.approval-ttl`, `dataprism.oversight.caller-rate-limit.requests`, `.window`, `dataprism.reidentification.approval-ttl` | [`INVALID_OVERSIGHT_LIMIT`](#invalid_oversight_limit) |
| `dataprism.audit.retention` | [`AUDIT_RETENTION_BELOW_MINIMUM`](#audit_retention_below_minimum) |
| `dataprism.audit.checkpoint.interval` | [`INVALID_AUDIT_CHECKPOINT_INTERVAL`](#invalid_audit_checkpoint_interval) |
| `dataprism.audit.segment-max-size` | [`INVALID_AUDIT_SEGMENT_SIZE`](#invalid_audit_segment_size) |
| `dataprism.hazelcast.lock-timeout` | [`INVALID_LOCK_TIMEOUT`](#invalid_lock_timeout) |
| `dataprism.hazelcast.approval-sweep-interval` | [`INVALID_APPROVAL_SWEEP_INTERVAL`](#invalid_approval_sweep_interval) |
| `dataprism.hazelcast.approval-minimum-members` | [`INVALID_APPROVAL_QUORUM`](#invalid_approval_quorum) |
| `dataprism.hazelcast.member.port` | [`INVALID_CLUSTER_PORT`](#invalid_cluster_port) |
| `dataprism.hazelcast.identity-cache-ttl` | [`INVALID_HAZELCAST_TTL`](#invalid_hazelcast_ttl) |
| `dataprism.transport.mode` | [`INVALID_TRANSPORT`](#invalid_transport) |

#### Empty sections

A section under `dataprism`, or `dataprism` itself, whose value is empty
(also `{}` or `[]`, as in `spring.application.json`) hides every setting below
it, such as `dataprism.oversight:` with its lines commented out while an
environment variable sets the rate limit. Startup refuses with [`INVALID_CONFIG_SHAPE`](#invalid_config_shape) where any property
source sets a setting, or a map or list entry, below such a section: remove the
section, or write the settings under it. A variable that only shares the prefix
does not count. A section of only spaces, or of a placeholder that resolves to
nothing, hides nothing. Nor does an empty map, such as `sources` or
`security-policy.roles`: its entries are still read, so it starts. An empty
entry, such as `sources.<name>` above its settings, hides them and refuses.

Some sections cannot be empty at all, with the same code. They are
`correlation.inbound`, `correlation.outbound`, `hazelcast.join`,
`hazelcast.join.kubernetes`, `hazelcast.member`, `hazelcast.security`,
`hazelcast.security.cluster-key` and its `.next` and `.previous`,
`hazelcast.security.name-key`, `oversight.caller-rate-limit`,
`paging.list-sources`, `audit.hmac-key`, `audit.output`, `audit.output.routing`,
`audit.listeners` and `audit.checkpoint`, each under `dataprism`. One of them
below another empty section is never reached, so it is not refused. Any other
empty section with nothing below it starts as if absent, except the entries of
a map, which are checked as entries: an empty `dataprism.sources.<name>:` still
refuses.

An empty `dataprism.oversight.approval-required-tools` refuses with the same
code where any property source also names a tool in it, under any spelling of
the name, so an unset variable cannot switch approval off. A file for one
environment therefore cannot empty the list of a base file: put the list in the
files of the environments that need it. Any other list of plain values is a
setting: an empty one replaces the list of a source with lower precedence.

#### Dropped list entries

A list is read from one source, from index 0 up to the first index that is
missing. An environment variable such as `DATAPRISM_AUDIT_ENTITY_TYPES_1` can
therefore be left out without a word. Startup refuses with
[`INVALID_CONFIG_SHAPE`](#invalid_config_shape) where such a variable is not
blank and is not read: an index below it is missing in the environment, the
environment also sets the list as one value, or its index has a leading zero.
Number the entries from 0 without a gap, or write the list as one value.

It refuses with the same code where two variables spell one entry, or the list as
one value, with different values: for example
`DATAPRISM_AUDIT_ENTITY_TYPES_0` and `DATAPRISM_AUDIT_ENTITYTYPES_0`. Only one of
them is read, so keep one spelling. The same value in both starts.

A list from a source with higher precedence replaces the whole list, so the
variables below it are not checked. The rule covers each list of plain values,
such as `oversight.approval-required-tools`, not the lists inside a map such as
`security-policy.roles`.

Not every gap has the code `INVALID_CONFIG_SHAPE`. Three lists are bound before this check runs,
so Spring's own binder refuses them: `dataprism.oversight.approval-required-tools`,
`dataprism.security-policy.allowed-clients` and
`dataprism.json-sources.config-location`, where the variable is spelt with no
underscore inside a key, as in `DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS_1`,
`DATAPRISM_SECURITYPOLICY_ALLOWEDCLIENTS_1` or
`DATAPRISM_JSONSOURCES_CONFIGLOCATION_1` alone. Startup still refuses, with
Spring's `Failed to bind properties under ...`, naming the elements it left
unbound.

### Scope lifetime

`dataprism.privacy.scope-lifetime` defaults to `PT8H`, one working session. It
does not rotate pseudonyms: the scope id is the case id, and the pseudonym is
derived from it with no expiry in either. The lifetime caps how long the
scope's cached identities, re-identification entries and scope-length links
are kept. A scope is extended on each request, so in practice it is an idle
limit. The caller's token expiry also caps it.

### Topology

`dataprism.hazelcast.topology` defaults to `single-node`: each replica runs
alone. Replicas with no `dataprism.hazelcast` settings therefore do not share
read budgets, link limits, or the pseudonym state they keep (the identity
cache), and the pause state, approvals and caller rate limits are per replica
too. A scope read budget of 100 allows 100 reads on each replica. The pseudonyms
themselves do not differ between replicas that have the same HMAC key. When the topology is defaulted and
`KUBERNETES_SERVICE_HOST` is set to a non-blank value, startup logs one WARN
that replicas will not share state, and does not refuse. An explicit
`single-node` gives no WARN. Any cluster-only setting (`join`, `member`,
`cluster-name`, `security`, `trusted-network`, `approval-minimum-members`,
`lock-timeout`, `approval-sweep-interval`) without an explicit `embedded`
topology refuses with `CLUSTER_SETTINGS_IGNORED`, naming the setting. So does an
application-supplied `PrivacyCluster` bean with the topology unset or `single-node`:
the bean would have no effect and budgets, pauses and approvals would be per
replica. Set `embedded` or remove the bean. An application that keeps the bean
but sets `single-node`, for example in a development profile, is refused too.
`dataprism.reidentification.enabled` without an explicit `embedded` topology
refuses as before. There is no missing-topology refusal any more.

### Load order

`DataPrismAutoConfiguration` loads last (`@AutoConfigureOrder(Ordered.LOWEST_PRECEDENCE)`),
so a default it supplies steps aside for a bean an application or an extension
auto-configuration declares with `@ConditionalOnMissingBean`: the identity
resolver, the scope budget, the oversight state, the approval store and the
rest. The JWT decoder is an auto-configuration of its own
(`JwtDecoderSupport$Configuration`), also last among ours, and ordered before
Boot's `OAuth2ResourceServerAutoConfiguration` by name, so Boot's decoder never
applies. A decoder that an application defines wins over both.

Limits, none of them a defect:

- An extension that declares `after = DataPrismAutoConfiguration`, or the same
  lowest order and a name that sorts later, can still lose its bean to ours.
- The reverse also holds. An extension whose bean is `@ConditionalOnBean` on a
  bean of the starter (for example `AuditRecorder`) must declare
  `after = DataPrismAutoConfiguration`. Without it, an unordered extension is
  evaluated before the starter's beans exist, the condition does not match, and
  the bean is skipped without a message.
- A decoder in an extension that sorts after Boot's class loses to Boot's, as it
  does in plain Spring Boot.
- A lazy bean typed `Object` is not seen until it is created. For the identity
  resolver the starter checks once, when startup has created the singletons: a
  bean of that kind created by then makes it refuse `MISSING_IDENTITY_RESOLVER`.
  A lazy one is not seen, the default stays in use, and nothing warns. Declare
  the bean with a type that names `IdentityResolver`. For other beans it is not
  detected.
- A `PrivacyCluster` bean in a parent context is not seen.
- Excluding the starter takes four classes, and `spring.autoconfigure.exclude` must list all of them, by name,
  because `MetricsWiring` and `McpSecurityWiring` are package-private:
  `io.github.aindriub.dataprism.spring.boot.DataPrismAutoConfiguration`,
  `io.github.aindriub.dataprism.spring.boot.MetricsWiring`,
  `io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport$Configuration` and
  `io.github.aindriub.dataprism.spring.boot.McpSecurityWiring`. The wiring does not step aside by itself.
  With only the first, a servlet application with no `JwtDecoder` bean of its own
  fails at startup with `NoSuchBeanDefinitionException: No bean named
  'dataPrismPropertiesValidated'`, because the decoder is still registered and
  depends on a bean the excluded class declares. With the starter and decoder classes
  but not the two wiring classes, the security chains are still registered and fail startup, because the
  settings and beans they depend on are gone.

### JWT settings

The JWT settings are Spring's own. `issuer-uri` is the trusted issuer. With
`jwk-set-uri` set, keys are fetched from it with no discovery; with it unset,
keys are found through issuer discovery on the issuer. `audiences` is a list: a
token must carry at least one of them, as in Spring Security, and an empty list
refuses with `MISSING_JWT_AUDIENCE`. Every existing check applies to the derived
values: an HTTPS location (plain HTTP is refused, local addresses included,
`INVALID_JWT_LOCATION`),
the issuer and audience validators, and `OPERATOR_AUDIENCE_SHARED`.

The `dataprism.security.jwt` keys are gone. Any key under `dataprism.security.jwt`
(for example `issuer`, `audience`, `jwk-set-uri` or `issuer-discovery-uri`, or
their environment-variable forms) refuses startup with `JWT_SETTINGS_MOVED`; the
message names the Spring key to use and never a configured value.

### Auto-configured beans

With the HTTP transport (the default) in a servlet application, the starter registers these beans, so an
application writes none of them. Each is listed with how to replace it.

| Bean | What it does | How to replace it |
|---|---|---|
| `dataPrismMcpSecurityChain` | A `SecurityFilterChain` at order `10` (`McpSecurityWiring.MCP_CHAIN_ORDER`) that matches exactly `dataprism.transport.http.path` and nothing else (compared with the decoded servlet path the container routes on, so `/%6Dcp` is `/mcp`), and requires a valid bearer JWT there. Any other request it is offered is denied, and the `ERROR` dispatch is permitted. It never matches the operator port when the operator surface is enabled. | It cannot be replaced or switched off. A chain the application adds is added beside it. |
| `dataPrismCatchAllSecurityChain` | A stateless `SecurityFilterChain` at the lowest precedence for every other path: a bearer JWT is required, except for `GET /health` and, when Actuator is present, `GET /actuator/health`, `/actuator/health/liveness` and `/actuator/health/readiness`. Any other Actuator endpoint, health group or component path needs the JWT. | Define any `SecurityFilterChain` bean: this one backs off. The MCP chain stays. |
| `dataPrismJwtCallerContextExtractor` | The `JwtCallerContextExtractor`, which turns the verified token into the authenticated caller. | Define an `McpTransportContextExtractor<HttpServletRequest>` bean. |
| `dataPrismPrivacyMetrics` | A `PrivacyMetrics` over the `MeterRegistry` bean; the only tag is `source`, and a failing registry never fails the reported call. Needs Micrometer on the classpath and `dataprism.metrics.sink` unset or `micrometer`. | Define a `PrivacyMetrics` bean. |

The MCP chain and the extractor register when all of these hold: `dataprism.transport.mode` is `http`; the
application is a servlet web application; and `HttpSecurity` and `JwtAuthenticationProvider` (the OAuth2
resource server's JWT support, which `spring-boot-starter-oauth2-resource-server` brings) are on the classpath.
When the first two hold and the chain is still absent, startup refuses `MISSING_MCP_SECURITY`; the message names
the missing class or says the chain was not registered, and never a configured value.

The chain order is `10` because the standalone server's operator chain is `@Order(1)` and matches by the
operator port, so it must run first. Application chains without an `@Order` come after `10`. Residual risk: an
application chain at a precedence above `10` that matches the MCP path with a request matcher decides that path
instead of ours. An application chain that matches every request (no `securityMatcher`) must be ordered after
`10`: at or before `10` it makes our MCP chain unreachable and startup fails with
`UnreachableFilterChainException`. The MCP tools still refuse a call that has no authenticated caller, as the
backstop.

Load order and its residual risks. The chains register at the lowest auto-configuration order, so an extension's
own chain or extractor is registered first and ours back off to it; and ahead of Boot's own web-security
configurations (servlet, management, OAuth2 resource server, OAuth2 client, authorization server and SAML), so
that their "no `SecurityFilterChain`" conditions see ours. The extractor is registered with the starter itself,
after extensions. The class never declares `after = DataPrismAutoConfiguration`.

1. "Application chain" includes a chain from an extension auto-configuration. One that matches only its own
   paths removes our catch-all and leaves the other paths of the host with no chain from us, while the MCP path
   stays protected.
2. An extension chain that sorts after Boot's security classes still meets ours first. The extension declares
   `beforeName` `io.github.aindriub.dataprism.spring.boot.McpSecurityWiring`.
3. Boot's OAuth2 login, SAML and authorization-server default chains back off to ours, so an application that
   uses them defines its own chain.

## Oversight, re-identification and the operator surface

Three groups, all off or empty by default. Together they turn the oversight and
re-identification libraries into deployed behaviour; the HTTP endpoints that
operate them exist on a second port and are described in
[Re-identification](reidentification.md#the-operator-http-surface).

### `dataprism.oversight`

| Property | Default | Meaning |
|---|---|---|
| `approval-required-tools` | empty | Tools whose calls need a human approval first. Only `get_entity_context`, `get_entity_contexts`, `compare_entity_sources`, `follow`, `follow_bulk`, `list_sources`, `describe_source` and `describe_entity_model` are valid |
| `approval-ttl` | `PT15M` | How long an approval request stays usable |
| `caller-rate-limit.requests` | unset | Requests one caller may make per window; unset means no limit |
| `caller-rate-limit.window` | `PT1M` | The rate-limit window |
| `max-pending-per-requester` | `5` | Live pending approvals one requester may hold. A further request is refused with `TOO_MANY_PENDING` and audited as a denial |

The MCP server is always built with an admission check, whatever these
properties say: a paused tool, scope or deployment is refused even when
nothing here is configured. Approval-required calls count against the caller
rate limit, as a call that is refused with `APPROVAL_REQUIRED` or
`APPROVAL_PENDING` has still been made; set a limit with that in mind.

With `dataprism.hazelcast.topology=embedded` and a join mode, the pause state,
the approval store and the rate limiter are shared across members that have
joined one cluster. With `single-node` they are per process. See
[Running multiple instances](multiple-instances.md).

| Code | Condition |
|---|---|
| `UNKNOWN_OVERSIGHT_TOOL` | An approval-required tool name that is not one of `get_entity_context`, `get_entity_contexts`, `compare_entity_sources`, `follow`, `follow_bulk`, `list_sources`, `describe_source` and `describe_entity_model` |
| `FOLLOW_NOT_APPROVAL_GATED` | `dataprism.links.enabled` is `true`, and `get_entity_context`, `get_entity_contexts` or `list_sources` is in `approval-required-tools` without `follow`; or a role has `FOLLOW_BULK` and `follow` or one of those tools is listed without `follow_bulk` |
| `INVALID_OVERSIGHT_LIMIT` | A non-positive `requests`, `window`, `approval-ttl` or `max-pending-per-requester`, here or under `dataprism.reidentification` |
| `OVERSIGHT_REQUIRES_OPERATOR_SURFACE` | Approval-required tools or a rate limit configured without `dataprism.operator.enabled=true` |

### `dataprism.reidentification`

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `false` | Builds the `ReidentificationService` bean. It is never an MCP tool: the tool list is the same with it on or off |
| `purposes` | none | The re-identification-only purposes a request may name |
| `roles` | none | Map of role name to a list of `REQUEST` and/or `APPROVE` |
| `four-eyes` | `true` | A second, distinct principal must approve before anything resolves |
| `approval-ttl` | `PT15M` | How long a pending or approved request stays usable |
| `max-pending-per-requester` | `5` | Live pending requests one requester may hold; the cap is enforced in the approval store |

| Code | Condition |
|---|---|
| `REIDENTIFICATION_INDEX_DISABLED` | Enabled with `dataprism.hazelcast.reidentification-enabled=false` |
| `REIDENTIFICATION_REQUIRES_CLUSTER` | Enabled with a topology other than `embedded`: the index lives in the cluster |
| `EMPTY_REIDENTIFICATION_PURPOSES` | Enabled with no non-blank purpose |
| `NO_REIDENTIFICATION_APPROVER` | Enabled with `four-eyes=true` and no role holding `APPROVE` |
| `REIDENTIFICATION_REQUIRES_OPERATOR_SURFACE` | Enabled without `dataprism.operator.enabled=true` |

`MISSING_REIDENTIFICATION_CONTROLS` and `dataprism.hazelcast.reidentification-controls-reference`
keep their existing meaning and are checked first.

### `dataprism.operator`

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `false` | Turns the operator surface on |
| `port` | none | The operator port; must differ from `server.port` (default `8080`) |
| `required-audience` | none | The JWT audience an operator token must carry |
| `required-scope` | none | The scope an operator token must carry |
| `address` | follows `server.address` | The address the operator connector binds to, for example `127.0.0.1`. Set independently of `server.address` so the operator port can stay on an internal interface |

| Code | Condition |
|---|---|
| `MISSING_OPERATOR_SECURITY` | Enabled without a valid `port`, `required-audience` or `required-scope` |
| `OPERATOR_PORT_SHARED` | `port` equal to `server.port` |
| `OPERATOR_AUDIENCE_SHARED` | `required-audience` equal to any entry of `spring.security.oauth2.resourceserver.jwt.audiences`, which would let one token serve both surfaces |
| `INVALID_OPERATOR_ADDRESS` | `address` is set and cannot be resolved to an address |
| `REIDENTIFICATION_MODULE_MISSING` | `dataprism.reidentification.enabled=true` with `data-prism-reidentification` absent from the classpath. The standalone server carries it; an embedded application using the starter must add it |

## Java-first now; generic JSON as a separately reviewed extension

V1 is **Java-first**. A source adapter is application/distribution code with an
annotated response model, written by hand or declared with `@DataPrismSource`. Configuration selects and parameterises that reviewed
adapter; it does not classify a DTO from its name or infer safety from an API
endpoint.

A configuration-driven JSON REST mode exists, but it is never a hidden
interpretation of `dataprism.sources`. It ships in `data-prism-connectors-rest`.

- **Spring Boot starter.** The starter brings that module, and it does nothing
  until `dataprism.json-sources.config-location` is set: no source, HTTP client
  or orchestrator is registered. The property binds from `application.yaml`, as
  one value or a list.
- **Standalone server.** The mode stays opt-in: it is never part of the base
  server distribution. Add it with `-Dloader.path=<data-prism-connectors-rest jar>`,
  the same way as any other reviewed adapter. Absent that jar and the property,
  a deployment is unaffected and this section does not apply.

Where `config-location` is set and its sources are not served, for example
because the connector is absent or the property arrives through
`@PropertySource`, startup refuses with `JSON_SOURCES_NOT_SERVED`. A location
supplied only by a `PropertySourcesPlaceholderConfigurer` bean is not detected.

### `dataprism.json-sources.config-location`

The one property this mode reads: a Spring resource location (`classpath:` or
`file:`) naming a YAML file with its own `json-sources:` root key, structurally
unrelated to `dataprism.sources` and never merged with it. From 0.8 it can also
be a list of such locations, so that several teams can each keep their own file:

```yaml
dataprism:
  json-sources:
    config-location:
      - file:/etc/dataprism/depot-sources.yaml
      - file:/etc/dataprism/carrier-sources.yaml
```

The property binds as one list with ordinary property-source precedence, so a
later source of configuration replaces the whole list. **A single value is never
split at commas**: a URL with a comma in it is one location. Every file is parsed
strictly and the sources are joined. A source name that appears in two files
refuses startup with `DUPLICATE_JSON_SOURCE`, naming the source and neither
location. A `tls:` block stated in two files refuses startup, and so does a
`tls:` block in one file beside a plaintext source in another.

A file looks like this:

```yaml
json-sources:
  loans:
    base-url: https://loans-api.internal.example
    path: /loans/{subject}
    timeout: PT2S
    model-version: "1"
    subject-json-path: $.account.id
    fields:
      $.account.id:
        identifier: true
      $.account.status:
        nonSensitive: "enumerated lifecycle state"
      $.applicant.name:
        classifications: [PII]
        namespace: PERSON_NAME
        action: SYNTHESIZE
      $.orders[*].sku:
        nonSensitive: "catalogue code, no free text"
```

Each named entry under `json-sources:` states, and only states:

- `base-url`, `path` and `timeout`: server-owned transport. This mode never
  defaults the timeout; it must be stated.
  - `base-url` must be `https`. Plain `http` is accepted only for a loopback host
    under fixture development. It may not carry user-info, a query or a fragment.
    The path of `base-url` is sent as you configure it. A percent-encoding is
    kept byte for byte, a character that a URI cannot carry is percent-encoded as
    UTF-8, and `//` is merged into `/`. An encoded dot segment (`%2e`) in it is
    refused like a plain one.
  - `path` is a fixed template that holds `{subject}` exactly once and stays
    under `base-url`. `/customers/{subject}`, `?id={subject}` and
    `/Customers('{subject}')` are accepted. It is refused with
    `JSON_SOURCE_PATH_INVALID` when it names a scheme or a host (also the host of
    `base-url`, and a leading `//`), has `{subject}` after a `#`, holds any other
    variable or braces around `{subject}`, or has no leading `/` and would be
    glued to the last segment of `base-url`. In the path of a record or JSON
    source, `%` followed by two hex digits is sent as written, in the path and in
    the query. Any other `%` is not an encoding: in a query or at the very end it
    is sent as `%25`, elsewhere each call fails and nothing is sent. The url of
    an HTTP interface source is different: it is written unencoded, and a `%` in
    it is encoded.
  - A request whose path has a whole `.` or `..` segment, `%2E` forms included,
    is refused before it is sent (`SOURCE_PATH_NOT_ALLOWED`).
- `model-version`: an explicit, non-blank tag an operator commits to, reviewed
  alongside the catalogue. It is a deployment-time contract, not a runtime check
  against the response body.
- `fields:`: the allowlisted classification catalogue, keyed by restricted
  JSONPath (below). Each entry states exactly one of `identifier: true`,
  `nonSensitive: <reason>` or `classifications` (with optional `namespace` and
  `action`).
- `subject-json-path`: the path, in the same syntax, of the field that carries
  this source's own identifier. It has no `[*]`, names an entry of `fields:`
  marked `identifier: true`, and that entry is the only one so marked
  (`JSON_SOURCE_SUBJECT_INVALID`).
- `correlation-header` (optional): see [`dataprism.correlation`](#dataprismcorrelation).

#### The path grammar

A key of `fields:` is `$` followed by steps. There are three steps:

| Step | Meaning |
|---|---|
| `.name` | A child. A dotted name uses letters, digits and `_`, and does not start with a digit |
| `['odd key']` | A child whose name needs quoting. Only `\'` and `\\` are escapes |
| `[*]` | Every element of an array. It never matches the members of an object |

A bare name that is a valid dotted name, such as `status`, means `$.status`. Keys
are compared exactly, with no case folding or Unicode normalisation.

**Coverage.** Every value in a response must be covered by exactly one path.

- A value under a key that no path declares is refused (`UNKNOWN_FIELD`) under
  the bundled profiles, before anything is returned.
- A path covers only the form it declares. `$.a.x` covers an object at `a`,
  `$.a[*].x` covers objects in an array at `a`, and a response that may send
  either declares both. A form that no path declares is refused with
  `NESTED_FIELD_NOT_STRUCTURED`, and so is a scalar where a path descends.
- A leaf path covers a scalar or an array of scalars at any depth. An object
  where a leaf is declared, alone or in an array, is refused with
  `NESTED_LEAF_NOT_SCALAR`.
- A `null` where a path descends is accepted.
- A leaf field directly under the root whose policy action is `REMOVE` is dropped
  whatever it holds.

These are refusals of a call, not of startup: the catalogue was valid when it
was loaded, and the wire shape differs from it.

**Limits.** A path has at most 15 steps after `$`, where each name and each
`[*]` is one. One source declares at most 64 object positions. An object inside
an array of arrays is not supported; arrays of arrays of scalars are.

**Refused at startup**, each naming the source and the key:

| Code | Refused |
|---|---|
| `JSON_PATH_NULL_KEY` | a null path. No `json-sources:` file gives one, because every key is read as text: `""` and `~` are `JSON_PATH_MALFORMED`, and `null` is the field `null` |
| `JSON_PATH_MALFORMED` | a key that does not start with `$` and is not a plain name (the empty key `""` too), an empty step, a bad dotted name, an unclosed quote or bracket, or a bad escape |
| `JSON_PATH_RECURSIVE_DESCENT` | `..` |
| `JSON_PATH_FILTER` | a filter `[?...]` |
| `JSON_PATH_UNION` | a union of quoted names or of indexes, such as `['a','b']` or `[0,1]` |
| `JSON_PATH_INDEX` | an array index, negative ones included; use `[*]` |
| `JSON_PATH_SLICE` | a slice `[1:2]` |
| `JSON_PATH_UNSUPPORTED` | a function call |
| `JSON_PATH_NOT_A_FIELD` | a path that does not start with a named step |
| `JSON_PATH_DUPLICATE` | two keys that are the same path |
| `JSON_PATH_LEAF_CROSSED` | one path declares a leaf that another goes through |
| `JSON_PATH_MIXED_ARRAY_SHAPE` | objects and scalars declared at one position |
| `JSON_PATH_OBJECT_IN_NESTED_ARRAY` | an object inside an array of arrays |
| `JSON_PATH_TOO_DEEP` | more than 15 steps |
| `JSON_PATH_TOO_MANY_OBJECTS` | more than 64 object positions |
| `JSON_PATH_RESERVED_KEY` | a root key this connector reserves |
| `JSON_PATH_CHAINABLE_WILDCARD` | a `chainable` entry whose path has `[*]` |

The `nested:` and `nested-catalogues:` keys of 0.8 are retired and refuse with
`JSON_SOURCE_NESTED_CATALOGUE_RETIRED`; see the
[0.9 migration notes](migration-0.9.md#breaking-json-source-fields-are-paths).

A worked example is in
[`docs/protect-your-own-api.md`](protect-your-own-api.md#a-nested-response).

#### Description and links

Each entry may also carry:

- `description:` (optional) — what the source holds, as `list_sources` and
  `describe_source` show it. Without it the source is listed as `A data source.`
  with no entity types, and startup logs how many sources use that generated
  text. Its keys:

  | Key | Meaning |
  |---|---|
  | `entity-types` | a list of entity types the source answers, each `[A-Za-z][A-Za-z0-9_-]{0,63}`; no duplicates |
  | `input-keys` | a list of key namespaces (`[a-z][a-z0-9-]{0,31}`) the source accepts as a subject key; at most eight, no duplicates |
  | `namespace-types` | a map from an `input-keys` namespace to one of the `entity-types`. Needed for a link target when there are several entity types and any input key |
  | `alias-description` | the neutral text shown under an alias. Written for the model, so it must not name the system |
  | `real-description` | the text shown under real names; the alias text is used when absent. It may name its own source, adapter class and host, but may not contain the name of another source, even as part of its adapter class or host |
  | `cost`, `freshness` | advisory hints: `cost` is `LOW`, `MEDIUM` or `HIGH`; `freshness` is `LIVE`, `NEAR_LIVE`, `HOURLY`, `DAILY` or `PERIODIC` |

  Description text must be one line of at most 240 characters made of letters,
  digits, spaces and the punctuation `. , ; : ( ) - _ / ' "`, with no key, URL,
  host name, address, or sensitive-looking value in it. A dotted run such as
  `e.g.` or `i.e.` looks like a host name and is refused, so write "for
  example". The alias text may not contain the name of any source, the adapter
  class or the host, and may not equal the real text. The real text may not
  contain the name of another source: a role may be granted this source and not
  that one (task 354). Names are compared after lower-casing and dropping every
  character that is not a letter or a digit, so `hr pay` and `HR_Pay` both name
  `hr-pay`, and a short source name is also found inside a longer word. In the
  real text, another source's name is excused only where it lies whole inside the
  source's own name, as `parcel` does in `parcel-service`. The adapter class and
  the host excuse nothing: the text may name them only if they hold no other
  source's name.
  A text that breaks one of these refuses startup with
  `INVALID_SOURCE_DESCRIPTION`, or `SOURCE_DESCRIPTION_LEAKS_NAME`; the message
  names the source and the rule and never the text. See
  [Describing a source](extending.md#describing-a-source).
- On the `identifier: true` entry of `fields:`,
  `chainable: true` with a `keyNamespace` says that the value is a key another
  source accepts, so a link can be issued from it. The two are stated together
  or not at all; anything else is `INVALID_CHAINABLE_FIELD`. Links are issued
  only when `dataprism.links.enabled` is `true`.

An optional top-level `tls:` block, identical in shape to the one `RestSource`
already supports, requires every source in the file to use `https`.

Startup fails closed and names the offending source for: a missing or
malformed required key, an unknown key, a bad `subject-json-path`, a field that
states more than one (or none) of its three allowed shapes, an unknown
classification, namespace or action value, and every path refusal above. A
response that is not a JSON object, or that is missing at request time, is a
source failure or `NO_DATA` respectively, not a configuration error.

A configured JSON source's transport is stated exactly once, in
`json-sources:`; it does not also need a `dataprism.sources` entry, and
`DataPrismContractValidator` does not require one — the base distribution's
contract validator recognises the `DataSourceAdapter` bean this mode
registers as reviewed without it appearing under `dataprism.sources` at all.
Naming it there too is allowed but never required; if you do, its `base-url`
must agree with the `json-sources:` value, and **startup refuses, naming
both, if they disagree** — the `json-sources:` value is always the
authoritative one actually dialled, so a `dataprism.sources` entry that
silently won an unused, disagreeing check would be exactly the hazard this
refusal closes.

## Startup refusal index

The server refuses to start rather than run half-configured, and prints a stable code. The refusal
block names what to change, gives an example value and links to the code's row here. The `json-sources`
codes, and a few others, arrive as a `StartupRefusalException`, whose block also prints `Where:`: the
source name and key, the property, the file location, or the end of a class name where a declared
source class has a blank name or cannot be loaded. When the trial call that a declared source gets at
startup (the startup probe) refuses with `INVALID_DECLARED_SOURCE`, the source name is followed by the
part at fault: `url`, `base-url`, `@PathVariable`, `@RequestParam Content-Type`,
`@RequestBody Content-Type`, `@RequestBody constructor`, or `startup probe` with the exception's class
name in brackets where it has one. After a file location comes the line of a YAML
syntax error, the `tls:` key, or the path of a key that is written twice, is unknown at the root of the
file, or uses an alias, an anchor or a tag: `…/depot-sources.yaml, key json-sources.customers.timeout`.
No refusal block prints the exception message. `Where:` shows a key as it is written, cut to 64
characters, and that includes a filter in a `fields:` key, so never put data in a key.

`Set` names a property, a `spring.*` key, a `json-sources:` file key, a bean, a dependency, source
code or an action on the cluster. An example for a secret is always a reference, never the secret. See
[Running multiple instances](multiple-instances.md#refusals) for how the cluster codes arise.

`SOURCE_MODEL_RECORD_NOT_DECLARED` is not a startup refusal: it is raised at call time, for a record
value at a position declared as anything but that record.

### Transport, correlation and the MCP surface

| Code | When | Set | Example |
|---|---|---|---|
| <a id="invalid_transport"></a>`INVALID_TRANSPORT` | [Set but empty](#empty-settings), so it is neither `http` nor `stdio` | property `dataprism.transport.mode` | `dataprism.transport.mode: http` |
| <a id="stdio_development_only"></a>`STDIO_DEVELOPMENT_ONLY` | `stdio` without `dataprism.transport.fixture-development` | property `dataprism.transport.mode` | `dataprism.transport.mode: http` |
| <a id="fixture_development_stdio_only"></a>`FIXTURE_DEVELOPMENT_STDIO_ONLY` | Fixture development is set with a mode other than `stdio` | property `dataprism.transport.fixture-development` | `dataprism.transport.fixture-development: false` |
| <a id="stdio_transport_unsupported"></a>`STDIO_TRANSPORT_UNSUPPORTED` | `stdio` inside a Spring application, which has no stdio wiring | property `dataprism.transport.mode`, with `dataprism.transport.fixture-development` false or removed: only stdio accepts it | `dataprism.transport: {mode: http, fixture-development: false}` |
| <a id="standalone_http_only"></a>`STANDALONE_HTTP_ONLY` | The standalone server serves protected HTTP only: the mode must be `http` and fixture development off | property `dataprism.transport.mode` and `dataprism.transport.fixture-development` | `dataprism.transport: {mode: http, fixture-development: false}` |
| <a id="mcp_transport_unavailable"></a>`MCP_TRANSPORT_UNAVAILABLE` | The HTTP transport needs a servlet web application; a non-web or reactive one has no MCP transport | spring key `spring.main.web-application-type`, with a servlet web starter on the classpath | `spring.main.web-application-type: servlet` |
| <a id="invalid_http_path"></a>`INVALID_HTTP_PATH` | The path does not start with `/`, is exactly `/`, or contains `//`, `?` or `*` | property `dataprism.transport.http.path` | `dataprism.transport.http.path: /mcp` |
| <a id="missing_caller_context_extractor"></a>`MISSING_CALLER_CONTEXT_EXTRACTOR` | The HTTP transport is on and the extractor bean yields nothing | bean McpTransportContextExtractor<HttpServletRequest> | `return a non-null extractor from your McpTransportContextExtractor bean, or remove the bean` |
| <a id="missing_mcp_security"></a>`MISSING_MCP_SECURITY` | Spring Security's web or JWT classes are not on the classpath, or the MCP security wiring was excluded. See [Auto-configured beans](#auto-configured-beans) | dependency `spring-boot-starter-oauth2-resource-server`, with `McpSecurityWiring` not excluded | `org.springframework.boot:spring-boot-starter-oauth2-resource-server` |
| <a id="invalid_correlation_header"></a>`INVALID_CORRELATION_HEADER` | Not an HTTP header name, or a header that must not carry a correlation id: `Authorization`, `Cookie`, `Proxy-Authorization`, and for an outbound header also `Host`, `Content-Length`, `Transfer-Encoding` and `Forwarded` | property `dataprism.correlation.inbound.header`, `dataprism.correlation.outbound.header` or the json-sources key correlation-header: the one that is not an HTTP header name, or that names a header such as Authorization, Cookie or Host | `dataprism.correlation.outbound.header: X-Correlation-Id` |
| <a id="invalid_correlation_format"></a>`INVALID_CORRELATION_FORMAT` | The format is not `opaque` or `traceparent` | property `dataprism.correlation.inbound.format` | `dataprism.correlation.inbound.format: opaque` |
| <a id="correlation_pattern_not_applicable"></a>`CORRELATION_PATTERN_NOT_APPLICABLE` | A pattern is set with the `traceparent` format | property `dataprism.correlation.inbound.pattern`, which `dataprism.correlation.inbound.format`: traceparent does not use: remove it | `remove dataprism.correlation.inbound.pattern` |
| <a id="invalid_correlation_pattern"></a>`INVALID_CORRELATION_PATTERN` | The pattern is not a valid regular expression | property `dataprism.correlation.inbound.pattern` | `dataprism.correlation.inbound.pattern: '[A-Za-z0-9-]{8,64}'` |
| <a id="correlation_required_without_header"></a>`CORRELATION_REQUIRED_WITHOUT_HEADER` | An inbound id is required but no header is named | property `dataprism.correlation.inbound.header` | `dataprism.correlation.inbound.header: X-Correlation-Id` |
| <a id="correlation_requires_http_transport"></a>`CORRELATION_REQUIRES_HTTP_TRANSPORT` | An inbound id is required without the HTTP transport | property `dataprism.transport.mode`, with `dataprism.transport.fixture-development` false or removed: `dataprism.correlation.inbound.required` needs http | `dataprism.transport: {mode: http, fixture-development: false}` |
| <a id="invalid_correlation_mdc_key"></a>`INVALID_CORRELATION_MDC_KEY` | The key does not match `[A-Za-z][A-Za-z0-9_.-]{0,63}` | property `dataprism.correlation.mdc-key` | `dataprism.correlation.mdc-key: upstreamRequestId` |
| <a id="correlation_mdc_key_reserved"></a>`CORRELATION_MDC_KEY_RESERVED` | Tracing or structured logging already writes that name | property `dataprism.correlation.mdc-key` | `dataprism.correlation.mdc-key: upstreamRequestId` |
| <a id="correlation_mdc_key_without_header"></a>`CORRELATION_MDC_KEY_WITHOUT_HEADER` | An MDC key is set but no inbound header | property `dataprism.correlation.inbound.header` | `dataprism.correlation.inbound.header: X-Correlation-Id` |

### JWT, callers and authorisation

| Code | When | Set | Example |
|---|---|---|---|
| <a id="missing_jwt_issuer"></a>`MISSING_JWT_ISSUER` | A protected deployment without an issuer | property `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `spring.security.oauth2.resourceserver.jwt.issuer-uri: https://issuer.example` |
| <a id="missing_jwt_audience"></a>`MISSING_JWT_AUDIENCE` | No audience, or a blank one | property `spring.security.oauth2.resourceserver.jwt.audiences` | `spring.security.oauth2.resourceserver.jwt.audiences: data-prism` |
| <a id="invalid_jwt_location"></a>`INVALID_JWT_LOCATION` | The JWKS URI, or the discovery address derived from the issuer, is not an HTTPS URI with a host and no user info, query or fragment | property `spring.security.oauth2.resourceserver.jwt.jwk-set-uri`, or with it unset `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `spring.security.oauth2.resourceserver.jwt.jwk-set-uri: https://issuer.example/jwks` |
| <a id="jwt_discovery_failed"></a>`JWT_DISCOVERY_FAILED` | Discovery did not answer, answered with no success status or too much, was not the expected JSON, named another issuer, or gave a `jwks_uri` that is not HTTPS | property `spring.security.oauth2.resourceserver.jwt.issuer-uri`, or set `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` | `spring.security.oauth2.resourceserver.jwt.jwk-set-uri: https://issuer.example/jwks` |
| <a id="jwt_settings_moved"></a>`JWT_SETTINGS_MOVED` | A retired key under `dataprism.security.jwt` is set | property `spring.security.oauth2.resourceserver.jwt.issuer-uri`, .jwk-set-uri and .audiences in place of any key under `dataprism.security.jwt`: remove those keys | `spring.security.oauth2.resourceserver.jwt.issuer-uri: https://issuer.example # and remove every key under dataprism.security.jwt` |
| <a id="jwt_settings_unsupported"></a>`JWT_SETTINGS_UNSUPPORTED` | A Spring JWT key that the decoder does not read is set | spring key `spring.security.oauth2.resourceserver.jwt.jws-algorithms` or `spring.security.oauth2.resourceserver.jwt.public-key-location`, or a JwtDecoder bean of your own, which then has to check issuer, audience and expiry itself | `remove spring.security.oauth2.resourceserver.jwt.jws-algorithms and spring.security.oauth2.resourceserver.jwt.public-key-location` |
| <a id="missing_caller_claim"></a>`MISSING_CALLER_CLAIM` | One of the three claim names is blank | property `dataprism.security.caller-claims.principal`, .roles and .investigation | `dataprism.security.caller-claims: {principal: sub, roles: roles, investigation: case_id}` |
| <a id="duplicate_caller_claim"></a>`DUPLICATE_CALLER_CLAIM` | The three claim names are not distinct | property `dataprism.security.caller-claims.principal`, .roles and .investigation: three different claims | `dataprism.security.caller-claims: {principal: sub, roles: roles, investigation: case_id}` |
| <a id="reserved_caller_claim"></a>`RESERVED_CALLER_CLAIM` | A claim name is a reserved tool-argument name, such as `caseId` or `purpose` | property `dataprism.security.caller-claims.principal`, .roles and .investigation | `dataprism.security.caller-claims: {principal: sub, roles: roles, investigation: case_id}` |
| <a id="missing_role_policy"></a>`MISSING_ROLE_POLICY` | No role is configured | property `dataprism.security-policy.roles` | `dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT` |
| <a id="blank_role"></a>`BLANK_ROLE` | A role name is blank | property `dataprism.security-policy.roles`: the entry with no name. Name it or remove it | `dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT # in place of the entry with no name` |
| <a id="empty_role_capabilities"></a>`EMPTY_ROLE_CAPABILITIES` | A role grants no capability | property `dataprism.security-policy.roles.<role>`: list what the role may do. A role that may do nothing is removed instead | `dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT` |
| <a id="unknown_capability"></a>`UNKNOWN_CAPABILITY` | A role grants a capability Data Prism does not know | property `dataprism.security-policy.roles.<role>`, with only GET_ENTITY_CONTEXT, COMPARE_ENTITY_SOURCES, FOLLOW, LIST_SOURCES, DESCRIBE_SOURCE, DESCRIBE_ENTITY_MODEL, GET_ENTITY_CONTEXTS, FOLLOW_BULK or EXPOSE_SOURCE_NAMES. Grant only what the role needs; the last can show it real source names | `dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT` |
| <a id="missing_role_sources"></a>`MISSING_ROLE_SOURCES` | A role that can call a tool names no source. A 0.8 policy taken over unchanged is refused here | property `dataprism.security-policy.role-sources.<role>`: every role in dataprism.security-policy.roles with a capability other than EXPOSE_SOURCE_NAMES names the sources it may use. A source that no pattern matches is denied; `"*"` grants every source, which keeps the 0.8 behaviour | `dataprism.security-policy.role-sources.investigator: customer # a registered source name, or "*" for every source` |
| <a id="invalid_source_role"></a>`INVALID_SOURCE_ROLE` | `role-sources` names a role that `roles` lacks, or one with only `EXPOSE_SOURCE_NAMES` | property `dataprism.security-policy.role-sources.<role>`: `<role>` is one of dataprism.security-policy.roles with a capability other than EXPOSE_SOURCE_NAMES. Correct the name or remove the entry | `dataprism.security-policy.role-sources.investigator: customer # under a role that calls a tool` |
| <a id="invalid_source_pattern"></a>`INVALID_SOURCE_PATTERN` | An entry of `role-sources` is not one of the three pattern forms | property `dataprism.security-policy.role-sources.<role>`: each entry is a source name, a name prefix ending in one `*`, or `*` alone. Case matters and nothing is trimmed | `dataprism.security-policy.role-sources.investigator: customer,crm-*` |
| <a id="empty_purpose_list"></a>`EMPTY_PURPOSE_LIST` | No purpose is configured | property `dataprism.security-policy.purposes` | `dataprism.security-policy.purposes: investigation` |
| <a id="blank_purpose"></a>`BLANK_PURPOSE` | A purpose is blank | property `dataprism.security-policy.purposes` | `dataprism.security-policy.purposes: investigation` |
| <a id="unsupported_case_authorisation"></a>`UNSUPPORTED_CASE_AUTHORISATION` | The setting accepts only `token-trusted` | property `dataprism.security-policy.case-authorisation`: remove it and declare a CaseAuthorizer bean. Its only value, token-trusted, is for development: it drops the check that the caller is assigned to the case | `remove dataprism.security-policy.case-authorisation and declare a CaseAuthorizer @Bean` |
| <a id="case_authorisation_conflict"></a>`CASE_AUTHORISATION_CONFLICT` | The setting and an application bean are both present | property `dataprism.security-policy.case-authorisation` and the CaseAuthorizer bean: keep the bean. The setting drops the check that the caller is assigned to the case | `remove dataprism.security-policy.case-authorisation to use your bean` |
| <a id="missing_case_authorizer"></a>`MISSING_CASE_AUTHORIZER` | No authoriser exists | bean CaseAuthorizer, which checks that the caller is assigned to the case. `dataprism.security-policy.case-authorisation`: token-trusted starts without one, but is for development: it drops that check | `a CaseAuthorizer @Bean whose isAuthorised returns true only for a caller assigned to the case` |
| <a id="case_authorizer_bypassed"></a>`CASE_AUTHORIZER_BYPASSED` | The authoriser is not a singleton, or a replacement `ScopeResolver` does not hold it | bean CaseAuthorizer and ScopeResolver | `make the CaseAuthorizer a singleton and pass that bean to your ScopeResolver, or remove your ScopeResolver` |
| <a id="unsupported_client_allowlist"></a>`UNSUPPORTED_CLIENT_ALLOWLIST` | The setting accepts only `unrestricted`; to restrict clients, list them in `allowed-clients` | property `dataprism.security-policy.allowed-clients`, to restrict clients, in place of `dataprism.security-policy.client-allowlist`. The only value client-allowlist accepts is unrestricted, which opens the server to every client | `dataprism.security-policy.allowed-clients: support-agent # and remove dataprism.security-policy.client-allowlist` |
| <a id="client_allowlist_conflict"></a>`CLIENT_ALLOWLIST_CONFLICT` | Two of them are present | property `dataprism.security-policy.allowed-clients`, `dataprism.security-policy.client-allowlist` and the ClientAllowlist bean: keep one, but not client-allowlist: unrestricted, which opens the server to every client | `remove dataprism.security-policy.client-allowlist, and dataprism.security-policy.allowed-clients too if you have a ClientAllowlist bean` |
| <a id="empty_client_allowlist"></a>`EMPTY_CLIENT_ALLOWLIST` | The list is empty | property `dataprism.security-policy.allowed-clients` | `dataprism.security-policy.allowed-clients: support-agent` |
| <a id="blank_allowed_client"></a>`BLANK_ALLOWED_CLIENT` | The list has a blank entry | property `dataprism.security-policy.allowed-clients` | `dataprism.security-policy.allowed-clients: support-agent` |
| <a id="missing_client_allowlist"></a>`MISSING_CLIENT_ALLOWLIST` | No allowlist exists | bean ClientAllowlist, or `dataprism.security-policy.allowed-clients`. `dataprism.security-policy.client-allowlist`: unrestricted also starts, but opens the server to every client | `dataprism.security-policy.allowed-clients: support-agent` |
| <a id="client_allowlist_bypassed"></a>`CLIENT_ALLOWLIST_BYPASSED` | The allowlist is not a singleton, or a replacement `AuthorizationService` does not hold it | bean ClientAllowlist and AuthorizationService | `make the ClientAllowlist a singleton and pass that bean to your AuthorizationService, or remove your AuthorizationService` |
| <a id="forbidden_privacy_override"></a>`FORBIDDEN_PRIVACY_OVERRIDE` | An application bean would replace a part of the privacy pipeline | bean an application bean of a framework-owned type: PrivacyPolicyResolver, RequestLimits, SourceCatalog, SourceVisibility, OrchestrationOptions, CatalogQueries, LinkKeys, LinkCodec, LinkAttemptGate, ToolAdmission, OversightPolicy or the link wiring | `remove that bean from the application context` |

### Privacy, keys and models

| Code | When | Set | Example |
|---|---|---|---|
| <a id="missing_privacy_profile"></a>`MISSING_PRIVACY_PROFILE` | No profile is named | property `dataprism.privacy.profile`: STRICT or DEFAULT, in capitals. DEFAULT gives personal data and addresses synthetic values that can be linked within a scope; STRICT redacts them | `dataprism.privacy.profile: STRICT` |
| <a id="unknown_privacy_profile"></a>`UNKNOWN_PRIVACY_PROFILE` | The name is no bundled profile; `DEFAULT` and `STRICT` are bundled | property `dataprism.privacy.profile`: STRICT or DEFAULT, in capitals. DEFAULT gives personal data and addresses synthetic values that can be linked within a scope; STRICT redacts them | `dataprism.privacy.profile: STRICT` |
| <a id="special_category_exposed"></a>`SPECIAL_CATEGORY_EXPOSED` | A profile maps a special category to anything weaker than `REDACT` or `REMOVE`. Only an application's own loading of a profile raises it | source code a privacy profile YAML your application loads | `action: REDACT` |
| <a id="invalid_scope_lifetime"></a>`INVALID_SCOPE_LIFETIME` | [Set but empty](#empty-settings), zero or negative | property `dataprism.privacy.scope-lifetime` | `dataprism.privacy.scope-lifetime: 8h` |
| <a id="unsupported_locale"></a>`UNSUPPORTED_LOCALE` | No built-in vocabulary has that locale | property `dataprism.privacy.locale` | `dataprism.privacy.locale: neutral` |
| <a id="missing_hmac_key_reference"></a>`MISSING_HMAC_KEY_REFERENCE` | No key id, or not exactly one source for the key | property `dataprism.privacy.hmac-key.key-id`, with exactly one of `dataprism.privacy.hmac-key.environment-variable` and `dataprism.privacy.hmac-key.provider-reference` | `dataprism.privacy.hmac-key: {key-id: privacy1, environment-variable: DATAPRISM_HMAC_KEY} # and no provider-reference beside it` |
| <a id="literal_secret_forbidden"></a>`LITERAL_SECRET_FORBIDDEN` | A key is written in the configuration | property `dataprism.privacy.hmac-key.value`, `dataprism.hazelcast.security.cluster-key.value` (also .next.value and .previous.value) or `dataprism.hazelcast.security.name-key.value`: remove it and reference the key with .environment-variable or .provider-reference | `dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY` |
| <a id="missing_key_provider"></a>`MISSING_KEY_PROVIDER` | A key reference and no resolver for it. The packaged server reads environment variables only, for the privacy, audit, cluster, name and link keys alike | bean HmacKeyReferenceResolver, for any key reference: `dataprism.privacy.hmac-key`, `dataprism.audit.hmac-key`, `dataprism.audit.retired-hmac-keys.<key-id>`, `dataprism.hazelcast.security.cluster-key` (also .next and .previous), `dataprism.hazelcast.security.name-key` or `dataprism.links.keys.<key-id>`. A provider-reference needs a bean that overrides resolveProviderReference; the packaged server reads environment-variable only, so there use that in its place | `an HmacKeyReferenceResolver @Bean that overrides resolve and resolveProviderReference` |
| <a id="hmac_key_unresolved"></a>`HMAC_KEY_UNRESOLVED` | The reference resolves to nothing, also while the audit or cluster keys are checked against it. The resolver's array is never changed or cleared | property `dataprism.privacy.hmac-key.environment-variable`, whose variable must be set for the server process, or `dataprism.privacy.hmac-key.provider-reference`, which your HmacKeyReferenceResolver bean must resolve | `dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY # and set that variable` |
| <a id="hmac_key_weak"></a>`HMAC_KEY_WEAK` | The key is shorter than 32 bytes | property the key named by `dataprism.privacy.hmac-key.environment-variable` or `dataprism.privacy.hmac-key.provider-reference` | `dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY # holding at least 32 random bytes` |
| <a id="unsupported_identity_resolver"></a>`UNSUPPORTED_IDENTITY_RESOLVER` | The only accepted value is `pass-through` | property `dataprism.identity.resolver`, whose only value is pass-through: one key for every source, so set it only if that is right for all of them. For a resolver of your own, remove it and declare an IdentityResolver bean | `remove dataprism.identity.resolver and declare your IdentityResolver @Bean with the return type IdentityResolver` |
| <a id="missing_identity_resolver"></a>`MISSING_IDENTITY_RESOLVER` | No resolver; or the default would be used where it is not safe: another resolver bean is hidden beside it, no source is configured, two or more sources are served, or the `ContextOrchestrator` is your own | bean IdentityResolver, declared with a type that names IdentityResolver (a @Bean method that returns Object is not seen). `dataprism.identity.resolver`: pass-through accepts one key for every source, so set it only if that is right for all of them. With no source configured, configure one | `a @Bean method with the return type IdentityResolver` |
| <a id="model_descriptor_file_not_found"></a>`MODEL_DESCRIPTOR_FILE_NOT_FOUND` | The path names no file; it is a file path, not a Spring resource location | property `dataprism.privacy.descriptor-file`: the plain path of a file that exists, with no file: or classpath: before it | `dataprism.privacy.descriptor-file: /etc/dataprism/models.yaml` |
| <a id="model_descriptor_file_unreadable"></a>`MODEL_DESCRIPTOR_FILE_UNREADABLE` | The path is not a readable regular file | property `dataprism.privacy.descriptor-file`: a file, not a directory, that the server user may read | `dataprism.privacy.descriptor-file: /etc/dataprism/models.yaml` |
| <a id="invalid_model_descriptor_file"></a>`INVALID_MODEL_DESCRIPTOR_FILE` | The file could not be parsed as a model descriptor | property the models and other content of the file named by `dataprism.privacy.descriptor-file` | `models: {com.example.Customer: {fields: {note: {classifications: PII}}}}` |
| <a id="unsafe_model_descriptor_undeclared_fields"></a>`UNSAFE_MODEL_DESCRIPTOR_UNDECLARED_FIELDS` | The file sets `undeclaredFields: NON_SENSITIVE` for a model | property undeclaredFields in the file named by `dataprism.privacy.descriptor-file` | `undeclaredFields: PROFILE_DEFAULT` |
| <a id="model_descriptor_resolver_replaced"></a>`MODEL_DESCRIPTOR_RESOLVER_REPLACED` | The file is set and a resolver or engine does not use the one built from it. A custom resolver needs the property unset | bean FieldMetadataResolver or JsonTreeScrubbingEngine, your own, which replaces what is built from `dataprism.privacy.descriptor-file`. Removing that property instead drops the classification the file adds | `remove your FieldMetadataResolver or JsonTreeScrubbingEngine bean` |
| <a id="invalid_chainable_field"></a>`INVALID_CHAINABLE_FIELD` | A chainable field is not an identifier, has no or conflicting key namespace, or has a shape or path the scrubber cannot issue a link from; in a `json-sources:` file it must be the subject field, with no `[*]` and only plain names | source code `@Chainable` on a model component, the descriptor file, or the json-sources keys chainable and keyNamespace. Only an identifier may be chainable, and in a json-sources file only the subject field, when every name in its path is only letters, digits and `_` and starts with no digit; otherwise remove chainable and keyNamespace. The two go together, and keyNamespace is `[a-z][a-z0-9-]{0,31}` | `{identifier: true, chainable: true, keyNamespace: customer} # the subject field` |
| <a id="source_model_not_a_record"></a>`SOURCE_MODEL_NOT_A_RECORD` | A source model, or a type inside it, is not a record | source code the response model of the source, and every type inside it | `public record Customer(String customerId) {}` |
| <a id="source_model_generic"></a>`SOURCE_MODEL_GENERIC` | A model record is generic, or a component has a parameterised type of your own | source code the response model of the source | `public record Orders(List<Order> orders) {} // no type parameter of your own` |
| <a id="source_model_map_of_record"></a>`SOURCE_MODEL_MAP_OF_RECORD` | A map holds a record | source code a Map component of the source model, to be a List | `List<Order> orders` |
| <a id="source_model_nested_collection_of_record"></a>`SOURCE_MODEL_NESTED_COLLECTION_OF_RECORD` | A record sits two collections or arrays deep | source code a nested collection or array in the source model, to be a single List | `List<Order> orders` |
| <a id="source_model_jackson_annotation"></a>`SOURCE_MODEL_JACKSON_ANNOTATION` | A Jackson annotation other than `@JsonAlias`, `@JsonCreator`, `@JsonDeserialize`, `@JsonSetter` and `@JsonIgnoreProperties(ignoreUnknown = true)` | source code the Jackson annotation on the source model. It is no way to hide a value: to keep one out, remove its component | `remove it, or use one that only affects reading, such as @JsonAlias` |
| <a id="source_model_not_readable"></a>`SOURCE_MODEL_NOT_READABLE` | A record in a named module that does not open its package to Data Prism with an unqualified `opens` | source code the module-info.java of the model's module | `opens com.example.model;` |

### Sources and the catalog

| Code | When | Set | Example |
|---|---|---|---|
| <a id="missing_source_adapter"></a>`MISSING_SOURCE_ADAPTER` | No source is configured or supplied | property `dataprism.sources.<name>` with a DataSourceAdapter bean of that name, or `dataprism.json-sources.config-location` | `dataprism.json-sources.config-location: file:/etc/dataprism/sources.yaml` |
| <a id="unresolved_source_adapter"></a>`UNRESOLVED_SOURCE_ADAPTER` | A configured source has no adapter of its name | bean DataSourceAdapter, one for every name under `dataprism.sources` | `a DataSourceAdapter bean whose sourceName() is the name under dataprism.sources, such as customer` |
| <a id="unreviewed_source_adapter"></a>`UNREVIEWED_SOURCE_ADAPTER` | An adapter is named neither under `dataprism.sources` nor by a JSON source | property `dataprism.sources.<name>`, named after the sourceName() of the DataSourceAdapter bean. The entry states that you reviewed that adapter, which the server cannot check; if you did not, remove the bean | `dataprism.sources: {customer: {base-url: https://api.example.invalid, timeout: 2s}}` |
| <a id="blank_source_name"></a>`BLANK_SOURCE_NAME` | A source key is blank | property `dataprism.sources.<name>`: the entry with no name. Name it or remove it | `dataprism.sources: {customer: {base-url: https://api.example.invalid, timeout: 2s}} # in place of the entry with no name` |
| <a id="invalid_source"></a>`INVALID_SOURCE` | A source entry is empty | property `dataprism.sources.<name>` | `dataprism.sources: {customer: {base-url: https://api.example.invalid, timeout: 2s}}` |
| <a id="invalid_source_name"></a>`INVALID_SOURCE_NAME` | The name is not lower-case letters, digits and `-` starting with a letter, at most 64 characters, or cannot be used in a property name | source code the name of `@DataPrismSource`, the value `DataSourceAdapter.sourceName()` returns, or an entry's key under json-sources | `customer-records` |
| <a id="invalid_source_url"></a>`INVALID_SOURCE_URL` | Missing, not a URI, or not HTTPS with a host and no user info, query or fragment. Plain `http` is accepted only for localhost under fixture development | property `dataprism.sources.<name>.base-url` | `dataprism.sources.customer.base-url: https://api.example.invalid` |
| <a id="invalid_source_timeout"></a>`INVALID_SOURCE_TIMEOUT` | Missing, not a duration, zero or negative | property `dataprism.sources.<name>.timeout` | `dataprism.sources.customer.timeout: 2s` |
| <a id="invalid_source_mtls"></a>`INVALID_SOURCE_MTLS` | One of the two is set without the other | property `dataprism.sources.<name>.mtls.key-reference` and `dataprism.sources.<name>.mtls.trust-reference`: set both, or neither. Data Prism does not read them and gives the source no client certificate; only an adapter of your own can act on them | `dataprism.sources: {customer: {mtls: {key-reference: CUSTOMER_MTLS_KEY_REF, trust-reference: CUSTOMER_MTLS_TRUST_REF}}}` |
| <a id="invalid_source_credential_reference"></a>`INVALID_SOURCE_CREDENTIAL_REFERENCE` | The reference contains a space; it names a credential and is never the credential | property `dataprism.sources.<name>.service-credential-reference` | `dataprism.sources.customer.service-credential-reference: CUSTOMER_CREDENTIAL_REF` |
| <a id="unsupported_source_setting"></a>`UNSUPPORTED_SOURCE_SETTING` | A `@DataPrismSource` source sets mutual TLS or a credential reference, which nothing reads | property `dataprism.sources.<name>.mtls.key-reference`, `dataprism.sources.<name>.mtls.trust-reference` and `dataprism.sources.<name>.service-credential-reference` of a declared source, which nothing reads: remove them. A source that needs one takes a DataSourceAdapter bean of your own | `remove the mtls block and service-credential-reference of that entry under dataprism.sources` |
| <a id="source_header_not_allowed"></a>`SOURCE_HEADER_NOT_ALLOWED` | A static header off the allowlist or with a credential-shaped value, a `@RequestHeader` subject whose name does not end in `-Id` or names a credential, or a final request header the startup probe refuses. See [extending.md](extending.md) | source code the headers of the `@DataPrismSource` interface: only Accept, Accept-Language, Content-Type, User-Agent, X-Client-Name, X-Client-Version, Api-Version and X-Api-Version, with no credential in them; or the name of its `@RequestHeader` subject, which must end in -Id and name no credential | `headers = "Accept=application/json"` |
| <a id="invalid_declared_source"></a>`INVALID_DECLARED_SOURCE` | The declaration has a wrong shape, parameter, return type, path or url; its name is declared twice or answered by another adapter; its class cannot be loaded; the request body record refuses the sample subject in its constructor; the subject never reaches the request; a url or `base-url` with a `.` or `..` segment, or a request outside `base-url`; a `String` body that is not `text/plain`; a form that would put the subject in the URL; a record body labelled US-ASCII or with `Content-Type` values that disagree or cannot be read; or the trial call at startup fails, for example on an `accept` or `contentType` that is not a media type, a url variable that nothing fills, or a record that no converter can write. See [extending.md](extending.md) | source code the `@DataPrismSource` type: an `@LlmExposedModel` record with a relative path holding one {subject} segment, or an HTTP interface, with no path, with one exchange method returning such a record and taking the subject id; no host in its url, and each name answered once. After the source name, `Where:` can name a part. url or `base-url`: no . or .. segment, and the url starts with /. `@PathVariable`: the url holds its {name} before any #. `@RequestParam` Content-Type: a form is `application/x-www-form-urlencoded` with no parameter. `@RequestBody` Content-Type: `text/plain` for a String; for a record one value, not in US-ASCII. `@RequestBody` constructor: it accepts any String. startup probe: accept and contentType are media types, the url has no other {variable}, and a converter can write the record as its contentType, such as `application/json` | `@DataPrismSource(name = "customers", path = "/customers/{subject}") on an @LlmExposedModel record` |
| <a id="invalid_source_description"></a>`INVALID_SOURCE_DESCRIPTION` | The block has a wrong shape, a duplicate, a bad entity type, key namespace, mapping or hint, more than eight input keys; the text is over 240 characters or more than one line, holds characters or a location or a sensitive shape it may not, or the alias equals the real text; or `description()` failed. See [`dataprism.catalog`](#dataprismcatalog) and [`dataprism.json-sources.config-location`](#dataprismjson-sourcesconfig-location) | json-sources key description of a json-sources entry, or description() of your DataSourceAdapter. alias-description and real-description differ; each is one line, not blank, of at most 240 letters, digits and plain punctuation, with no URL, host name or personal data. entity-types: `[A-Za-z][A-Za-z0-9_-]{0,63}`. input-keys: at most 8, `[a-z][a-z0-9-]{0,31}`. namespace-types: input key to entity type. cost: low, medium or high. freshness: live, near_live, hourly, daily or periodic. No duplicates | `alias-description: Reference entries` |
| <a id="source_description_leaks_name"></a>`SOURCE_DESCRIPTION_LEAKS_NAME` | The alias text names the source, another source, the adapter class or the host; or the real text names another source (a role may see one source and not another, task 354) | json-sources key description.alias-description and real-description of a json-sources entry, or of your adapter's description(): neither may name another source; alias-description also not this source, its adapter class or its host | `alias-description: Reference entries` |
| <a id="invalid_catalog_setting"></a>`INVALID_CATALOG_SETTING` | The limit is not a positive integer or is above `dataprism.limits.max-sources`, or a scope pattern is blank or has a `*` anywhere but once at its end | property `dataprism.catalog.unselected-source-limit` (positive, no more than `dataprism.limits.max-sources`) or `dataprism.catalog.real-names-scopes` (each a scope id, or a prefix ending in one *; a scope that matches can be shown real source names) | `dataprism.catalog.unselected-source-limit: 1 # no more than dataprism.limits.max-sources` |
| <a id="unknown_source_pattern"></a>`UNKNOWN_SOURCE_PATTERN` | A full source name in `role-sources` is not a registered source | property `dataprism.security-policy.role-sources.<role>`: a full name must be a registered source. Correct it, remove it, or use a prefix ending in one `*` for a source that comes later | `dataprism.security-policy.role-sources.investigator: customer # a registered source name` |
| <a id="missing_paging_key"></a>`MISSING_PAGING_KEY` | More sources than one page of `dataprism.paging.list-sources.page-size` and no link key | property `dataprism.links.key-id` with `dataprism.links.keys.<key-id>.environment-variable` | `dataprism.links.key-id: link1` |
| <a id="invalid_paging_setting"></a>`INVALID_PAGING_SETTING` | A value is not a positive number or duration, the page size is above the maximum, the maximum is above 65535, or with links enabled the lifetime exceeds `dataprism.links.lifetime` | property `dataprism.paging.lifetime` (positive and, while links are enabled, no longer than `dataprism.links.lifetime`), `dataprism.paging.list-sources.page-size` (positive, no more than max-page-size) or `dataprism.paging.list-sources.max-page-size` (1 to 65535) | `dataprism.paging.lifetime: PT1M # no longer than dataprism.links.lifetime` |
| <a id="invalid_request_limits"></a>`INVALID_REQUEST_LIMITS` | [Set but empty](#empty-settings); or a limit is not positive, the response size is too large, the request timeout is shorter than the per-source timeout, or a per-source cap is out of range or cannot be read, or limits are set without the auto-configuration that binds them | property `dataprism.limits.max-sources`, `dataprism.limits.max-records`, `dataprism.limits.max-response-size`, `dataprism.limits.max-concurrency`, `dataprism.limits.scope-read-budget`, `dataprism.limits.scope-total-read-budget`, `dataprism.limits.per-source-timeout`, `dataprism.limits.request-timeout`, `dataprism.limits.max-records-per-source` (at least 2, at most max-records) or `dataprism.limits.max-source-response-size` (at most max-response-size): each positive, max-response-size below 2GB, and request-timeout not shorter than per-source-timeout. Where the data-prism auto-configuration is excluded, remove every `dataprism.limits` setting | `dataprism.limits: {per-source-timeout: 3s, request-timeout: 10s}` |
| <a id="invalid_batch_setting"></a>`INVALID_BATCH_SETTING` | [Set but empty](#empty-settings); or a size is not a positive whole number or is above the ceiling, a scope size entry cannot be read, the response size is below `dataprism.limits.max-response-size` or too large, or the deadline is below `dataprism.limits.per-source-timeout` | property `dataprism.batch.default-size` (positive, at most `dataprism.batch.ceiling`), `dataprism.batch.ceiling` (positive), `dataprism.batch.scope-sizes` (each a scope pattern, = and a size at most the ceiling), `dataprism.batch.max-response-size` (at least `dataprism.limits.max-response-size`, below 2GB) or `dataprism.batch.deadline` (at least `dataprism.limits.per-source-timeout`) | `dataprism.batch.default-size: 16 # a whole number, at most dataprism.batch.ceiling` |
| <a id="invalid_bulk_setting"></a>`INVALID_BULK_SETTING` | [Set but empty](#empty-settings); or a limit is not a positive whole number, `max-exception-links` is above `max-links`, or the deadline is below `dataprism.limits.per-source-timeout` | property `dataprism.bulk.max-links` (positive), `dataprism.bulk.max-exception-links` (positive, at most `dataprism.bulk.max-links`) or `dataprism.bulk.deadline` (at least `dataprism.limits.per-source-timeout`) | `dataprism.bulk.max-links: 100` |

### Links and key resolvers

| Code | When | Set | Example |
|---|---|---|---|
| <a id="link_key_unresolved"></a>`LINK_KEY_UNRESOLVED` | No key id, the id names no entry, an entry does not give exactly one source, or a reference resolves to nothing | property `dataprism.links.key-id`, which must name an entry of `dataprism.links.keys.<key-id>`, and in each entry exactly one of .environment-variable and .provider-reference: the variable that environment-variable names must be set for the server process; a provider-reference needs an HmacKeyReferenceResolver bean that reads it | `dataprism.links: {key-id: link1, keys: {link1: {environment-variable: DATAPRISM_LINK_KEY}}} # and set that variable` |
| <a id="link_key_weak"></a>`LINK_KEY_WEAK` | A link key is shorter than 32 bytes | property the key named by `dataprism.links.keys.<key-id>.environment-variable` or .provider-reference | `dataprism.links.keys.link1.environment-variable: DATAPRISM_LINK_KEY # holding at least 32 random bytes` |
| <a id="link_key_shared"></a>`LINK_KEY_SHARED` | A link key has the id or the material of the pseudonymisation key | property `dataprism.links.key-id` and `dataprism.links.keys.<key-id>`: no entry may have the id or the key of `dataprism.privacy.hmac-key`. Rename or replace the one that does | `dataprism.links: {key-id: link1, keys: {link1: {environment-variable: DATAPRISM_LINK_KEY}}} # a key of its own, not the pseudonymisation key` |
| <a id="invalid_link_lifetime"></a>`INVALID_LINK_LIFETIME` | Not a duration of at least one second, or `scope` | property `dataprism.links.lifetime` | `dataprism.links.lifetime: PT15M` |
| <a id="invalid_link_limit"></a>`INVALID_LINK_LIMIT` | The key id is not 1 to 16 of `A-Z`, `a-z`, `0-9`, `_` and `-`, or a limit is out of range: 1 to 500, 616 to 4096, a positive count, a positive duration, 0 to `PT30S` | property `dataprism.links.key-id` (1 to 16 letters, digits, _ and -), .max-per-response (1 to 500), .max-length (616 to 4096), .invalid-attempt-limit (positive), .invalid-attempt-window (a positive duration) or .clock-skew (0 to PT30S) | `dataprism.links.max-per-response: 100` |
| <a id="missing_shared_link_limiter"></a>`MISSING_SHARED_LINK_LIMITER` | Sealed links are in use on a member of a cluster, and the failed-attempt count is not shared | bean ClusterWideLinkAttemptLimiter, for a limiter whose failed-attempt count every member shares. The type asserts that and the server cannot check it: with a count per member, a caller gets the limit again on each | `declare your shared limiter @Bean with the return type ClusterWideLinkAttemptLimiter` |
| <a id="follow_not_approval_gated"></a>`FOLLOW_NOT_APPROVAL_GATED` | A tool that issues links needs approval but `follow` does not; or `follow` or such a tool needs it, a role has `FOLLOW_BULK` and `follow_bulk` does not | property `dataprism.oversight.approval-required-tools`: add follow, and follow_bulk where a role has FOLLOW_BULK, and keep the tools it lists. A tool left out runs without approval | `dataprism.oversight.approval-required-tools: get_entity_context, follow, follow_bulk # your own list, with follow and follow_bulk added` |
| <a id="invalid_key_resolver"></a>`INVALID_KEY_RESOLVER` | A name outside `[a-z][a-z0-9-]{0,31}`, one namespace on both sides, or a method that throws | bean KeyResolver | `name() returns a lower-case name such as crm-to-billing, with from() and to() different` |
| <a id="duplicate_key_resolver"></a>`DUPLICATE_KEY_RESOLVER` | Two resolvers share a pair or a name | bean KeyResolver | `keep one bean per (from, to) pair, each with its own name()` |
| <a id="invalid_key_resolver_setting"></a>`INVALID_KEY_RESOLVER_SETTING` | Out of range: 1 to 16 targets, a positive duration, a positive cost | property `dataprism.key-resolvers.max-targets` (1 to 16), .timeout (a positive duration) or .budget-cost (a positive whole number) | `dataprism.key-resolvers.max-targets: 4` |

### Audit and metrics

| Code | When | Set | Example |
|---|---|---|---|
| <a id="missing_audit_sink"></a>`MISSING_AUDIT_SINK` | No sink is named | property `dataprism.audit.sink`: hash-chained, slf4j or approved-sink. hash-chained writes a tamper-evident chain and needs `dataprism.audit.file-path` or `dataprism.audit.directory`; slf4j writes log lines with no chain; approved-sink is your own AuditSink bean | `dataprism.audit: {sink: hash-chained, file-path: /var/log/dataprism/audit.log}` |
| <a id="unknown_audit_sink"></a>`UNKNOWN_AUDIT_SINK` | The sink is not `approved-sink`, `slf4j` or `hash-chained` | property `dataprism.audit.sink`: hash-chained, slf4j or approved-sink. hash-chained writes a tamper-evident chain and needs `dataprism.audit.file-path` or `dataprism.audit.directory`; slf4j writes log lines with no chain; approved-sink is your own AuditSink bean | `dataprism.audit: {sink: hash-chained, file-path: /var/log/dataprism/audit.log}` |
| <a id="audit_sink_bean_required"></a>`AUDIT_SINK_BEAN_REQUIRED` | `approved-sink` without an `AuditSink` bean | bean AuditSink, which `dataprism.audit.sink`: approved-sink needs. With none of your own, `dataprism.audit.sink`: hash-chained with `dataprism.audit.file-path` writes a tamper-evident chain; slf4j writes none | `declare an AuditSink @Bean` |
| <a id="missing_audit_writer"></a>`MISSING_AUDIT_WRITER` | Neither is set | property `dataprism.audit.writer-id` or `spring.application.name` | `dataprism.audit.writer-id: data-prism-1` |
| <a id="invalid_audit_writer"></a>`INVALID_AUDIT_WRITER` | The id contains `/` | property `dataprism.audit.writer-id` | `dataprism.audit.writer-id: data-prism-1` |
| <a id="invalid_audit_reference"></a>`INVALID_AUDIT_REFERENCE` | The key is set at all | property `dataprism.audit.credential-reference`: refused if set, Data Prism does not read it | `remove dataprism.audit.credential-reference` |
| <a id="missing_audit_file_path"></a>`MISSING_AUDIT_FILE_PATH` | `hash-chained` with nowhere to write | property `dataprism.audit.file-path` or `dataprism.audit.directory` | `dataprism.audit.file-path: /var/log/dataprism/audit.log` |
| <a id="ambiguous_audit_location"></a>`AMBIGUOUS_AUDIT_LOCATION` | Both are set | property `dataprism.audit.directory` and `dataprism.audit.file-path`: keep one | `remove dataprism.audit.file-path` |
| <a id="audit_sink_file_unusable"></a>`AUDIT_SINK_FILE_UNUSABLE` | The path cannot be opened for writing | property `dataprism.audit.file-path` or `dataprism.audit.directory`: a path the server user may write to. The directory that holds file-path must exist | `dataprism.audit.file-path: /var/log/dataprism/audit.log` |
| <a id="retention_requires_checkpoint"></a>`RETENTION_REQUIRES_CHECKPOINT` | `directory` without a checkpoint file | property `dataprism.audit.checkpoint.file-path`, which `dataprism.audit.directory` needs: a file outside that directory | `dataprism.audit.checkpoint.file-path: /var/lib/dataprism-checkpoints/checkpoints.log` |
| <a id="audit_checkpoint_same_as_audit_file"></a>`AUDIT_CHECKPOINT_SAME_AS_AUDIT_FILE` | The checkpoint is the audit file, or inside the audit directory | property `dataprism.audit.checkpoint.file-path`: neither the file of `dataprism.audit.file-path` nor inside `dataprism.audit.directory` | `dataprism.audit.checkpoint.file-path: /var/lib/dataprism-checkpoints/checkpoints.log # outside dataprism.audit.directory` |
| <a id="audit_checkpoint_file_unusable"></a>`AUDIT_CHECKPOINT_FILE_UNUSABLE` | The checkpoint file cannot be opened | property `dataprism.audit.checkpoint.file-path`: a file the server user may write to, in a directory that exists | `dataprism.audit.checkpoint.file-path: /var/lib/dataprism/checkpoints.log` |
| <a id="invalid_audit_checkpoint_interval"></a>`INVALID_AUDIT_CHECKPOINT_INTERVAL` | [Set but empty](#empty-settings); or zero or negative | property `dataprism.audit.checkpoint.interval` | `dataprism.audit.checkpoint.interval: PT5M` |
| <a id="audit_retention_below_minimum"></a>`AUDIT_RETENTION_BELOW_MINIMUM` | [Set but empty](#empty-settings), or under six months without the override | property `dataprism.audit.retention`, at least P6M. `dataprism.audit.retention-override`: true accepts a shorter period, which EU AI Act Art. 19 allows only under Union or national law | `dataprism.audit.retention: P6M` |
| <a id="audit_segment_size_requires_directory"></a>`AUDIT_SEGMENT_SIZE_REQUIRES_DIRECTORY` | `segment-max-size` without `directory` | property `dataprism.audit.directory`, which `dataprism.audit.segment-max-size` needs, in place of `dataprism.audit.file-path` and with `dataprism.audit.checkpoint.file-path` outside it | `dataprism.audit: {directory: /var/log/dataprism/audit, checkpoint: {file-path: /var/lib/dataprism-checkpoints/checkpoints.log}} # and remove dataprism.audit.file-path` |
| <a id="invalid_audit_segment_size"></a>`INVALID_AUDIT_SEGMENT_SIZE` | [Set but empty](#empty-settings); or under 1MB | property `dataprism.audit.segment-max-size` | `dataprism.audit.segment-max-size: 64MB` |
| <a id="invalid_audit_listener_queue_capacity"></a>`INVALID_AUDIT_LISTENER_QUEUE_CAPACITY` | Zero or negative | property `dataprism.audit.listeners.queue-capacity` | `dataprism.audit.listeners.queue-capacity: 1024` |
| <a id="audit_recorder_replaced_with_hmac_key"></a>`AUDIT_RECORDER_REPLACED_WITH_HMAC_KEY` | Your recorder replaces the built-in one, so the audit key would sign nothing | bean AuditRecorder, or `dataprism.audit.hmac-key`: keep one. Without the key, whoever can write the audit file can rebuild its chain | `remove your AuditRecorder bean` |
| <a id="audit_event_listeners_not_replaceable"></a>`AUDIT_EVENT_LISTENERS_NOT_REPLACEABLE` | A second dispatcher bean | bean AuditEventListeners | `declare AuditEventListener beans and remove your AuditEventListeners bean` |
| <a id="invalid_audit_entity_type"></a>`INVALID_AUDIT_ENTITY_TYPE` | An entry does not match `[A-Za-z][A-Za-z0-9_-]{0,63}` | property `dataprism.audit.entity-types` | `dataprism.audit.entity-types: Customer, Order` |
| <a id="unknown_audit_field"></a>`UNKNOWN_AUDIT_FIELD` | A key is not an audit field | property `dataprism.audit.output.field-names.<field>`: the key that is not a field of the audit event, such as tool, clientId or principalId. Rename it or remove it | `dataprism.audit.output.field-names.tool: custom.action # in place of the unknown key` |
| <a id="invalid_audit_field_path"></a>`INVALID_AUDIT_FIELD_PATH` | An output path does not follow its pattern, or the output settings could not be read | property `dataprism.audit.output.field-names.<field>` | `dataprism.audit.output.field-names.tool: custom.action` |
| <a id="audit_field_mapping_conflict"></a>`AUDIT_FIELD_MAPPING_CONFLICT` | Two output paths are equal, or one is a prefix of another | property `dataprism.audit.output.field-names.<field>` and `dataprism.audit.output.routing`: no two output paths may be equal, and none may be the start of another, as event is of event.dataset | `dataprism.audit.output.field-names.tool: custom.action` |
| <a id="invalid_audit_field_preset"></a>`INVALID_AUDIT_FIELD_PRESET` | Neither `canonical` nor `ecs` | property `dataprism.audit.output.field-preset` | `dataprism.audit.output.field-preset: ecs` |
| <a id="invalid_audit_routing_value"></a>`INVALID_AUDIT_ROUTING_VALUE` | A value does not follow its naming rule | property `dataprism.audit.output.routing.event-dataset` and .data-stream-dataset (a-z, 0-9, _ and .), .data-stream-namespace (a-z, 0-9 and _) or .data-stream-type (logs only), each at most 100 characters | `dataprism.audit.output.routing.data-stream-type: logs` |
| <a id="audit_json_requires_segmented_sink"></a>`AUDIT_JSON_REQUIRES_SEGMENTED_SINK` | `json-directory` without `hash-chained` and `directory` | property `dataprism.audit.sink`: hash-chained and `dataprism.audit.directory`, which `dataprism.audit.output.json-directory` needs, in place of `dataprism.audit.file-path` and with `dataprism.audit.checkpoint.file-path` outside it | `dataprism.audit: {sink: hash-chained, directory: /var/log/dataprism/audit, checkpoint: {file-path: /var/lib/dataprism-checkpoints/checkpoints.log}} # and remove dataprism.audit.file-path` |
| <a id="audit_json_directory_same_as_audit"></a>`AUDIT_JSON_DIRECTORY_SAME_AS_AUDIT` | It is the audit directory, or one is inside the other | property `dataprism.audit.output.json-directory` and `dataprism.audit.directory`: two directories, neither inside the other | `dataprism.audit.output.json-directory: /var/log/dataprism-audit-json # outside dataprism.audit.directory` |
| <a id="audit_json_directory_unusable"></a>`AUDIT_JSON_DIRECTORY_UNUSABLE` | The directory cannot be opened for writing | property `dataprism.audit.output.json-directory`: a directory the server user may create and write to | `dataprism.audit.output.json-directory: /var/log/dataprism/audit-json` |
| <a id="audit_json_projection_missing"></a>`AUDIT_JSON_PROJECTION_MISSING` | `json-directory` is set and the projection is not registered. See [Migrating from 0.5.x to 0.6.0](migration-0.6.md) | bean the framework's JSON audit projection, which your bean of the same name replaced | `remove your bean named dataPrismJsonAuditProjection` |
| <a id="audit_json_projection_without_built_in_sink"></a>`AUDIT_JSON_PROJECTION_WITHOUT_BUILT_IN_SINK` | An application sink replaces the built-in one, so nothing would write the directory. See [Migrating from 0.5.x to 0.6.0](migration-0.6.md) | bean your AuditSink, or `dataprism.audit.output.json-directory` | `remove your AuditSink bean` |
| <a id="audit_hmac_requires_hash_chained"></a>`AUDIT_HMAC_REQUIRES_HASH_CHAINED` | An audit key with another sink | property `dataprism.audit.sink`, with `dataprism.audit.hmac-key` or `dataprism.audit.retired-hmac-keys` | `dataprism.audit.sink: hash-chained` |
| <a id="audit_retired_keys_require_hmac_key"></a>`AUDIT_RETIRED_KEYS_REQUIRE_HMAC_KEY` | Retired keys with no current key | property `dataprism.audit.hmac-key.key-id`, which is no id under `dataprism.audit.retired-hmac-keys`, and `dataprism.audit.hmac-key.environment-variable` or .provider-reference | `dataprism.audit.hmac-key: {key-id: audit2, environment-variable: DATAPRISM_AUDIT_KEY} # an id no retired key has` |
| <a id="missing_audit_hmac_key_reference"></a>`MISSING_AUDIT_HMAC_KEY_REFERENCE` | No key id, or not exactly one source | property `dataprism.audit.hmac-key.key-id`, and exactly one of .environment-variable and .provider-reference, there and in every `dataprism.audit.retired-hmac-keys.<key-id>` | `dataprism.audit.hmac-key: {key-id: audit2, environment-variable: DATAPRISM_AUDIT_KEY} # and no provider-reference beside it` |
| <a id="duplicate_audit_key_id"></a>`DUPLICATE_AUDIT_KEY_ID` | A retired id equals the current one | property `dataprism.audit.hmac-key.key-id`, which must be no id under `dataprism.audit.retired-hmac-keys`. Give the new key a new id: a retired key keeps the id its records carry | `dataprism.audit.hmac-key.key-id: audit2 # an id no retired key has` |
| <a id="audit_hmac_key_unresolved"></a>`AUDIT_HMAC_KEY_UNRESOLVED` | A reference resolves to nothing | property `dataprism.audit.hmac-key` or `dataprism.audit.retired-hmac-keys.<key-id>`: the variable that environment-variable names must be set for the server process; a provider-reference needs an HmacKeyReferenceResolver bean that reads it | `dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # and set that variable` |
| <a id="audit_hmac_key_too_short"></a>`AUDIT_HMAC_KEY_TOO_SHORT` | A key is shorter than 32 bytes | property the key named under `dataprism.audit.hmac-key` or `dataprism.audit.retired-hmac-keys.<key-id>` | `dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # holding at least 32 random bytes` |
| <a id="audit_key_reuses_pseudonymisation_key"></a>`AUDIT_KEY_REUSES_PSEUDONYMISATION_KEY` | The same reference or the same bytes as `dataprism.privacy.hmac-key` | property `dataprism.audit.hmac-key` or `dataprism.audit.retired-hmac-keys.<key-id>`: neither the reference nor the key of `dataprism.privacy.hmac-key` | `dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # a key of its own` |
| <a id="missing_metrics_sink"></a>`MISSING_METRICS_SINK` | No sink is named and Micrometer is not on the classpath (the starter brings it) | property `dataprism.metrics.sink` | `dataprism.metrics.sink: micrometer` |
| <a id="unknown_metrics_sink"></a>`UNKNOWN_METRICS_SINK` | The sink is not `micrometer` | property `dataprism.metrics.sink` | `dataprism.metrics.sink: micrometer` |
| <a id="invalid_metrics_reference"></a>`INVALID_METRICS_REFERENCE` | The key is set at all | property `dataprism.metrics.registry-reference`: refused if set, Data Prism does not read it | `remove dataprism.metrics.registry-reference` |
| <a id="missing_metrics_binding"></a>`MISSING_METRICS_BINDING` | Nothing can record metrics | bean MeterRegistry, or PrivacyMetrics | `add spring-boot-starter-actuator, or declare a PrivacyMetrics bean` |

### Clustering

| Code | When | Set | Example |
|---|---|---|---|
| <a id="unsupported_hazelcast_topology"></a>`UNSUPPORTED_HAZELCAST_TOPOLOGY` | Neither `embedded` nor `single-node` | property `dataprism.hazelcast.topology`: embedded for several replicas, or single-node for exactly one. single-node on several replicas keeps read budgets, pauses and approvals per replica, and nothing refuses that | `dataprism.hazelcast.topology: embedded # for exactly one replica, single-node` |
| <a id="missing_shared_budget"></a>`MISSING_SHARED_BUDGET` | `embedded` without the module on the classpath | dependency `data-prism-hazelcast` | `io.github.aindriub:data-prism-hazelcast` |
| <a id="missing_cluster_name"></a>`MISSING_CLUSTER_NAME` | No name | property `dataprism.hazelcast.cluster-name` | `dataprism.hazelcast.cluster-name: dataprism-prod` |
| <a id="reserved_cluster_name"></a>`RESERVED_CLUSTER_NAME` | The name is Hazelcast's default, `dev` | property `dataprism.hazelcast.cluster-name` | `dataprism.hazelcast.cluster-name: dataprism-prod` |
| <a id="missing_cluster_join"></a>`MISSING_CLUSTER_JOIN` | No join mode | property `dataprism.hazelcast.join.mode`: tcp-ip or kubernetes for several replicas, or none for exactly one member. none on several replicas keeps read budgets, pauses and approvals per replica, and nothing refuses that | `dataprism.hazelcast.join.mode: none # one member only; several replicas need tcp-ip or kubernetes` |
| <a id="unsupported_cluster_join"></a>`UNSUPPORTED_CLUSTER_JOIN` | The mode is not `tcp-ip`, `kubernetes` or `none` | property `dataprism.hazelcast.join.mode`: tcp-ip or kubernetes for several replicas, or none for exactly one member. none on several replicas keeps read budgets, pauses and approvals per replica, and nothing refuses that | `dataprism.hazelcast.join.mode: none # one member only; several replicas need tcp-ip or kubernetes` |
| <a id="invalid_cluster_members"></a>`INVALID_CLUSTER_MEMBERS` | Empty for `tcp-ip`; an entry that is blank, has no host or a port outside 1 to 65535; or set with another join mode | property `dataprism.hazelcast.join.members`, used only with `dataprism.hazelcast.join.mode`: tcp-ip. It must name every member, this one included: unless `dataprism.hazelcast.approval-minimum-members` is set, approvals take their majority from it, so with a member left out both sides of a split cluster can use the same approval. With any other mode, remove it | `dataprism.hazelcast.join.members: 10.0.0.1:5701, 10.0.0.2:5701, 10.0.0.3:5701 # list every member; with another mode, remove the setting` |
| <a id="invalid_kubernetes_join"></a>`INVALID_KUBERNETES_JOIN` | The namespace is missing, both or neither of the two are set, or the keys are set with another join mode | property `dataprism.hazelcast.join.kubernetes.namespace` with exactly one of .service-name and .service-dns, used only with `dataprism.hazelcast.join.mode`: kubernetes. With any other mode, remove them | `dataprism.hazelcast.join.kubernetes: {namespace: dataprism, service-name: data-prism} # for join.mode kubernetes, without service-dns; with another mode, remove these keys` |
| <a id="missing_member_interface"></a>`MISSING_MEMBER_INTERFACE` | A member that is reachable beyond its host names no interface | property `dataprism.hazelcast.member.interface` | `dataprism.hazelcast.member.interface: 10.0.0.*` |
| <a id="invalid_cluster_interface"></a>`INVALID_CLUSTER_INTERFACE` | Not an IPv4 literal or wildcard pattern, set with join mode `none`, or overridden so that the member listens elsewhere | property `dataprism.hazelcast.member.interface`, an IPv4 literal or wildcard pattern; with `dataprism.hazelcast.join.mode`: none, remove it. Also remove any hazelcast.socket bind-any or local address system property | `dataprism.hazelcast.member.interface: 10.0.0.* # with join.mode none, remove the setting instead` |
| <a id="unbounded_member_interface"></a>`UNBOUNDED_MEMBER_INTERFACE` | The pattern matches every address | property `dataprism.hazelcast.member.interface` | `dataprism.hazelcast.member.interface: 10.0.0.*` |
| <a id="invalid_cluster_port"></a>`INVALID_CLUSTER_PORT` | [Set but empty](#empty-settings); or outside 1 to 65535, or, with join mode `kubernetes`, overridden so that discovery looks on another port | property `dataprism.hazelcast.member.port`, 1 to 65535 and the same on every member. With `dataprism.hazelcast.join.mode`: kubernetes, also remove any other port that Hazelcast's discovery reads first: the system property `hazelcast.kubernetes.service-port`, or an environment variable of that name or named `HAZELCAST_KUBERNETES_SERVICE_PORT`. Kubernetes sets the last one itself when the namespace has a Service named hazelcast-kubernetes: rename that Service, or set `enableServiceLinks: false` in the pod spec | `dataprism.hazelcast.member.port: 5701 # if the port is already right, remove the override instead` |
| <a id="cluster_port_shared"></a>`CLUSTER_PORT_SHARED` | It equals `server.port`, `management.server.port` or `dataprism.operator.port` | property `dataprism.hazelcast.member.port`, 5701 by default: it must differ from server.port, management.server.port and `dataprism.operator.port`. Use the new port on every member and in `dataprism.hazelcast.join.members`. Or change the other port instead: if the member port moves, move the firewall or NetworkPolicy rule that isolates it too, because `dataprism.hazelcast.trusted-network` then speaks for the new port | `dataprism.hazelcast.member.port: 5702 # a port no other setting uses` |
| <a id="missing_trusted_network"></a>`MISSING_TRUSTED_NETWORK` | A member reachable beyond its host, without your assertion that only members can reach the port. See [Running multiple instances](multiple-instances.md#refusals) | property `dataprism.hazelcast.trusted-network`. true asserts that only Data Prism members can reach the member port (`dataprism.hazelcast.member.port`, 5701 by default), which the server cannot check: approvals and counters on that port are unsealed, so anyone else who can reach it can read and forge them. Restrict the port first; see docs/multiple-instances.md for Kubernetes | `dataprism.hazelcast.trusted-network: true # only if nothing but Data Prism members can reach the member port` |
| <a id="invalid_trusted_range"></a>`INVALID_TRUSTED_RANGE` | Not an IPv4 CIDR block inside the private blocks, or of `/24` or longer | property `dataprism.hazelcast.member.trusted-ranges`: IPv4 CIDR blocks for a `dataprism.hazelcast.member.interface` outside 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16 and 127.0.0.0/8. Each must be /24 or longer and cover the interface, and lets the unsealed member port listen on public addresses. For a private interface, remove the setting | `dataprism.hazelcast.member.trusted-ranges: 203.0.113.0/24 # for the interface 203.0.113.*; with a private one, remove the setting` |
| <a id="public_member_interface"></a>`PUBLIC_MEMBER_INTERFACE` | The member reaches beyond the private and trusted blocks | property `dataprism.hazelcast.member.interface`, in 10.0.0.0/8, 172.16.0.0/12 or 192.168.0.0/16. Also remove any hazelcast.local address or hazelcast.socket bind-any system property. To stay on a public address takes `dataprism.hazelcast.member.trusted-ranges` and `dataprism.hazelcast.trusted-network`: true, which asserts that only Data Prism members can reach the member port: approvals and counters on it are unsealed, so anyone else who can reach it can read and forge them | `dataprism.hazelcast.member.interface: 10.0.0.*` |
| <a id="cluster_settings_ignored"></a>`CLUSTER_SETTINGS_IGNORED` | Cluster settings or a cluster bean with `single-node`; cluster, join, member or security settings beside your own `PrivacyCluster`; or trusted-network settings with join mode `none` | property `dataprism.hazelcast.topology`: embedded, which cluster settings and a PrivacyCluster bean need; for exactly one replica, remove them instead. With `dataprism.hazelcast.join.mode`: none, remove `dataprism.hazelcast.trusted-network` and `dataprism.hazelcast.member.trusted-ranges`. Beside your own PrivacyCluster bean, remove the cluster-name, join, member, security, trusted-network, approval-minimum-members and approval-sweep-interval settings | `dataprism.hazelcast.topology: embedded # already embedded: remove the settings that have no effect` |
| <a id="missing_cluster_key"></a>`MISSING_CLUSTER_KEY` | A joining member lacks a key id or a source, for a current, `next` or `previous` key; or a member with no key is reachable beyond its host | property `dataprism.hazelcast.security.cluster-key` (also .next and .previous when used) and `dataprism.hazelcast.security.name-key`: each a key-id with exactly one of environment-variable and provider-reference | `dataprism.hazelcast.security: {cluster-key: {key-id: cluster1, environment-variable: DATAPRISM_CLUSTER_KEY}, name-key: {key-id: name1, environment-variable: DATAPRISM_NAME_KEY}}` |
| <a id="cluster_key_unresolved"></a>`CLUSTER_KEY_UNRESOLVED` | A key id is blank or has a dot, or a reference resolves to nothing | property `dataprism.hazelcast.security.cluster-key` (also .next and .previous): a key-id with no dot, and a key that resolves: the variable that environment-variable names must be set for the server process | `dataprism.hazelcast.security.cluster-key: {key-id: cluster1, environment-variable: DATAPRISM_CLUSTER_KEY} # and set that variable` |
| <a id="cluster_key_weak"></a>`CLUSTER_KEY_WEAK` | A key is shorter than 32 bytes | property the key named under `dataprism.hazelcast.security.cluster-key` (also .next and .previous) | `dataprism.hazelcast.security.cluster-key.environment-variable: DATAPRISM_CLUSTER_KEY # holding at least 32 random bytes` |
| <a id="cluster_key_shared"></a>`CLUSTER_KEY_SHARED` | It has the id or material of the pseudonymisation key, an audit key or a link key | property `dataprism.hazelcast.security.cluster-key` (also .next and .previous): neither the id nor the key of `dataprism.privacy.hmac-key`, `dataprism.audit.hmac-key`, `dataprism.audit.retired-hmac-keys` or `dataprism.links.keys` | `dataprism.hazelcast.security.cluster-key: {key-id: cluster2, environment-variable: DATAPRISM_CLUSTER_KEY} # a key of its own` |
| <a id="name_key_unresolved"></a>`NAME_KEY_UNRESOLVED` | The key id is blank or has a dot, or the reference resolves to nothing | property `dataprism.hazelcast.security.name-key`: a key-id with no dot, and a key that resolves: the variable that environment-variable names must be set for the server process | `dataprism.hazelcast.security.name-key: {key-id: name1, environment-variable: DATAPRISM_NAME_KEY} # and set that variable` |
| <a id="name_key_weak"></a>`NAME_KEY_WEAK` | The key is shorter than 32 bytes | property the key named under `dataprism.hazelcast.security.name-key` | `dataprism.hazelcast.security.name-key.environment-variable: DATAPRISM_NAME_KEY # holding at least 32 random bytes` |
| <a id="name_key_shared"></a>`NAME_KEY_SHARED` | It has the id or material of the pseudonymisation, a cluster, an audit or a link key | property `dataprism.hazelcast.security.name-key`: neither the id nor the key of `dataprism.hazelcast.security.cluster-key`, `dataprism.privacy.hmac-key`, `dataprism.audit.hmac-key`, `dataprism.audit.retired-hmac-keys` or `dataprism.links.keys` | `dataprism.hazelcast.security.name-key: {key-id: name2, environment-variable: DATAPRISM_NAME_KEY} # a key of its own` |
| <a id="duplicate_cluster_key_id"></a>`DUPLICATE_CLUSTER_KEY_ID` | Two of them share a key id | property `dataprism.hazelcast.security.cluster-key`, .cluster-key.next, .cluster-key.previous and `dataprism.hazelcast.security.name-key`: each a different key-id. Rename the key you added last: one in use keeps its id on every member | `dataprism.hazelcast.security.name-key.key-id: name1 # or, if .next is the new one, its key-id` |
| <a id="cluster_key_mismatch"></a>`CLUSTER_KEY_MISMATCH` | No key of this member opens the cluster's state | cluster action give this member the running cluster's own key id and key as `dataprism.hazelcast.security.cluster-key` itself. To change the key instead is a full restart of every member, not a rolling one, and the cluster's state is lost | `dataprism.hazelcast.security.cluster-key: {key-id: cluster1, environment-variable: DATAPRISM_CLUSTER_KEY} # the running cluster's own id and key` |
| <a id="cluster_settings_mismatch"></a>`CLUSTER_SETTINGS_MISMATCH` | Two wrappers of one instance differ | source code every PrivacyCluster your application wraps over one Hazelcast instance | `wrap one instance with the same pause lease, clock skew tolerance and cluster keys` |
| <a id="unsealed_cluster_state"></a>`UNSEALED_CLUSTER_STATE` | The cluster holds state written before 0.8 | cluster action stop every 0.7 member, then start the 0.8 members. Read counts, pauses and pending approvals are lost: set again every pause you still need | `a full restart of every member` |
| <a id="legacy_oversight_state"></a>`LEGACY_OVERSIGHT_STATE` | A scope pause written by 0.7.x is still held. See [Migrating from 0.7.x to 0.8.0](migration-0.8.md#breaking-a-hazelcast-cluster-needs-a-full-restart-from-07) | cluster action restart every member of the cluster, which clears its state. That lifts every pause: set again those you still need | `a full restart of every member; a rolling upgrade is not supported` |
| <a id="invalid_hazelcast_ttl"></a>`INVALID_HAZELCAST_TTL` | The key is set at all, [empty](#empty-settings) included | property `dataprism.hazelcast.identity-cache-ttl`: refused if set, Data Prism does not read it | `remove dataprism.hazelcast.identity-cache-ttl` |
| <a id="invalid_lock_timeout"></a>`INVALID_LOCK_TIMEOUT` | [Set but empty](#empty-settings); or outside `PT100MS` to `PT30S` | property `dataprism.hazelcast.lock-timeout` | `dataprism.hazelcast.lock-timeout: PT5S` |
| <a id="invalid_approval_sweep_interval"></a>`INVALID_APPROVAL_SWEEP_INTERVAL` | [Set but empty](#empty-settings); or outside `PT1S` to `P1D` | property `dataprism.hazelcast.approval-sweep-interval` | `dataprism.hazelcast.approval-sweep-interval: PT1M` |
| <a id="missing_approval_quorum"></a>`MISSING_APPROVAL_QUORUM` | Approvals are in use and the member count is not known: `kubernetes`, or a hostname member | property `dataprism.hazelcast.approval-minimum-members`: more than half of the members, which the server cannot count here; with fewer, both sides of a split cluster can use the same approval | `dataprism.hazelcast.approval-minimum-members: 2 # for three members` |
| <a id="invalid_approval_quorum"></a>`INVALID_APPROVAL_QUORUM` | [Set but empty](#empty-settings); or below 1, set with join mode `none`, above the number of listed members, or a member entry that cannot be counted while approvals are in use | property `dataprism.hazelcast.approval-minimum-members`: more than half of the distinct `dataprism.hazelcast.join.members` and never above their number; with fewer, both sides of a split cluster can use the same approval. join.members must name every member, this one included: add any missing one before this number is lowered. With `dataprism.hazelcast.join.mode`: none, remove it. While approvals are in use each join.members entry must be countable: no wildcard, a range in the last octet only, a valid port | `dataprism.hazelcast.approval-minimum-members: 2 # a majority of the members, never more than their number; with join.mode none, remove the setting` |
| <a id="unsafe_hazelcast_persistence"></a>`UNSAFE_HAZELCAST_PERSISTENCE` | Persistence or a MapStore is switched on | property `dataprism.hazelcast.persistence-enabled` and `dataprism.hazelcast.map-store-enabled` | `dataprism.hazelcast: {persistence-enabled: false, map-store-enabled: false}` |
| <a id="hazelcast_tls_unsupported"></a>`HAZELCAST_TLS_UNSUPPORTED` | Member TLS is not available in the open-source edition; isolate the cluster network | property `dataprism.hazelcast.tls-key-reference` and `dataprism.hazelcast.tls-trust-reference`, or SSL and security on your Hazelcast Config: remove them. Traffic between members then has no TLS, so put them on an isolated network | `remove dataprism.hazelcast.tls-key-reference and dataprism.hazelcast.tls-trust-reference` |
| <a id="unsafe_hazelcast_discovery"></a>`UNSAFE_HAZELCAST_DISCOVERY` | A discovery setting that is not accepted. Only an application's own instance raises it | source code the Hazelcast Config of the instance your application supplies | `disable auto-detection, multicast and the advanced network config` |
| <a id="unsafe_hazelcast_serialization"></a>`UNSAFE_HAZELCAST_SERIALIZATION` | The serialization filter allows too much or is missing, or one of those settings is unsafe | source code the Hazelcast Config of the instance your application supplies, which needs the java-serialization-filter of PrivacyCluster.requiredSerializationFilter(). With PrivacyCluster.using, the filter may also name classes of your own, but no further prefix or package | `config.getSerializationConfig().setJavaSerializationFilterConfig(PrivacyCluster.requiredSerializationFilter()); disable Jet, user code deployment, memcache, phone-home and every REST group but HEALTH_CHECK; no global serializer override; a non-empty Management Center trusted-interfaces list` |

### Oversight, re-identification and the operator surface

| Code | When | Set | Example |
|---|---|---|---|
| <a id="unknown_oversight_tool"></a>`UNKNOWN_OVERSIGHT_TOOL` | A tool name other than `get_entity_context`, `get_entity_contexts`, `compare_entity_sources`, `follow`, `follow_bulk`, `list_sources`, `describe_source` and `describe_entity_model` | property `dataprism.oversight.approval-required-tools`, with only get_entity_context, get_entity_contexts, compare_entity_sources, follow, follow_bulk, list_sources, describe_source or describe_entity_model. Correct the wrong name and keep the others: a tool left out runs without approval | `dataprism.oversight.approval-required-tools: get_entity_context # your own list, corrected` |
| <a id="invalid_oversight_limit"></a>`INVALID_OVERSIGHT_LIMIT` | [Set but empty](#empty-settings); or a value is zero or negative | property `dataprism.oversight.approval-ttl`, `dataprism.oversight.caller-rate-limit`, `dataprism.oversight.max-pending-per-requester`, `dataprism.reidentification.approval-ttl` or `dataprism.reidentification.max-pending-per-requester`: each must be positive | `dataprism.oversight.approval-ttl: PT15M` |
| <a id="oversight_requires_operator_surface"></a>`OVERSIGHT_REQUIRES_OPERATOR_SURFACE` | Approval-required tools or a caller rate limit without the operator surface | property `dataprism.operator.enabled` | `dataprism.operator.enabled: true` |
| <a id="missing_operator_security"></a>`MISSING_OPERATOR_SECURITY` | The surface is enabled without all three, or the port is outside 1 to 65535 | property `dataprism.operator.port`, `dataprism.operator.required-audience` and `dataprism.operator.required-scope` | `dataprism.operator: {port: 9443, required-audience: data-prism-operator, required-scope: operator}` |
| <a id="operator_audience_shared"></a>`OPERATOR_AUDIENCE_SHARED` | It is also an audience of the MCP tokens | property `dataprism.operator.required-audience` and `spring.security.oauth2.resourceserver.jwt.audiences`: the first must not be in the second, or one token opens both surfaces | `dataprism.operator.required-audience: data-prism-operator # and not listed in spring.security.oauth2.resourceserver.jwt.audiences` |
| <a id="operator_port_shared"></a>`OPERATOR_PORT_SHARED` | It equals `server.port` or `management.server.port` | property `dataprism.operator.port`: it must differ from server.port and management.server.port | `dataprism.operator.port: 9444 # a port no other setting uses` |
| <a id="invalid_operator_address"></a>`INVALID_OPERATOR_ADDRESS` | Not a usable address | property `dataprism.operator.address` | `dataprism.operator.address: 127.0.0.1` |
| <a id="reidentification_module_missing"></a>`REIDENTIFICATION_MODULE_MISSING` | Enabled without the module on the classpath | dependency `data-prism-reidentification` | `io.github.aindriub:data-prism-reidentification` |
| <a id="reidentification_index_disabled"></a>`REIDENTIFICATION_INDEX_DISABLED` | Re-identification without its index | property `dataprism.hazelcast.reidentification-enabled`, which `dataprism.reidentification.enabled` needs. It keeps in the cluster the link from a synthetic identity back to its subject | `dataprism.hazelcast.reidentification-enabled: true` |
| <a id="reidentification_requires_cluster"></a>`REIDENTIFICATION_REQUIRES_CLUSTER` | Re-identification with another topology | property `dataprism.hazelcast.topology` | `dataprism.hazelcast.topology: embedded` |
| <a id="reidentification_requires_operator_surface"></a>`REIDENTIFICATION_REQUIRES_OPERATOR_SURFACE` | Re-identification without the operator surface | property `dataprism.operator.enabled` | `dataprism.operator.enabled: true` |
| <a id="empty_reidentification_purposes"></a>`EMPTY_REIDENTIFICATION_PURPOSES` | No purpose, or a blank one | property `dataprism.reidentification.purposes` | `dataprism.reidentification.purposes: subject-access-request` |
| <a id="no_reidentification_approver"></a>`NO_REIDENTIFICATION_APPROVER` | Four-eyes and no role may approve | property `dataprism.reidentification.roles.<role>` | `dataprism.reidentification.roles.supervisor: APPROVE` |
| <a id="missing_reidentification_controls"></a>`MISSING_REIDENTIFICATION_CONTROLS` | The index is enabled without a reference to its reviewed controls | property `dataprism.hazelcast.reidentification-controls-reference`: the reference of your review of the re-identification controls. Setting it asserts that the review took place, which the server cannot check; with no review, turn off `dataprism.reidentification.enabled` and `dataprism.hazelcast.reidentification-enabled` | `dataprism.hazelcast.reidentification-controls-reference: controls-review-2026 # only for a review that took place` |

### JSON source files

| Code | When | Set | Example |
|---|---|---|---|
| <a id="json_sources_not_served"></a>`JSON_SOURCES_NOT_SERVED` | The location is set and not served: the connector is absent, or the property arrived late, for example through `@PropertySource`. Set it in `application.yaml`, a system property or an environment variable | dependency `data-prism-connectors-rest`, with `dataprism.json-sources.config-location` set where Spring Boot reads it before the context starts | `io.github.aindriub:data-prism-connectors-rest` |
| <a id="json_source_file_unreadable"></a>`JSON_SOURCE_FILE_UNREADABLE` | A file cannot be opened or read | property `dataprism.json-sources.config-location`: each location a file the server user may read, with file: before a path on disk | `dataprism.json-sources.config-location: file:/etc/dataprism/sources.yaml` |
| <a id="json_source_config_invalid"></a>`JSON_SOURCE_CONFIG_INVALID` | Not a YAML mapping (the line of a syntax error follows the location), no or empty `json-sources`, a blank name, an entry that is not a mapping, or no `model-version` or `fields` | json-sources key the structure of the file: a json-sources mapping of named entries, each with model-version and fields | `model-version: "1"` |
| <a id="duplicate_json_source"></a>`DUPLICATE_JSON_SOURCE` | One name in two files | json-sources key the entry names under json-sources, across all files | `rename one of the two entries, for example customers-archive` |
| <a id="json_source_base_url_invalid"></a>`JSON_SOURCE_BASE_URL_INVALID` | Missing, unparseable, with user info, a query or a fragment, not `http` or `https`, without a host, or plaintext where HTTPS is required, also because another file configures `tls:` | json-sources key base-url of the entry | `base-url: https://api.example.invalid` |
| <a id="json_source_base_url_mismatch"></a>`JSON_SOURCE_BASE_URL_MISMATCH` | The two differ; the JSON file is the one dialled | property `dataprism.sources.<name>.base-url` against the base-url of the same json-sources entry, which is the one dialled: make the two equal, or remove the whole `dataprism.sources.<name>` entry | `remove the whole customers entry under dataprism.sources` |
| <a id="json_source_path_invalid"></a>`JSON_SOURCE_PATH_INVALID` | Missing, without `{subject}` exactly once, or not a path under `base-url`: a scheme (also in a full URL on the host of `base-url`), a leading `//`, `{subject}` after a `#`, another variable, or no leading `/` where it would join the last segment of `base-url` | json-sources key path of the entry, which starts with `/`, names no scheme and no host, and has `{subject}` as its only variable, before any `#` | `path: /customers/{subject}` |
| <a id="json_source_timeout_invalid"></a>`JSON_SOURCE_TIMEOUT_INVALID` | Missing, not ISO-8601, zero or negative | json-sources key timeout of the entry | `timeout: PT2S` |
| <a id="json_source_subject_invalid"></a>`JSON_SOURCE_SUBJECT_INVALID` | Missing, has `[*]`, names no `identifier: true` field, or not exactly one field is so marked | json-sources key subject-json-path, which must name, with no [*], the one field marked identifier: true | `subject-json-path: $.customerId` |
| <a id="json_source_field_invalid"></a>`JSON_SOURCE_FIELD_INVALID` | Not a mapping; not exactly one of `identifier: true`, `nonSensitive` and `classifications`; `identifier: false`; a blank reason; or an empty or unknown classification, namespace or action | json-sources key one entry under fields: exactly one of identifier: true, nonSensitive with a reason, or classifications with an optional namespace and action. nonSensitive declares the value safe to expose, so classify a value you are not sure of | `classifications: PII` |
| <a id="json_source_nested_catalogue_retired"></a>`JSON_SOURCE_NESTED_CATALOGUE_RETIRED` | The retired nesting is used | json-sources key nested-catalogues and nested, to be replaced by path keys under fields | `$.address.city` |
| <a id="json_source_tls_invalid"></a>`JSON_SOURCE_TLS_INVALID` | A key is missing or a path unparseable, or two files have a `tls:` block | json-sources key the tls block, in one file only: key-store, key-store-password-env, trust-store, trust-store-password-env and store-type, all five | `store-type: PKCS12` |
| <a id="json_source_tls_unusable"></a>`JSON_SOURCE_TLS_UNUSABLE` | The key material cannot be loaded | json-sources key the tls key that the refusal names. Check that the file can be read, that the password and store-type match the store, that the store is not damaged, and that the variable that holds the password is set | `store-type: PKCS12` |
| <a id="json_path_null_key"></a>`JSON_PATH_NULL_KEY` | A path is empty | json-sources key an empty key under fields, or an empty subject-json-path | `$.name` |
| <a id="json_path_malformed"></a>`JSON_PATH_MALFORMED` | Not a path | json-sources key a key under fields, or subject-json-path | `$.address.city` |
| <a id="json_path_recursive_descent"></a>`JSON_PATH_RECURSIVE_DESCENT` | `..` is not supported | json-sources key a key under fields, or subject-json-path: write every step | `$.orders[*].sku` |
| <a id="json_path_filter"></a>`JSON_PATH_FILTER` | A filter expression | json-sources key a key under fields, or subject-json-path | `$.orders[*].sku` |
| <a id="json_path_union"></a>`JSON_PATH_UNION` | A union of names or indexes | json-sources key a key under fields, or subject-json-path: one key per field | `$.firstName` |
| <a id="json_path_index"></a>`JSON_PATH_INDEX` | An array index | json-sources key a key under fields, or subject-json-path: use `[*]` | `$.orders[*].sku` |
| <a id="json_path_slice"></a>`JSON_PATH_SLICE` | An array slice | json-sources key a key under fields, or subject-json-path: use `[*]` | `$.orders[*].sku` |
| <a id="json_path_unsupported"></a>`JSON_PATH_UNSUPPORTED` | A function call | json-sources key a key under fields, or subject-json-path | `$.orders[*].sku` |
| <a id="json_path_duplicate"></a>`JSON_PATH_DUPLICATE` | Such as `name` and `$.name` | json-sources key two keys under fields that are the same path: keep one | `$.name` |
| <a id="json_path_leaf_crossed"></a>`JSON_PATH_LEAF_CROSSED` | One path is a leaf and another goes through it | json-sources key two keys under fields where one goes through the other: declare the leaves only | `$.address.city` |
| <a id="json_path_not_a_field"></a>`JSON_PATH_NOT_A_FIELD` | The first step is not a name | json-sources key a key under fields: start it with a name | `$.orders[*].sku` |
| <a id="json_path_object_in_nested_array"></a>`JSON_PATH_OBJECT_IN_NESTED_ARRAY` | Only arrays of arrays of scalars are supported | json-sources key a key under fields that reaches an object inside an array of arrays | `$.matrix[*][*]` |
| <a id="json_path_mixed_array_shape"></a>`JSON_PATH_MIXED_ARRAY_SHAPE` | One position holds both | json-sources key the keys under fields at one position: all objects or all scalars | `$.tags[*]` |
| <a id="json_path_too_many_objects"></a>`JSON_PATH_TOO_MANY_OBJECTS` | Over the connector's bound | json-sources key the number of distinct objects under fields | `at most 64 object positions; model a larger response Java-first` |
| <a id="json_path_too_deep"></a>`JSON_PATH_TOO_DEEP` | Names and `[*]` each count as a step | json-sources key a key under fields with too many steps: at most 15 after $ | `$.orders[*].sku` |
| <a id="json_path_reserved_key"></a>`JSON_PATH_RESERVED_KEY` | A top-level key equal to the reserved hoisted-subject name | json-sources key a key under fields that the connector reserves | `rename the field, for example to $.subjectReference` |
| <a id="json_path_chainable_wildcard"></a>`JSON_PATH_CHAINABLE_WILDCARD` | A chainable path has `[*]` | json-sources key the chainable identifier field, which must not sit in an array | `$.account.ref` |
| <a id="unknown_config_key"></a>`UNKNOWN_CONFIG_KEY` | A key the file does not define | json-sources key a key that is not one of these. Root: json-sources, tls. Source entry: base-url, path, timeout, model-version, subject-json-path, fields, description, correlation-header. description: entity-types, alias-description, real-description, input-keys, cost, freshness, namespace-types. tls: key-store, key-store-password-env, trust-store, trust-store-password-env, store-type. Field entry: identifier with chainable and keyNamespace, or nonSensitive, or classifications with namespace and action | `rename a misspelt key to a listed one, such as tsl to tls` |
| <a id="duplicate_config_key"></a>`DUPLICATE_CONFIG_KEY` | A duplicate key | json-sources key the mapping that writes one key twice | `timeout: PT2S # keep one of the two` |
| <a id="trailing_config_content"></a>`TRAILING_CONFIG_CONTENT` | Content after the first document | json-sources key the end of the file: one YAML document only | `remove the second --- document and everything after the first` |
| <a id="non_string_config_scalar"></a>`NON_STRING_CONFIG_SCALAR` | A number, boolean, empty value or collection where text is expected | json-sources key the value that the refusal names: quote it | `model-version: "1"` |
| <a id="invalid_config_boolean"></a>`INVALID_CONFIG_BOOLEAN` | Not exactly `true` or `false` | json-sources key the value that the refusal names | `identifier: true` |
| <a id="unsupported_config_yaml"></a>`UNSUPPORTED_CONFIG_YAML` | Only plain YAML is accepted | json-sources key the alias, anchor or tag in the file: write the value out | `timeout: PT2S` |
| <a id="invalid_config_shape"></a>`INVALID_CONFIG_SHAPE` | A mapping or a list is written as something else, or a `dataprism` [section or tool list is empty](#empty-sections), or a [list entry is not read](#dropped-list-entries) | configuration key that the refusal names. In a json-sources file, tls, description and namespace-types are mappings, entity-types and input-keys are lists. A dataprism section that is set but empty above other settings or that cannot be empty, or an empty list of tools that another value names: remove the empty value, or write the values under it. A list entry in an environment variable that is not read: number the entries from 0 without a gap, or write the list as one value. Where two spellings of it differ, keep one spelling | `# remove a key that has nothing after it, or write its entries under it` |
| <a id="null_like_config_scalar"></a>`NULL_LIKE_CONFIG_SCALAR` | The text `~`, `null`, `Null` or `NULL` | json-sources key the value that the refusal names | `model-version: "1"` |
| <a id="leading_zero_config_number"></a>`LEADING_ZERO_CONFIG_NUMBER` | A number written with a leading zero; no `json-sources:` file raises it | source code a number in a vocabulary or privacy profile YAML your application loads | `version: 1` |

## The Compose quickstart's evaluation issuer

`data-prism-quickstart-issuer` (see `docs/quickstart.md`) is a fixture-only
evaluation JWT issuer, published as
`ghcr.io/aindriub/data-prism-quickstart-issuer`. It mints tokens for one
synthetic issuer/audience pair only, and is never a general-purpose identity
provider. Pointing a deployment's `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` at
it — its public signing key is served at `/jwks`, not
`/.well-known/jwks.json` — is only ever useful for local evaluation: doing so
still does not permit an unauthenticated call, since every request must carry
a token this issuer minted, signature-verified against that JWKS location
like any other. It does not, and cannot, substitute for
`dataprism.transport.fixture-development=true`, which the standalone server
refuses unconditionally regardless of which issuer a deployment trusts —
authenticating against this evaluation issuer is a real, if fixture-scoped,
authenticated HTTP deployment, never the stdio fixture-development path.

## Ownership boundary

| Concern | Configuration may provide | Application/distribution code must provide |
|---|---|---|
| Inbound security | Issuer, audience, trusted claim names, role-to-capability policy | JWT-to-`AuthenticatedCaller` integration and HTTP resource-server wiring |
| Privacy pipeline | Selected profile, neutral locale, scope lifetime, key reference | Reviewed profile implementation, key-provider integration, and the single scrubbed mapper |
| Sources | Named adapter selection, base URL, timeout, mTLS/credential references (read only by your own adapter) | `DataSourceAdapter`, annotated model types, endpoint paths and response conversion. `IdentityResolver` too, when two or more sources are served; with exactly one source the defaulted pass-through (`PassThroughIdentityResolver`) applies unless a bean is supplied |
| Operations | Audit/metric sink selection and references; embedded Hazelcast settings | Approved sink/registry/provider implementations and lifecycle wiring |

Neither configuration nor application code may make a concrete connector a
dependency of `mcp` or `orchestration`. Those modules see only the core SPI;
the configuration core is the wiring leaf that supplies implementations.
