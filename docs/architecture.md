# Architecture

The shape of the system: what the pieces are, what talks to what, and where the
boundaries are. `explorer` and `architect` read this before inferring structure
from the filesystem, so keeping it honest saves every session a search.

Modules marked **planned** in the table below do not exist on disk yet; they are
the target shape agreed in `design-review.md`. Everything else is built and
tested. Move a row out of *planned* when its module lands, and keep this file
honest — an architecture document that describes something other than the code
costs more than having none.

## What the system does

An MCP client asks for context about an entity. Data Prism authenticates the
caller, resolves a privacy scope from the authenticated session, fans out to the
enterprise APIs that hold that entity, normalises what comes back, correlates it,
replaces sensitive values with deterministic pseudonyms, checks the result for
leaks, audits the whole thing, and only then answers.

Two things stay separate throughout, and confusing them is the most likely way to
get this wrong:

- **Identity is made consistent.** The same subject gets the same pseudonym in
  every source, within one scope.
- **Data is not.** If three systems disagree about a name, the answer says so.
  The platform never makes the data look cleaner than it is.

## Components

Modules, in dependency order. Arrows point at what a module is allowed to depend
on; anything not listed is forbidden and is enforced by ArchUnit rather than by
review.

| Module | Depends on | Owns |
|---|---|---|
| `annotations` | — | `@InternalIdentifier`, `@SubjectIdentifier`, `@SensitiveData`, `@NonSensitive`, `@SensitiveObject`, `@LlmExposedModel`, the classification/action/namespace enums |
| `processor` | `annotations` | `LlmExposedModelProcessor`, the annotation processor that fails the build on a field of an `@LlmExposedModel` carrying neither `@SensitiveData` nor `@NonSensitive(reason=...)` (§B2) |
| `core` | `annotations` | Privacy model, `FieldMetadataResolver`, `PrivacyPolicyResolver`, canonical envelope, provenance, `InvestigationContext`, `SourceTree`, every SPI interface the other modules implement (the SPI interfaces live in `core.spi`), and the audit contract (`AuditEvent`, `AuditSink`, per-writer hash chain). The `core` root package is empty. It is split into `core.spi` (the extension-facing interfaces and request types), `core.model`, `core.engine`, `core.refusal`, `core.limits` and `core.metrics`, beside the older `core.policy`, `core.correlation` and `core.descriptor`. The `audit` package keeps the contract in its root (`AuditRecorder`, `AuditEvent`, `AuditSink`, `AuditEventListener`) and holds the writers in `audit.sink`, field mapping and JSON rendering in `audit.format`, the checkpoint writer in `audit.checkpoint`, retention in `audit.retention` and the verifier in `audit.verify` |
| `pseudonymisation` | `core` | HMAC generator, per-namespace synthetic generators, `PseudonymRenderer`, key and algorithm versioning |
| `hazelcast` | `core` | Embedded member, identity cache, re-identification index, read budget (shared only across joined members), scope purge, `FailSafeMetrics` |
| `validation` | `core` | `SensitiveDataScanner`, `LlmResponseValidator`, scope-aware pseudonym allowlist |
| `security` | `core` | `AuthenticatedCaller`, `AuthorizationService`, `PurposeValidator`, `ScopeResolver`, `PrivacySession`, `SecurityPolicy`, `ReservedArguments`, `ToolInvocation` |
| `orchestration` | `core` + the above | `ContextOrchestrator`, parallel fan-out, circuit breaker, request and cost limits, correlation and consistency findings |
| `mcp` | `orchestration`, `security` | Tool definitions, schemas, transport, `DataPrismObjectMapper` |
| `connectors-rest` | `core`, `validation`, `orchestration` | `RestDataSource`, source configuration, resilience |
| `connectors-search` *(planned)* | `core` | Elasticsearch adapter with index and field allowlists |
| `reidentification` | `core`, `hazelcast`, `security` | The controlled reverse-lookup library: authenticated, purpose-bound, audited, optional four-eyes. No transport; its HTTP surface is served by the standalone server on a separate port, in the same process. The index it reads lives in `hazelcast`, off by default |
| `spring-boot-autoconfigure` | the privacy/runtime modules | Shared `dataprism.*` binding (one top-level `*Properties` class per concern, under the root `DataPrismProperties`), validation (`spring.boot.validation`), JWT support (`spring.boot.jwt`), privacy-pipeline wiring (`DataPrismAutoConfiguration` declares no bean and imports package-private configuration classes by concern), MCP lifecycle and servlet registration |
| `spring-boot-starter` | `spring-boot-autoconfigure`, `connectors-rest` | Dependency-only embedded integration entry point. It brings `connectors-rest` so that one dependency also serves configured JSON sources (OD-277-1 (a)); the connector is inert until `dataprism.json-sources.config-location` is set |
| `server` | `spring-boot-autoconfigure` | Primary executable Streamable HTTP MCP server, JWT boundary, health endpoint, production integrations and privacy metrics |
| `integration-tests` | everything, and declares `security` directly | The reactor's cross-module integration test suite: 11 test classes exercising three stub sources with divergent representations end to end, including `PiiLogScanTest`, the sole enforcement of boundary 7 below |

Two directions matter and are easy to get backwards:

- **`mcp` and `orchestration` must not depend on `connectors-*`.** They see
  `DataSourceAdapter` from `core`; the shared auto-configuration core supplies
  implementations at runtime. The pack's §9 dependency chain contradicts its
  own §72 ArchUnit rule on this point — the rule is right.
- **No core, privacy, MCP or orchestration module depends on a wiring or
  distribution module.** `spring-boot-autoconfigure` is the wiring leaf; the
  starter and server intentionally consume that shared core rather than
  implementing separate privacy paths. Nothing else may depend on the starter
  or server except their launchers/examples.

## Repository topology

One repository, one Maven reactor. There are no sibling project repositories.

`.claude/` is untracked on purpose: it is a plain directory (verified with
`fsutil reparsepoint query .claude` — it is not a reparse point), populated by
installing an agent kit whose single clone lives outside every project it
serves and is refreshed with `git -C <kit> pull`. `~/.claude/agents` and
`~/.claude/commands`, not anything under this repository's `.claude/`, are the
symlinks into that kit, shared by every project. Tracking any of it here would
fork the harness from its upstream, and committing its `settings.json` would
hand every contributor a tool-permission allowlist they never reviewed.
`CONTRIBUTING.md` says how to install it.

`.worktrees/` is untracked and holds one checkout per running task.

`docs/pack.md` is the original specification, copied in verbatim so agents do not
have to reach outside the repository for it. It is a historical document and is
not edited. `docs/design-review.md` amends it and wins wherever the two disagree.

## How they talk

**Inbound.** Protected APIs use Streamable HTTP behind an OAuth2 resource
server. Stdio is fixture-only, single-principal development transport; it is
never a route to a protected API. The rule is a closed tool set, not an open
one: `get_entity_context` and `compare_entity_sources` exist today;
`describe_entity_model` (§B5) comes with 0.9.0, its reference section in
`tools.md` following before the release; `search_entity_data` is designed
(§B5) but not built, and none of the four is a ceiling that gets relaxed by adding a tool
nobody reviewed. Backend endpoints are never exposed one-to-one — that would
hand privacy and correlation decisions to the caller.

**Outbound.** `RestClient` over mTLS to enterprise APIs, one adapter per source,
endpoints configured server-side only. Elasticsearch through an adapter that
translates a controlled query grammar; raw DSL never reaches it.

**Deployment.** The standalone server is the primary product for protecting
existing APIs; the Spring Boot starter is the embedded integration option. Both
consume the single validated `dataprism.*` contract in
`configuration.md`. Configuration parameterises reviewed adapters but does not
infer classifications, create arbitrary JSON mappings, or let MCP callers
choose a backend. Java-first adapters and annotated models are the general
case, supported now. A configuration-driven JSON REST mode also ships today —
the separately published `connectors-rest` artefact, which the starter brings and
the standalone server opts into via `-Dloader.path`, no Java required — and its allowlisted `fields:` catalogue
covers one level of named nested sub-catalogues: a root field can declare
`nested: <name>` and point at a `nested-catalogues:` entry that is itself a
flat catalogue of scalar/classified leaves, using the root's `nonSensitive`
and classified leaf shapes — a nested catalogue carries no identifier of its
own and inherits its subject from the enclosing record. It goes no deeper
than that: a nested catalogue's own fields cannot themselves declare
`nested:` or `identifier: true`, so recursion is
refused at load time rather than left to depend on whatever the wire happens
to send. There is still no dotted path, no JSONPath and no expression
anywhere in this grammar — `subject-json-path` and every `fields:` or
`nested-catalogues:` key remain a single bare, exact-match property name — so
this mode still cannot reach a second path segment, an array index
expression, or anything outside the one object (or one level of nested
object) the response already is. See `configuration.md` and
`docs/extending.md`.

**Sideways.** An embedded Hazelcast member holding the identity cache, the read
budget, the pause, approval and rate-limit state and — only where a deployment
enables it — the re-identification index. That state is shared across members
that have joined one cluster through an explicit join mode, and is per process
otherwise. Never raw source records, never business caching. Member traffic is
not encrypted or authenticated, so isolating it is the deployer's job; see
`multiple-instances.md`. The identity cache is an
optimisation and losing it changes no answer; the read budget and the
re-identification index are not, and are treated differently for that reason.

**Concurrency.** Adapter calls run on bounded dedicated platform threads, with per-source
timeouts, circuit breakers, bulkheads and a bounded pool. An LLM in a retry loop
is the realistic overload, not an attacker.

The diagram below traces one request end to end through these components.

[![Request path from MCP client through authentication, tool authorisation and scope/purpose derivation, then the orchestrator, reviewed source adapters and enterprise APIs; response path through classification and scrubbing (pseudonymise, redact or remove), the raw-value leak check and audit, before the MCP response — no path from an adapter bypasses the privacy engine.](assets/diagrams/system-overview.svg)](assets/diagrams/system-overview.svg)

## Boundaries that must not be crossed

Violating any of these is a defect regardless of how the code reads or whether
tests pass. Each is marked with what actually enforces it — the audited state
as of 2026-09-09. Where the mark is *prose only*, nothing fails the build if
the boundary is crossed; catching a violation depends on review.

1. **No source data reaches `mcp` without passing the privacy engine.** The
   engine walks a data tree (§A4) and is not registered on any mapper. The
   invariant is that only `DataPrismObjectMapper` writes what a model sees, and
   only three designated classes build a Jackson mapper, so bypassing the engine
   means building a different mapper, which is the thing to look for in review.
   **Enforced, for building** — `ArchitectureTest
   .onlyDesignatedClassesCreateMappers` forbids any class in
   `io.github.aindriub.dataprism..` other than `DataPrismObjectMapper`,
   `SourceTree` and `RestSources` (the one YAML mapper) from constructing a mapper, calling
   a static `builder(..)`, calling `build()` on a mapper builder, or calling
   `ObjectMapper#rebuild()`. `ArchitectureTest.designatedYamlReadersDoNotWrite`
   keeps the two YAML readers, `RestSources` and `core.model.StrictYaml`, and the
   exact reader of configured JSON bodies, `ExactJsonBodies` and its converter,
   read-only: they may not call `write*` or `writer*`, create a generator, or
   construct one (a negative fixture proves it catches a parse-only class that
   starts writing). `SecurityPolicy`, `PrivacyProfiles`, `ModelDescriptors` and
   `VocabularyRegistry` parse through `StrictYaml` and build no mapper, so they
   are not on either list. Negative fixtures prove the first rule still catches a constructor,
   a builder, a `build()` on a passed-in builder and a `rebuild()`. **Enforced, for
   obtaining** (task 168) — the same rule also forbids the static shared
   accessor, `JsonMapper.shared()`. `ArchitectureTest
   .springManagedClassesDoNotInjectAMapper` forbids any data-prism class that
   depends on `org.springframework..` (taken to mean Spring-managed, annotated
   or not) from depending on any `ObjectMapper` subtype, including as a type
   argument such as `ObjectProvider<JsonMapper>`, so Spring Boot's
   auto-configured mapper cannot be injected or looked up. The rule exempts two
   classes by full name, `ExactJsonBodies` and `ExactJsonBodies$Reader` (OD-379-6):
   they read a configured body with the client's own mapper settings, set on the
   reader, and the converter refuses to write. Only Spring's own JSON converter
   gets this reader; a body that another converter read with a `double` or
   `float` in it fails its source (OD-379-7). `ArchitectureTest
   .noPublicApiExposesAnObjectMapper` forbids a public or protected member of a
   public data-prism class from exposing an `ObjectMapper`, a mapper builder, an
   `ObjectWriter` or the MCP SDK's `McpJsonMapper`. `ArchitectureTest
   .onlyDesignatedClassesConstructJsonFactories` allows only
   `DataPrismObjectMapper`, `AuditJsonRenderer`, `audit.AuditCheckpoint`,
   `JwtDecoderSupport` and `core.model.StrictYaml` (parse-only, see above) to construct a streaming JSON factory or generator.
   Beyond the rules, `DataPrismObjectMapper` and its `create()` are
   package-private, the two tool constructors take no mapper, and
   `DataPrismMcpServer` builds one mapper that the MCP server and both tools
   share (`DataPrismMcpServerTest.serverUsesTheSharedMapper`). Each rule has
   negative fixtures. **Known limit** — ArchUnit cannot see a class-literal
   `getBean(JsonMapper.class)` in a class with no Spring dependency; by the
   construction of the Spring rule no such class can obtain a context, so none
   exists. **Enforced, for calling a source** (task 360) —
   `SourceCallArchitectureTest.onlyTheFanOutCallsASource` allows only
   `SourceFanOut` and `ConfiguredJsonDataSourceAdapter`, their nested classes
   included, to call or reference `fetch` on `DataSourceAdapter` or a type
   assignable to it. It ignores accesses from compiler-written bridge methods,
   and covers the main classes of this repository, not an adopter's own code.
2. **The privacy engine operates on a data tree, not on the Java object graph.**
   Records are immutable and their constructors validate; reflective field
   mutation is not an option and `Unsafe` is not acceptable in a security
   component. **Enforced** — `ArchitectureTest
   .privacyModulesDoNotMutateObjectGraphsReflectively` forbids `Unsafe`,
   reflective field mutation (`Field#set*` and `setAccessible`), and field
   access through `VarHandle` or `MethodHandles` in the privacy modules.

   **Trust model for source adapters.** Source-adapter code, including the source
   model's classes and every object the adapter builds, is trusted deployer code
   that runs in-process with the server's rights; a hostile adapter is out of
   scope. Upstream data is untrusted, but it cannot create instances of the
   adapter's classes or attach callbacks; only adapter code can. What the engine
   guarantees: when it reads a source value it never calls a method directly on a
   value of a class the deployment supplies (record components are read from their
   fields; only JDK and Jackson classes are read through their methods: holders and
   `JsonNode`s by exact class, leaves, collections, maps and map keys by being loaded
   by the bootstrap or platform loader; dynamic proxies and hidden classes are
   refused). The helper objects such a call returns (an iterator, an entry set, a
   map entry) are used as returned, and when the adapter built the collection, map
   or node over a class of its own they are its code, which is the residual below.
   The engine reads the value once into a tree it alone holds, and the scrubbed
   output is built from that tree, so nothing the adapter's code does during the
   read can make the output differ from what was scrubbed. When reading a value
   throws, that source alone is refused (`SOURCE_VALUE_READ_FAILED`) and the other
   sources still answer. Collecting the raw values for the cross-source leak check
   never throws (except a JVM error such as `OutOfMemoryError`) and is bounded in
   depth, in node count (1,000,000 nodes per source value) and in size (67,108,864
   units per source value: bytes of binary values and characters of text, map keys
   included). That walk reads a record's classes. A record it cannot read to the
   end, one that is over a cap or throws while it is read, adds only what was read,
   and the other sources still answer. The class of a configured JSON payload does
   not say which values are sensitive, so the engine says it
   (`ScrubbingEngine.prohibitedValues`, for a record marked `EngineReadRecord`):
   what the source's catalogue classifies, and every value at a position whose
   shape differs from the declared one. A value that is sensitive in one source is
   refused in every other source of the same call. When that set cannot be
   completed, because nobody says it, the engine throws, or a configured response
   is over the node, size or depth cap, the whole call is refused. The check holds
   within one call, and for a Java-first engine of your own only where it uses the
   orchestrator's field metadata resolver: a source asked alone shows what it declares non-sensitive, two
   links of a `follow_bulk` share no values, and a source that did not answer adds
   none. A value under a key that a catalogue does not declare is not held, and
   neither are the names of properties. The residual: a callback of the adapter's own reached
   through a JDK object it built runs during the read. The known carriers are a
   `JsonNode` built over the adapter's own map or list, a `URL` with a custom
   `URLStreamHandler`, a `Calendar` with a custom `TimeZone`, `LongAccumulator` and
   `DoubleAccumulator`, sorted-set sub-views with a custom comparator,
   `Collections.unmodifiable*` and other JDK wrappers, JDK lambdas around the
   adapter's functions, and an overriding `getCause()` on an exception the
   adapter's code throws during the read, which the engine calls to look for its
   own refusal. Such a callback can stall a request or exhaust the process's memory
   (an iterator that never ends). The node cap stops a walk growing past 1,000,000
   nodes, and the size cap stops one past 67,108,864 units; either refuses with
   `SOURCE_TREE_TOO_LARGE`, that source alone for a Java-first record and the
   whole call for a configured JSON response. Neither is a memory limit: a walk can still
   exhaust a small or busy heap before reaching a cap, concurrent walks add up, the
   adapter has already built its own value, and the read copies binary arrays. A
   callback can still stall a request. It can make
   the read throw, which refuses that source, and a value it changes between reads can escape the cross-source leak
   check; it cannot release data unscrubbed. Example: a deployer's
   `ExampleOrderAdapter`, for `https://api.example.invalid`, that returns a list
   over its own iterator stays inside this residual.
3. **A response that fails validation is not returned.** There is no
   log-and-continue path. **Enforced** — `ValidationBoundaryTest
   .validationFailureIsNotReturned` injects a validator refusal and asserts a
   `PrivacyRefusedException` plus a DENY audit event rather than a response.
4. **The caller never supplies its own scope, principal, purpose or case id.**
   All four derive from the authenticated session. A tool argument claiming any
   of them is ignored and the attempt is audited. **Enforced** — `security`'s
   `ReservedArguments` strips the named keys before a tool call is built, and
   `EndToEndTest` asserts content-equal behaviour between a plain call and one
   carrying the four rejected argument names, plus a single audited refusal.
5. **Re-identification is never an MCP tool.** Separate port, separate
   authorisation scope, mandatory purpose, mandatory audit; the operator surface
   is a second connector in the same process, not a separate application.
   **Enforced** — `ArchitectureTest.noToolSideClassDependsOnReidentification`
   fails the build if `mcp`, `orchestration` or `connectors` depend on the
   `reidentification` module, `ArchitectureTest.onlyReidentificationCallsSubjectFor`
   (with its method-reference check `subjectForRuleCatchesMethodReferences`)
   fails it if any class outside that module calls `ScopeIdentityIndex.subjectFor`,
   and the operator-port tests in `data-prism-server`'s `OperatorSurfaceTest`
   assert that `/operator/**` is served on the operator port only
   (`operatorPathsAreServedOnTheOperatorPortOnly`), that `/mcp` and `/health`
   are not served there (`theMcpEndpointAndHealthAreNotServedOnTheOperatorPort`),
   that an MCP token is refused on the operator port and the reverse
   (`theOperatorPortRefusesAnyTokenWithoutTheOperatorAudienceAndScope`,
   `anOperatorTokenIsNotAcceptedOnTheMcpEndpoint`), and that the tool list
   contains no operator tool (`theOperatorSurfaceIsNotAnMcpTool`).
6. **Hazelcast never holds raw sensitive values** — pseudonyms and subject ids
   only. Subject ids appear in the keys of three maps, and member traffic is
   unencrypted, so the member port must stay on an isolated network. The identity cache never decides a value: every path through it returns
   what the generator would have returned, including the path where the cluster
   is gone. **Enforced** — `HazelcastStoredValueBoundaryTest` drives identity
   caching with re-identification and a read budget, inventories every live map,
   recomputes allowed state from decomposed keys, and rejects both unknown maps
   and the distinctive raw-value fixture in every key and value.
7. **No sensitive value in a log line, metric label, trace attribute, exception
   message or audit record.** Search parameters are fingerprinted with an HMAC
   under the scope key, not hashed. **Partially enforced** — the log half is
   covered by `PiiLogScanTest`, which scans captured log output for stub
   fixture identifying values, and the durable audit file half by
   `AuditFilePiiScanTest` (task 65), which scans `FileAuditSink`'s own output
   the same way. Metric labels and trace attributes are still not scanned by
   any test.
8. **The core carries no business domain.** No `Customer`, `Taxpayer`,
   `Employee` or `Account` type outside the `io.github.aindriub.dataprism.example`
   package (hosted in `data-prism-integration-tests`; task 49 renamed the
   module but deliberately left this package name unchanged).
   **Partially enforced** — `ArchitectureTest.coreDoesNotDependOnOuterLayers`
   checks the dependency direction (`core`, and the `audit` and `oversight`
   packages that live in `data-prism-core` beside it, cannot depend on `mcp`,
   `orchestration`, the `example` package or `pseudonymisation`), but nothing
   scans `core` for a business-domain type directly; a domain type added to
   `core` that no outer module happened to import would pass this rule.

`ArchitectureTest` lives in `data-prism-architecture`, not `example` —
task 23 moved these rules into their own scanning module, built specifically
to see the whole graph: its own javadoc records that `CLASSES` is imported
from every other module's compiled `target/classes` directly, including
`data-prism-connectors-rest`, `data-prism-hazelcast`,
`data-prism-spring-boot-autoconfigure` and `data-prism-server`, none of which
were reachable from the module these rules used to live in.
`ArchitectureCoverageTest`, alongside it, checks that this module list stays
complete. `ArchitectureTest` also enforces two rules not tied to a numbered
boundary above: `securityDoesNotDependOnOuterLayers` (`security` must work
the same from any transport, so it cannot depend on `mcp`, `orchestration`, a
connector or the `example` package) and `onlyTheExampleDependsOnSpringSecurity`
(Spring Security is the example application's own choice for turning a
verified JWT into an `AuthenticatedCaller`; `data-prism-security` itself must
stay framework-agnostic).

The package layout from 0.6.0 is also locked by `ArchitectureTest`: the `core`
root package is empty (matched exactly, so its subpackages are not flagged);
`core.spi` does not depend on `core.engine`; the `core` subpackages and the
`audit` subpackages are each free of cycles; the `audit` contract package does
not depend on its subpackages; the `audit` writers (`format`, `sink`,
`checkpoint`) do not depend on `audit.verify`; and `audit.retention` reaches
`audit.verify` only through `AuditRetention` using `AuditChainVerifier`, because
retention replays the chain before it deletes a segment (a class-level
allowance, not a package one). In `spring-boot-autoconfigure`, `validation` and
`jwt` do not depend on each other, and nothing outside `spring.boot` depends on
`validation`.

## Decisions worth knowing

One line each, with the date and the alternative rejected. Longer reasoning for
all of these is in `design-review.md` under the section named.

- **2026-09-08 — Pseudonymisation is keyed on an explicit subject, not the
  record's own identifier** (§A1). Rejected: one `@InternalIdentifier` per
  record, which merges two people named in one record into a single pseudonym.
- **2026-09-08 — Pseudonyms carry a deterministic discriminator** (§A2).
  Rejected: bare generated names, which collide by the birthday bound at roughly
  6,000 subjects in a scope.
- **2026-09-08 — Correlation requires a resolvable key, behind an
  `IdentityResolver` SPI** (§A3). Rejected: probabilistic entity matching, which
  is a different product and would change the orchestrator's shape if bolted on.
- **2026-09-08 — Scrubbing operates on a Jackson tree** (§A4). Rejected:
  reflective object-graph scrubbing, which cannot write to records.
- **2026-09-08 — The output validator allowlists this scope's own pseudonyms**
  (§A5). Rejected: naive pattern detection, which rejects every synthesised
  email and deadlocks the fail-closed path.
- **2026-09-08 — The audit hash chain is per writer, not global** (§A6).
  Rejected: a single chain, which stateless horizontally-scaled instances fork
  into something indistinguishable from tampering.
- **2026-09-08 — Fail-closed requires `@NonSensitive(reason=...)` and an
  annotation processor** (§B2). Rejected: runtime-only fail-closed, which
  developers defeat by marking everything `PASS_THROUGH`.
- **2026-09-09 — Hazelcast runs embedded, reversing the earlier decision** (§C4).
  The original objection was that members in an autoscaled deployment rebalance
  partitions on every scale event, which sounded ruinous for the map that decides
  what a subject is called. It is not, and the reason is a property this codebase
  now actually has: a synthetic value is a pure function of scope, subject,
  namespace and key, so a lost partition costs a recomputed HMAC and never a
  different answer. Rebalancing produces cache misses, not renamed people.
  Embedded removes a cluster to operate and a hop from every lookup.
  Accepted consequence: the re-identification index is a store rather than a
  cache — nothing can recompute a subject id from a pseudonym — so its durability
  is the cluster's durability, and an embedded cluster scaled to zero loses it.
  That index is therefore off unless a deployment enables it deliberately.
- **2026-10-06 — Cluster membership is explicit; member transport security is
  the deployer's.** v0.4.0 started a bare member with the cluster name `dev` and
  auto-detection on, so separate instances never clustered and, on Kubernetes,
  could have joined an unrelated cluster. D-0.4.1-A: membership is explicit
  (`cluster-name`, `join.mode`), auto-detection, multicast and phone-home are
  off, the name `dev` is refused, and TLS settings are refused
  (`HAZELCAST_TLS_UNSUPPORTED`) because member TLS and member authentication are
  Hazelcast Enterprise features. D-0.4.1-B: network isolation of the member port
  is the deployer's job, documented in `multiple-instances.md`. Rejected:
  leaving auto-detection on, which costs an unauthenticated join to whatever
  answers; accepting TLS properties that nothing reads, which costs a false
  sense of protection; and a separate Hazelcast cluster, which costs an extra
  system to operate and a hop on every lookup. Accepted consequence: without
  isolation, anyone who can reach the member port can read raw subject ids from
  map keys.
  *Amended 2026-10-23 for 1.0: see the entry "1.0 supports multiple instances
  on a trusted network only" below. Isolation is still the deployer's job.*
- **2026-10-07 — Jackson 2 stays on Spring Boot 4 (D-139-A); Boot 3 users stay
  on 0.4.x (D-139-B).** Boot 4 defaults to Jackson 3, but the scrubbing engine
  is a Jackson module registered on one `ObjectMapper` and a second Jackson
  major on the classpath would split it, so the classpath is deliberately
  Jackson 2 and the enforcer still bans `tools.jackson.core:*`. Boot marks its
  Jackson 2 support deprecated for removal, so this is a debt to repay, not a
  permanent position. Rejected: moving to Jackson 3 now, which rewrites the
  engine for no privacy gain, and carrying both Boot lines, which doubles the
  support surface; Boot 3 consumers stay on 0.4.x.
  *Superseded by J3-5 (2026-10-08) for D-139-A; D-139-B stands.*
- **2026-10-08 — Jackson 3 throughout (J3-0 to J3-5); supersedes D-139-A.** The
  port is in 0.6.0 and the classpath is Jackson 3 (`tools.jackson`). The engine
  was never a registered module (§A4: it walks a tree), so nothing in it needed a
  second major to be split; the real invariant is that only
  `DataPrismObjectMapper` writes and only the designated classes build mappers.
  Data-prism keeps its own private, fixed mappers (`DataPrismObjectMapper`, the
  `SourceTree` reader and the `RestSources` YAML mapper; `StrictYaml` holds a parse-only YAML factory), built with Jackson 3 builders.
  They are not Spring beans and cannot be customised by application
  configuration, because an adapter author may bring their own `ObjectMapper`
  for their APIs and must never be able to reconfigure data-prism's mapper for
  core behaviour. Spring's own Jackson 3 mapper belongs to the application, not
  to data-prism. The Jackson 3 tree types (`JsonNode`, `ObjectNode`) are public
  where they are the real data (J3-3). J3-3 also decided that the mapper
  is not public: `DataPrismObjectMapper.create()` and any public method that
  hands out or accepts data-prism's mapper stop being public. Task 168 did that and
  added the ArchUnit rules listed under Boundary 1. The enforcer bans the Jackson
  2 artifacts (`jackson-databind`, `jackson-core`, `jackson-dataformat-*`,
  `jackson-datatype-*`), `mcp-json-jackson2` and `spring-boot-jackson2`, with one
  carve-out: `com.fasterxml.jackson.core:jackson-annotations`, which Jackson 3
  still uses and `mcp-core` needs. Jackson 3 defaults that would change output
  bytes are pinned back to the Jackson 2 values on data-prism's builders. One
  accepted difference: YAML is now parsed as YAML 1.2 (D-167-1), so
  `yes`/`no`/`on`/`off` are text and leading-zero numbers are decimal.
- **2026-10-08 — 0.6.0 is a clean break: packages split and overloads replaced
  with no forwarding types and no deprecation cycle (D-0.6-1 to D-0.6-5).** The
  `core` root package is split into `spi`, `model`, `engine`, `refusal`, `limits`
  and `metrics` (D-0.6-1). `audit` and `oversight` come under the `core`
  outer-layer ArchUnit rule (D-0.6-2). `DataPrismProperties` and
  `DataPrismAutoConfiguration` are split by concern, with the `dataprism.*`
  property names and the auto-configuration FQCN, which is named in
  `AutoConfiguration.imports`, frozen (D-0.6-3). The verifier CLI moves to
  `audit.verify` with no class at the old name (D-0.6-4), and a `ToolOptions` or
  `SourceFanOutOptions` record replaces the MCP and fan-out overloads, whose old
  constructors and factories are removed (D-0.6-5). There are no external users,
  so there is nothing to protect with a cycle. Rejected: forwarding types at the
  old FQCNs and deprecated overloads kept for a release, which would leave the
  old layout in place and the new one unenforced. Cost: every consumer
  recompiles and changes imports, and an operator has to change the verifier
  command and any log level set on a renamed category. The old to new tables are
  in `migration-0.6.md`.
- **2026-10-27 — The engine builds the scrub tree of a source record itself, and
  Jackson annotations on source models are refused at startup (task 290; OD-288-3
  (b)).** Jackson writes leaves only; each record component is read from its field
  and written under its own name, so no annotation can rename, hide, reshape or
  swap a component's value. An annotation an author wrote expected to change the
  output, so startup refuses it with `SOURCE_MODEL_JACKSON_ANNOTATION` rather than
  ignoring it, except a closed allowlist of deserialisation-only annotations
  (`@JsonAlias`, `@JsonCreator`, `@JsonDeserialize`, `@JsonSetter`,
  `@JsonIgnoreProperties(ignoreUnknown = true)`). It supersedes the D-173-2
  allowance of `@JsonSerialize`, `@JsonAnyGetter`, `@JsonValue` and the rest on
  source records, and the 2026-10-08 rejection of refusing
  `@JsonSerialize(keyUsing=...)`. Source-adapter code is trusted and upstream data
  is not: see the trust model under boundary 2. Rejected: ignoring the annotations
  silently, which would start emitting a component an `@JsonIgnore` meant to hide.
  Cost: a model that carried one of these annotations must change (the fix list is
  in `extending.md`).
- **2026-10-08 — Map keys and dynamic property names are undeclared data
  (architect review of task 175).** A key is not reviewed code, and it can be
  personal data (a map keyed by email address), so it is treated like an
  undeclared property: the profile's `unclassified` setting governs it, a kept
  name becomes `<undeclared-N>`, and refusals, audit records and logs carry only
  `<undeclared>`. Only a `PASS_THROUGH_UNSAFE` profile built in Java emits keys
  verbatim. Documented in `extending.md`, "Profiles that admit unclassified
  data", and pinned by `UndeclaredPropertyNameTest`, `UndeclaredKeyRefusalTest`
  and `UndeclaredNameToolResultScanTest`. Rejected: refusing
  `@JsonSerialize(keyUsing=...)` on source records, which would remove a choice
  D-173-2 deliberately leaves to the model author (reversed 2026-10-27, see the
  entry above that refuses Jackson annotations on source models). Update
  (task 194, D-070-7): `SensitivePatternValidator` and `RawValueLeakValidator`
  scan property names as well as values, always on and under every profile with
  no SPI change, so a map keyed by an email address is refused even under
  `PASS_THROUGH_UNSAFE`. A flagged name is reported as `<undeclared>`. Cost: a
  key that matches no known shape still passes verbatim.
- **2026-10-07 — Images run Java 25; library bytecode stays Java 21.** The build
  uses `--release 21` and a gate checks class major 65, so the jars run on Java
  21 or newer while the published images run Java 25. Rejected: Java 25
  bytecode, which would strand consumers on 21.
- **2026-09-09 — Metrics are guarded at construction, not at each call site**
  (`FailSafeMetrics`). A wrapper applied once when the metrics implementation
  is built, so every emit site added later is guarded by construction rather
  than by a reviewer remembering to wrap it. Rejected: guarding individual
  emit calls, which the S8 wave 2 Hazelcast metrics work tried twice and
  missed a site each time — once leaving a broken fail-open guarantee reachable, once
  leaving a known-bad cached value in place because a throwing metric aborted
  the corrective write that should have followed it. The standing guarantee
  this buys: a conflicting meter registration, or any other metrics failure,
  can never fail a lookup.
- **2026-09-09 — The read budget fails closed; the identity cache fails open.**
  They look alike and are opposites. An unreachable identity cache costs
  computation and changes no answer, so it degrades. An unreachable budget means
  nobody is counting, and continuing would silently remove the only limit on how
  much a caller can extract about one subject.
- **2026-09-09 — Data Prism is an OAuth2 resource server, not a token issuer and
  not a pass-through.** It validates caller JWTs against a configured JWKS; it
  never forwards the caller's token upstream, calling source systems under its
  own service identity via mTLS instead. Rejected: pass-through, because the
  caller is the untrusted party and forwarding its token would recreate the
  `LLM → Enterprise APIs` path that `pack.md` §87 asks network policy to make
  impossible. It would also collapse two different authorisation questions —
  "may this service fetch this record" and "may this caller see a
  pseudonymised view of it" — into the first. This makes Data Prism a confused
  deputy by construction, which is why `AuthorizationService` is a separate
  contract from token verification: verification answers who the caller is,
  authorization answers what the caller may see, and neither is allowed to
  stand in for the other. RFC 8693 token exchange is a deliberate non-goal for
  this slice.
- **2026-09-08 — Coordinates are `io.github.aindriub` / `data-prism-*`, package
  root `io.github.aindriub.dataprism`.** Rejected: a group id under a project
  domain, which reads better but requires owning one — every close spelling of
  `dataprism` is registered, and `data-prism.io` is free but cannot be a Java
  package because hyphens are illegal in package names. `io.github.<user>` is
  verifiable on Maven Central through the GitHub account alone. The cost is that
  moving to an organisation later is a breaking coordinate change.
- **2026-09-08 — The MCP layer uses the official MCP Java SDK directly**, with
  Spring wiring written here; stdio in development, streamable HTTP in
  production. Rejected: the Spring AI MCP server starter, which supplies the
  transport for free but couples the `mcp` module to Spring AI's release train,
  and whose auto-registration of `@Tool` beans is the expose-everything pattern
  the specification forbids. Verify the SDK coordinates and version at build
  time; this ecosystem moves faster than any document about it.
- **2026-09-08 — No vendor client in core, for either secrets or audit.** The
  HMAC key arrives at startup through a `SecretKeyProvider` SPI and lives in
  application memory; `AuditSink` ships a file/SLF4J implementation only.
  Rejected: bundling Vault, a cloud secrets client or Kafka, which would make
  every consumer of a generic library inherit a dependency and a deployment
  assumption they did not choose. Accepted consequence: a memory disclosure
  exposes the key for every scope, where a KMS-derived per-scope subkey would
  have limited it to live scopes. Reference implementations, if any, go in
  optional modules.
- **2026-09-08 — Re-identification: the reverse map is built in S7, the operator
  surface is deferred past V1.** *Superseded 2026-10-06, see below; the deferral
  is lifted.* Rejected: deferring both, because a reverse map
  added later cannot resolve any pseudonym issued before it existed, so every
  scope created in the interim would be permanently opaque. The map is cheap; the
  surface is what needs the security review, and that can wait.
- **2026-10-06 — Re-identification operator surface is in scope for V1
  (supersedes the 2026-09-08 deferral above).** The owner lifted the deferral so
  the EU AI Act plan (tasks 100, 104, 105, 106) can deliver an audited,
  purpose-bound re-identification path. The reverse map is unchanged; the
  surface needs the security review the original entry said it would. Four-eyes
  for re-identification defaults ON (part of D8). The tool-call approval flow
  is not yet decided. Rejected: keeping the deferral, which would leave the EU
  AI Act plan without an audited, purpose-bound human path to the reverse map;
  and, for where it runs (D4), a separate JVM for the operator surface, in
  favour of a second port in the same process. It costs a new privileged
  surface to harden and review (its own audience, scope and plain-HTTP
  connector, to be bound to an internal address), and the same process now
  serves both ports, so a compromise of the process reaches both.
- **2026-10-06 — The audit file is segmented and purged by Data Prism,
  reversing the v0.3.0 "no rotation" choice** (`CHANGELOG.md` 0.3.0:
  "fsync per record, no rotation"; `audit.md`, "Single file, no rotation").
  The owner (D3, D5, D7) decided that `SegmentedFileAuditSink` writes one
  `audit-YYYY-MM-DD.log` segment per UTC day, that `AuditRetention` deletes
  segments past a retention of six months by default after writing a
  `RETENTION_ANCHOR` checkpoint, and that a shorter period refuses startup
  unless `dataprism.audit.retention-override` is set. `FileAuditSink` is
  unchanged. Rejected: leaving rotation and retention to the operator outside
  Data Prism, because a purge done elsewhere cannot be told apart from
  tampering, and the EU AI Act Arts. 19 and 26(6) retention floor needs a
  stated, checked period. What it costs: Data Prism now deletes audit evidence
  itself, and an anchor is only as trustworthy as the custody of the checkpoint
  file, which must differ from the audit directory's. A checkpoint that cannot
  be written refuses every audited call until one can (D7), which trades
  availability for evidence. A chain that fails to verify in an expiring
  segment deletes nothing. The 2026-09-23 decision below is unchanged: the
  chain is still unkeyed and does not resist an operator.
- **2026-09-13 — One configuration core serves the standalone server and Spring
  Boot starter.** The server is the primary product and the starter an embedded
  option; both bind and validate the same `dataprism.*` vocabulary. Rejected:
  duplicate server/starter wiring, which would let safety rules diverge, and a
  configuration-only arbitrary-JSON adapter, which would make classifications
  and endpoint/schema choices implicit. See ADR 0001 and `configuration.md`.
- **2026-09-08 — Build the walking skeleton first, then thicken it**
  (`development-plan.md`). Rejected: the pack's layer-by-layer Phase 1–9 order,
  which defers proving the privacy boundary end-to-end until the last phase.
- **2026-09-23 — The audit trail's threat model is a user, an operator, AND
  any LLMs: it must be able to trace a sensitive-data exposure back to
  whichever of the three caused it** (§A6, `pack.md` §54). An architect spike
  found that `pack.md` §54, `design-review.md` §A6 and the S9 owner decisions
  all describe the per-writer hash chain mechanism without ever stating whose
  misbehaviour it catches; this closes that gap. Consequence, not a mechanism
  change today: the operator is now explicitly in scope, and the unkeyed
  SHA-256 chain (`AuditEventHash`) does not resist one — anyone with write
  access to the audit file can delete or alter a record and recompute every
  hash after it into a chain that verifies perfectly, as a tester demonstrated
  by injecting a fabricated writer with a self-computed `eventHash`. Rejected:
  keying the chain via `SecretKeyProvider` (the existing precedent being
  `parameterFingerprint`'s HMAC). The key would live in the operator's own
  process, making "the operator cannot have forged this" circular rather than
  a claim this software can make true, and keying would also collapse
  independent third-party verifiability, since only a key-holder could check
  the file. Closing the gap needs external checkpointing (periodic signed
  roots published outside the operator's control) or asymmetric signing with
  the private key held outside the writing process — both real design work
  depending on an operational guarantee this library cannot itself enforce,
  left for the owner to schedule. See `docs/plan/PLAN.md`, "Untasked security follow-ups from
  landed work", for the follow-ups this decision opens, and `docs/plan/DECISIONS.md`
  (OD-292-5, OD-292-6 and the "293 second line" residual) for the accepted ones.
  *Reaffirmed 2026-10-06 (owner decision D2).* The proposal to supersede this
  decision with a keyed chain (task 107) was considered and dropped, for the
  same two reasons: the key would live in the operator's own process, and
  third-party verification would need the key, which also lets its holder
  forge. Tamper evidence rests on the unkeyed hash chain plus external
  checkpoints (task 97), with the checkpoints held under separate custody.
  *Partly reversed by D-1.0-4 (imported 2026-10-15, kept 2026-10-19, built for
  0.8.0 by tasks 206, 207 and 211 between 2026-10-23 and 2026-11-04): see the entry "An optional keyed audit chain" below. The
  operator-threat reasoning above stands.*
- *The next seven entries (D-070-1 to D-070-7) are dated by the owner decision
  of 2026-10-09, not by the day each landed; the tasks that built them landed
  between 2026-10-09 and 2026-10-19.*
- **2026-10-09 — `get_entity_context` returns each source's own scrubbed record
  and never merges them (D-070-1).** Each `sources` entry is
  `{status, entity}`, `entity` only for `ANSWERED`, and the top-level `entity` is
  gone. Rejected: keeping the merged `entity`, which overwrote a field when two
  sources used the same name for different values and hid exactly the
  inconsistency the product exists to show. Cost: this is the one response-shape
  break before 1.0, and every client that read `entity` changes; the old and new
  shapes are side by side in `migration-0.7.md`.
- **2026-10-09 — A source that is refused is withheld while the others are
  returned; the call is refused when every answered source is refused or the
  final check fails (D-070-2).** A source whose scrub or validation refuses is
  marked `REFUSED` and contributes nothing: no tree, no field, no consistency
  finding, no raw record for correlation, no synthetic value in the emitted
  allowlist, and its raw values stay prohibited. A final pass over all returned
  trees together can still refuse the whole call (`VALIDATION_FAILED`).
  Rejected: refusing the whole call for one bad source, which in a hundred-source
  estate lets one misclassified system take the others down. Cost: the model
  learns that a source refused, because its status is in the response, and which
  sources refuse is a signal about the data behind them. The status is a fixed
  code and carries no path, field name or value. The audit records it as
  `REFUSED:<code>` under `<source>:<refused>` (D-070-13), so a log written by
  0.7 is not readable by a verifier older than 0.7 (an older log still verifies
  with the new one).
- **2026-10-09 — Seven per-source status codes are a contract, and an unknown
  code means "not answered" (D-070-3, OD-200-1).** `ANSWERED`, `NO_DATA`,
  `TIMED_OUT`, `FAILED`, `CIRCUIT_OPEN`, `SKIPPED_OVER_LIMIT`, `REFUSED`, pinned
  against `source-status-codes.txt`. (0.8 removed `SKIPPED_OVER_LIMIT`: too
  many sources is now refused up front with `SOURCE_SELECTION_TOO_LARGE`. It
  also added `RESOLVER_FAILED`, for a `follow` whose key resolver failed.) A
  client reads any other value as a gap
  (the owner decided this explicitly on 2026-10-20; the first wording said "an
  error"), so a later release can add a code without breaking a client.
  Rejected: telling clients to fail on an unknown code, which makes every added
  status a breaking change. Cost: a client that ignores the rule may treat a new
  refusal-like status as data, so `migration-0.7.md` states the rule for client
  authors.
- **2026-10-09 — Record and response-size caps refuse the whole call
  (D-070-5, D-070-6).** `dataprism.limits.max-records` and `max-response-size`
  are enforced after validation and before ALLOW is audited: more than the cap
  refuses with `TOO_MANY_RECORDS` or `RESPONSE_TOO_LARGE` and one correlated
  `DENY:<code>` event; equality is allowed. A record is a source's root object
  plus each object that is an array element. The size is a conservative upper
  bound on the compact body, measured in the orchestrator with no mapper, so no
  second serialiser can disagree with the one that writes the response, and a
  comparison request is measured against both its bodies. Rejected: truncating
  (a partial answer the client cannot tell from a complete one, deferred to 0.9
  with a `next` link), and counting the MCP envelope. Cost: a response that
  0.6 returned can now be refused, and surrogate-heavy text may be refused a
  little before its exact size reaches the cap. The owner has decided that 0.9
  replaces the whole-call refusal with a per-source one for a source that cannot
  be truncated, keeping the whole-call cap as the backstop. Task 340 did this on
  2026-12-29: with links on, a source over its own cap is cut and paged.
- **2026-10-09 — The request limits are one `PRIVACY_CRITICAL` bean bound from
  `dataprism.limits.*` (D-070-4).** Six keys, defaults unchanged, positive only
  (`INVALID_REQUEST_LIMITS`), bean `dataPrismRequestLimits`; an application
  `RequestLimits` bean is refused with `FORBIDDEN_PRIVACY_OVERRIDE`. Rejected:
  letting an application replace the bean, which would let a deployment lift the
  cap that bounds an agent in a retry loop without anyone seeing it in
  configuration. Cost: a deployment that needs a different limit must set a
  property, and `connectors-rest` without the autoconfigure module falls back to
  a pinned copy of the defaults, refusing startup if any `dataprism.limits.*`
  property is set with no bean to take it.
- **2026-10-09 — The key-shape scan is always on (D-070-7).** The two response
  validators scan property names as well as values under every profile, with no
  switch and no SPI change; a flagged name and everything beneath it is
  reported as `<undeclared>`. Rejected: a property to turn it off, and scanning
  only under strict profiles, which leaves the Java-built `PASS_THROUGH_UNSAFE`
  path as the one place an email-shaped key reaches the model. Cost: a key that
  matches no known shape still passes verbatim, and the scan shares the match
  and character budgets with the value scan (a review found it had bypassed
  them).
- **2026-10-20 — The sensitive-pattern scan is registered on every Spring path
  (task 209).** `SensitivePatternValidator` is the unconditional
  `PRIVACY_CRITICAL` bean `dataPrismSensitivePatternValidator`. Before 0.7 the
  only framework validator the starter, the packaged server and the
  configured-JSON-sources mode registered was `RawValueLeakValidator`, although
  the documentation said the scan always ran; it ran only in hand-wired
  assemblies. Rejected: an opt-out property, which would put the fix behind the
  setting a careless deployer leaves off. Cost: an email-shaped value in a
  `@NonSensitive` field, which 0.6 returned, is now refused with
  `VALIDATION_FAILED` / `SENSITIVE_PATTERN`; the deployer classifies the field
  correctly instead. This is a correction that landed in 0.7, not the later
  recogniser feature.
- **2026-10-20 — Hazelcast approvals rest on atomic map operations, tokens and
  bounded locks, not on clocks or held locks (D-070-14 to D-070-17,
  D-0.7-HZ-1, D-0.7-HZ-2).** Consumption is a compare-and-set, the approval map
  merges consumed-wins, split-brain protection follows
  `approval-minimum-members`, and every lock wait is bounded by
  `dataprism.hazelcast.lock-timeout` (`CLUSTER_LOCK_TIMEOUT`), with a lease of
  five times it. Creation uses an id-claim map and a per-requester pending set;
  a claim is valid exactly while the entry it names exists, and every release,
  undo, takeover, sweep and merge compares a random per-creation token. The
  pending set carries no TTL; a sweep (`approval-sweep-interval`) bounds its
  retention. Rejected: locks with an infinite lease, which a crashed member
  holds for ever; TTLs on the pending entry and the claim, which under-count
  the cap when Hazelcast copies the merging side's TTL after a heal or when
  members' clocks differ; and a rolling upgrade, since an old member does not
  know the claims or tokens. Cost: values written by 0.6 are unreadable and
  refused, so all members stop and start together; a two-member `tcp-ip`
  cluster stops approval-gated tools while either member is down; and a failed
  or skipped release only over-counts until the sweep. D-0.7-HZ-3 (owner,
  2026-10-20): `CLUSTER_LOCK_TIMEOUT` and `CLUSTER_OPERATION_REFUSED` reach
  callers on every path, including re-identification and the operator API.
- **2026-10-15 imported, 2026-10-19 reconciled — the 1.0 data-protection
  decisions (D-1.0-1 to D-1.0-7).** The 2026-10-15 decisions are the D-1.0-*
  family in the task briefs PR #129 imported on that date, written before the
  0.7 plan existed. The 2026-10-19 reconciliation
  (`docs/plan/reconciliation-2026-10-19.md`) kept some, replaced some and
  rescheduled one, and the two dates are not interchangeable. Kept as imported:
  D-1.0-1 (a case-authoriser SPI with an explicit token-trusted fallback) and
  D-1.0-4 (an optional keyed audit chain with its own key and no protection
  against a key holder). Replaced: the owner chose the approved sealed-state
  cluster design on 2026-10-19, which resolves D-1.0-3 and D-1.0-7 in its favour
  (encrypted re-identification values, separate cluster and name keys) and
  supersedes D-1.0-2's isolation-only interpretation; the original text of
  D-1.0-2 is not kept in the current plan. Rescheduled: D-1.0-5's "ships in
  1.0" became "available by 1.0", so the 1.0 controls (case authorisation and
  the client allowlist, the keyed audit chain and segment cap, free-text
  recognisers) ship in 0.8.0, before the 0.9 freeze, and 1.0 adds the stability
  commitment rather than those features (owner confirmation, 2026-10-19).
  Nothing here was an implementation claim at the time; the Outcomes of the
  tasks that built each control are the record of what shipped. The
  2026-10-23 entry below amends the cluster part again.
- **2026-10-23 — An optional keyed audit chain: D-1.0-4 partly reverses the
  2026-09-23 rejection of keying (206, 207, 211).** D-1.0-4 was imported on
  2026-10-15 and kept by the 2026-10-19 reconciliation; it was built for 0.8.0 by task 206 (2026-10-23),
  task 207 (2026-10-28) and task 211 (2026-11-04), and released in 0.8.0 (2026-11-15). The chain can now be
  HMAC-SHA256 under a key of the operator's choosing, off by default. What
  reverses is only the rejection of offering a keyed chain at all: a keyed chain
  does resist a writer who lacks the key, which the unkeyed SHA-256 chain never
  could. What stands is the operator-threat reasoning in the 2026-09-23 entry:
  the key lives in the operator's own process, so a keyed chain does not resist
  the operator or anyone else who holds the key, and verifying it needs the
  key, which also lets its holder forge. The design accepts those limits
  instead of denying them. The key is a reference resolved at startup, never a
  value in configuration; it must be at least 32 bytes and must differ from the
  pseudonymisation key (`AUDIT_KEY_REUSES_PSEUDONYMISATION_KEY`) and the cluster
  and name keys; the file does not record that it is keyed, so the verifier is
  told by its caller; retired keys are verification-only. Tamper evidence against truncation still rests on checkpoints under separate
  custody, and the unkeyed chain still does not resist the operator. Cost:
  turning the key on does not rewrite old records, so keyed retention refuses
  writers that were written unkeyed (`allowUnkeyedWriters` is off); see
  `docs/audit.md`, "Moving from an existing unkeyed log".
- **2026-10-23 — 1.0 supports multiple instances on a trusted network only
  (owner decision (b); amends D-RM-1 (a)).** D-RM-1 (a) said 1.0 supports
  multiple instances, with cluster security designed in 0.7 and built in 0.8.
  After the sealed-state design was split into briefs, the owner chose to ship
  1.0 for networks the operator controls and to move cluster security for
  untrusted networks past 1.0. The sealed-state design stays the path for those
  networks; it is not what 1.0 ships, and "isolation-only" is no longer the
  claim either. What 1.0 does on a cluster: member cards and the sentinel (a
  wrong key refuses to start, and an unverified member stops service under
  `refuse`), the sealed, sequenced and leased pause document, sealed identity and
  re-identification entries under the current cluster key only, keyed map and
  lock names, and startup guardrails (a joining member must declare
  `dataprism.hazelcast.trusted-network: true` and listen on a private
  interface, on the Spring and plain-Java paths). What it does not do:
  approvals and counters are plain values that anyone who can reach the member
  port can read and write, and the trusted-network declaration is the
  operator's assertion that only Data Prism members can reach that port, not
  something the code infers or enforces. Whether a cluster is safe to run on
  depends on that network isolation, which the guardrail asks about and does
  not establish.
  Deferred past 1.0: sealing approvals and counters, rolling cluster-key
  rotation (until then a cluster-key change is a planned full restart), the
  shared link-attempt limiter, the Spring binding of the remaining
  cluster-security properties, and adversarial verification across real
  servers. The full sealed-state claim is therefore not made for 1.0. See `docs/plan/PLAN.md`,
  "After 1.0: untrusted-network clusters".
