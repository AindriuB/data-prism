# Extending Data Prism: writing a reviewed adapter

## `@DataPrismSource`: no adapter class

Most Java sources need no adapter class. Put `@DataPrismSource` on the
`@LlmExposedModel` record, or on a Spring HTTP interface that returns it, and
Data Prism generates the adapter over Spring's `RestClient`. The base URL and
timeout stay in `dataprism.sources.<name>`; the annotation never carries them.
A hand-written `DataSourceAdapter`, the rest of this guide, is the advanced
route for what the annotation cannot express.

Discovery scans the package of your `@SpringBootApplication` and below. The
generated adapters pass through the privacy engine like any other adapter.

### Route 1: a record

```java
@DataPrismSource(name = "loans", path = "/loans/{subject}")
@LlmExposedModel
public record Loan(
        @InternalIdentifier String loanId,
        @SensitiveData(classifications = DataClassification.PII,
                namespace = PrivacyNamespace.PERSON_NAME,
                suggestedAction = PrivacyAction.SYNTHESIZE) String borrower,
        @NonSensitive(reason = "enumerated lifecycle state") String status) {
}
```

```yaml
dataprism:
  sources:
    loans:
      base-url: https://loans.internal.example
      timeout: 2s
```

This means `GET <base-url>/loans/<subject>`. `name` must match
`[a-z][a-z0-9-]{0,63}` (so `loans` or `loan-api`, not `Loans` or `loan_api`). `path` is required, relative, and
holds exactly one `{subject}` segment, with no scheme, host, query or fragment.
The subject is one encoded path segment, so `../../admin?x=1#f` cannot escape. A subject that is a whole `.` or `..`
segment is refused with `SOURCE_PATH_NOT_ALLOWED` before anything is sent, and one that would arrive altered is
refused too (see [Subjects that are not sent](#subjects-that-are-not-sent)).
A 404 is "no data" and does not count against the circuit breaker. If the
upstream JSON names differ from the component names, map them with
`@JsonAlias`; `@JsonProperty` and `@JsonNaming` on a source record are refused.

> **The breaker is off.** Every shipped wiring uses
> `SourceCircuitBreaker.disabled()` and no property turns a breaker on, so
> `CIRCUIT_OPEN` is seen only where an embedder builds `SourceFanOut` with its own
> breaker. Such a breaker is shared by all callers and counts timeouts and every
> upstream error except a 404, so a caller who repeats a subject that the source
> rejects can open it. A refusal before sending does not count.

### Route 2: a Spring HTTP interface

```java
@DataPrismSource(name = "loans")
public interface LoanLookup {
    @PostExchange("/loans/lookup")
    Loan lookup(@RequestBody LoanQuery query);
}

public record LoanQuery(String loanId) {}   // sent as {"loanId":"<subject>"}
```

`path` is not allowed. The interface has exactly one abstract exchange method
(`@GetExchange`, `@PostExchange` or `@HttpExchange(method = "GET"|"POST")`) and
no default method. The method takes one parameter, the subject id:

- a `String` with `@PathVariable`, `@RequestParam` or `@RequestHeader`;
- a `String` with `@RequestBody`;
- a record with `@RequestBody` and exactly one `String` component.

It returns the record itself (not `ResponseEntity`, `Optional` or a reactive
type), and its `url` is relative. A `@RequestHeader` parameter name must end in
`-Id` and name no credential (`X-Loan-Id` yes, `X-Session-Id` no). Static
headers (`@HttpExchange(headers = ...)`, on the method or the interface) are
limited to `Accept`, `Accept-Language`, `Content-Type`, `User-Agent`,
`X-Client-Name`, `X-Client-Version`, `Api-Version` and `X-Api-Version`, and
their value may not be a credential: no element of it may contain, anywhere,
a scheme such as `Bearer` or a JWT shape (`client/1.0 Bearer x` is refused).
Credentials never go in source code.

One guard checks what is actually sent. It wraps the client's request factory
and, before anything leaves, refuses with `SOURCE_HEADER_NOT_ALLOWED` if a
header name is not on the allowlist (or the subject header, the correlation
header or the client's own `Content-Length`), if the subject header or the
correlation header does not carry exactly the call's value, if the subject is not
a legal header value for the subject header (only tab and U+0020 to U+00FF,
without U+007F, are), or if any other
header value holds a credential-shaped element (this covers `contentType` and
`accept` too). At startup the registrar runs one probe call per declared method
through the guard over a transport that sends nothing, and records every other
header's value. On each call every such header must equal its recorded value,
so the subject or correlation value cannot ride in any other header (a subject
that merely equals a fixed value, such as `json` against `Accept:
application/json`, is served). A call that breaks this is refused at runtime
with `SOURCE_HEADER_NOT_ALLOWED` (a `SourceCallRefusedException`), and sends nothing. The guard also
refuses any request whose URI leaves `base-url` (host, port or path prefix) or whose raw
path has a `.` or `..` segment, also percent-encoded (`%2E`): a subject of `..` cannot reach another resource. That is
`SOURCE_PATH_NOT_ALLOWED`, and it sends nothing. Either runtime refusal makes that source `REFUSED` with its code,
which is also in the audit as `<source>:<refused>`; the source's circuit breaker is told nothing. The caller sees
the code (`refused: <code> at $`) only when no other source answered. A
`@RequestBody` record whose constructor rejects the probe's sample subject also
refuses (`INVALID_DECLARED_SOURCE`). On a call, the record may reject a subject by
throwing, from its constructor or while it is written as the body: the call is
refused with `SOURCE_SUBJECT_NOT_ALLOWED`, sends nothing, and behaves as the
refusals above. If the class then also fails for the probe's sample subject, that
is a source failure, not a refusal. A parameter with more than one Spring
binding annotation (`@RequestBody @RequestHeader(...)`, say) is refused.

### Subjects that are not sent

Some subjects would be changed on the way, so the source would be asked about a
different one. Such a call is refused before anything is sent:

| How the subject is sent | Refused when the subject | Code |
|---|---|---|
| `@RequestHeader` | starts or ends with a space or tab, or holds U+0080 to U+00FF (besides what is not a legal header value) | `SOURCE_HEADER_NOT_ALLOWED` |
| `@PathVariable`, `@RequestParam` (query and form) | holds a lone surrogate | `SOURCE_SUBJECT_NOT_ALLOWED` |
| `String` `@RequestBody` | would not read back the same from the body's charset: the charset cannot hold a character, or writes it as another one | `SOURCE_SUBJECT_NOT_ALLOWED` |
| record `@RequestBody`, not UTF-8 JSON | holds a lone surrogate | `SOURCE_SUBJECT_NOT_ALLOWED` |
| record route (`path = ...`), configured JSON source | holds a lone surrogate | `SOURCE_SUBJECT_NOT_ALLOWED` |

A UTF-8 JSON record body carries every subject. U+0080 to U+00FF in a header
are refused on HTTP/2 as well, because HTTP/1.1 sends them as `?` and the
protocol is not known when the call is checked.

A `String` body with no `contentType` is sent as ISO-8859-1, so a subject
outside it is refused. Set `contentType = "text/plain;charset=UTF-8"` on the
exchange to serve every well-formed subject. With `contentType = "text/plain"`
the body is ISO-8859-1 and no charset is named: name the charset, so the source
does not have to guess it. Some charsets write one character as another
(Shift_JIS sends U+00A5 as a backslash), and such a subject is refused too.

Five declarations refuse startup with `INVALID_DECLARED_SOURCE`:

- a `@PathVariable` that reaches neither the path nor the query of the url (its
  name is missing, or only after `#`), because the subject would never be sent;
- a `String` `@RequestBody` whose `Content-Type` is not `text/plain`, because the
  subject would be the whole document and a caller could add fields to it. Use a
  record body for JSON, `@RequestParam` for form data, and a hand-written
  adapter for a bare JSON value. The form content type,
  `application/x-www-form-urlencoded`, takes no charset parameter;
- a `@RequestParam` form (`application/x-www-form-urlencoded` or
  `multipart/form-data`) whose subject would go in the URL, where access logs
  keep it. Spring puts it in the body only for
  `application/x-www-form-urlencoded` with no parameter, so declare the content
  type once, as that: Spring sends forms as UTF-8 without a charset;
- a record `@RequestBody` labelled `charset=US-ASCII`, by any alias and whatever
  the content type, because the body is written as UTF-8. Remove the charset:
  the bytes stay the same;
- a record `@RequestBody` with `Content-Type` values that disagree on the charset
  (one that names none counts as UTF-8), or one that cannot be read, because the
  body is written as the first says. Declare the content type once.

### Refusals

Each is a startup refusal naming the source and, for an `INVALID_DECLARED_SOURCE` from the startup probe, the part at fault, never a configured value. The exceptions are `SOURCE_HEADER_NOT_ALLOWED` and `SOURCE_PATH_NOT_ALLOWED` from the guard, which can also refuse a single call at runtime, and `SOURCE_SUBJECT_NOT_ALLOWED`, which is runtime only. A runtime refusal is a `SourceCallRefusedException`: the source is
`REFUSED` with the code and no breaker verdict (see `fetch(DataRequest request)` below).

| Code | When |
|---|---|
| `INVALID_DECLARED_SOURCE` | wrong shape, parameter, return type, path or url; a name declared twice, or one another adapter (configured JSON or hand-written) also answers to; a `@PathVariable` that never reaches the request; a `String` `@RequestBody` that is not `text/plain`; a `@RequestParam` form (urlencoded or multipart) that would put the subject in the URL; a record `@RequestBody` labelled US-ASCII, or with `Content-Type` values that disagree on the charset or cannot be read |
| `INVALID_SOURCE_NAME` | a `name` outside `[a-z][a-z0-9-]{0,63}`, refused before any `dataprism.sources.<name>` lookup |
| `SOURCE_HEADER_NOT_ALLOWED` | a static header off the allowlist or with a credential-shaped value, a subject header with a disallowed name, or a final request header the guard refuses (at startup through the probe, or a single call at runtime) |
| `SOURCE_PATH_NOT_ALLOWED` | a single call at runtime whose request URI leaves `base-url`, or whose raw path has a dot segment (never the subject value); a declaration that does this at startup is `INVALID_DECLARED_SOURCE` |
| `SOURCE_SUBJECT_NOT_ALLOWED` | a single call at runtime whose subject would arrive altered (see above), or whose `@RequestBody` record rejects it by throwing; never the subject or the exception's message |
| `UNSUPPORTED_SOURCE_SETTING` | `mtls.*` or `service-credential-reference` set on a declared source: no reviewed resolver reads them |
| `INVALID_SOURCE_URL` | `dataprism.sources.<name>.base-url` missing or not an approved HTTPS URI |
| `INVALID_SOURCE_TIMEOUT` | `dataprism.sources.<name>.timeout` missing or not positive |

---

If your source is a JSON REST API whose response is either flat or nests
objects at most one level deep, you almost certainly do not need this guide.
Read [`docs/protect-your-own-api.md`](protect-your-own-api.md) instead: a
YAML-only walkthrough that protects such a source with no Java class, no
`pom.xml`, and no `META-INF` registration step, using the same
`data-prism-connectors-rest` configuration-driven JSON REST mode summarised
below.

This guide is for the cases that YAML-only path cannot cover: a response that
nests objects two levels or more, custom fetch logic beyond a single
templated `GET`, or a model no allowlisted catalogue can express. For any of
those, this is the path a consumer walks to point Data Prism at their own
API: write a `DataSourceAdapter`, write (or reuse) an `IdentityResolver`,
classify the response model with `@LlmExposedModel`, shape the pom, register
the extension, load it into the server, and configure it. It assumes nothing
about this codebase beyond what `README.md` already says: Data Prism is a
privacy layer between MCP clients and your API, and it never exposes a field
nobody classified.

The configuration-driven JSON REST mode `docs/protect-your-own-api.md` walks
through is real and already shipped, as a normal published artifact,
`data-prism-connectors-rest` — no annotated Java model, no `pom.xml`, no
compiled adapter class. An operator loads that jar the same way as any
reviewed extension (`-Dloader.path`) and writes a YAML catalogue instead:
`dataprism.json-sources.config-location` names a file whose `json-sources:`
entries state a transport (`base-url`, a `path` template, `timeout`), a
`model-version` tag, and an allowlisted `fields:` catalogue — one entry
per JSON property or path, each an identifier, `nonSensitive` or classified — the same
vocabulary `@SensitiveData`/`@NonSensitive`/`@InternalIdentifier` express
below
(`data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSource.java:8-34`,
`.../ConfiguredJsonSourcesAutoConfiguration.java:82`).

A field key in that mode is a bare property name or a restricted JSONPath,
at any depth and through arrays, and `subject-json-path` takes the same
syntax (`nested:` and `nested-catalogues:` are retired and refused with
`JSON_SOURCE_NESTED_CATALOGUE_RETIRED`). A path covers only the form it
declares and has at most 15 steps. What the mode cannot do is custom fetch
logic beyond a single templated `GET`, or a model no such catalogue can
express; that limit is why this guide exists.
Configuration for the JSON REST mode is not covered further here —
see [`docs/protect-your-own-api.md`](protect-your-own-api.md) for the
worked walkthrough and [`docs/configuration.md`](configuration.md) for its
full configuration vocabulary — because this guide is about the path that
requires writing code.

The worked example this guide cites throughout is
`data-prism-quickstart-extension`, a real module in this repository that CI
builds and exercises end to end via `QuickstartSmokeIT`
(`data-prism-quickstart-extension/src/test/java/io/github/aindriub/dataprism/quickstart/extension/QuickstartSmokeIT.java:34-40`).
Every snippet below is either copied verbatim from that module (or another
cited file) or is output actually captured by running a command shown beside
it — nothing here was composed by hand and left unchecked.

This guide does not restate the `dataprism.*` configuration vocabulary; that
is [`docs/configuration.md`](configuration.md). It does not describe the two
MCP tools an agent calls; that is `docs/tools.md`. It does not re-specify the
platform's design; that is `docs/pack.md`. It is the missing piece: how the
pieces those documents assume already exist get built.

For a shorter, guided walk to the same destination, see
[the developer guide](developer-guide/index.md), starting with
[Write a data-source adapter](developer-guide/write-an-adapter.md). This page
remains the full reference either one points back to.

## The `-Dloader.path` trap

Read this before the pom section, because the mistake it describes is
invisible until the packaged server is actually running against your data.

`-Dloader.path` (and its environment-variable equivalent, `LOADER_PATH`, read
by Spring Boot's `PropertiesLauncher`) adds your extension jar's **own**
classes and resources to the running server's classpath. It does **not** add
that jar's dependencies. Your extension is a plain jar, not a Spring Boot
executable with its libraries bundled inside — so if your `pom.xml` declares
a real (non-`provided`) dependency your adapter code needs at runtime, the
build succeeds, `mvn package` succeeds, and the failure only surfaces the
first time the server tries to construct a bean that touches a class from
that dependency — a `ClassNotFoundException` or `NoClassDefFoundError` at
startup or, worse, on the first request that reaches your adapter. This is
already documented in this repository, in exactly two places, and nowhere a
consumer building their own extension would find it:

> A plain jar, not a Spring Boot executable: `-Dloader.path` adds only this
> jar's own classes and resources to the running server's classpath, never
> its dependencies, so everything below other than `data-prism-core` and
> `data-prism-annotations` is scoped "provided" — it must already be on
> `data-prism-server`'s own classpath, and `spring-boot-starter-webmvc` and
> `spring-boot-starter-oauth2-resource-server` (`data-prism-server`'s own
> dependencies) put it there.

— `data-prism-quickstart-extension/pom.xml:19-25`

> `LOADER_PATH`: a directory, read by Spring Boot's `PropertiesLauncher`
> exactly as
> `ServerPackagingIT.executableLoadsAReviewedAdapterExtensionFromLoaderPath`
> proves for a single jar passed via `-Dloader.path` — `PropertiesLauncher`
> reads the same property from this environment variable (its own
> upper-case, underscore convention), and, given a directory rather than one
> jar, adds every `*.jar` placed directly inside it to the classpath.

— `docker/distribution/Dockerfile:38-40`

The consequence is the pom shape in the next section: everything your
extension needs that `data-prism-server` already carries on its own
classpath (`spring-web`, `spring-boot-autoconfigure`, `data-prism-core`,
`data-prism-annotations`) must be declared `provided`, never a normal
compile-scope dependency. `provided` tells Maven "compile against this, but
do not put a copy of it in the jar" — which is correct here precisely because
`-Dloader.path` will never supply that copy either. Anything your extension
needs that `data-prism-server` does *not* already carry has no home: it
cannot be bundled by `-Dloader.path`, so it cannot be a real runtime
dependency of a loader-path extension at all.

## Implement `DataSourceAdapter`

`DataSourceAdapter<T>` is the SPI for one external system:

```java
public interface DataSourceAdapter<T> {

    String sourceName();

    Class<T> responseType();

    T fetch(DataRequest request);
}
```

`data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/DataSourceAdapter.java:10-17`

- `sourceName()` is the string that later binds this adapter to a
  `dataprism.sources.<name>` configuration entry — see the binding section
  below; nothing else about this class name, package or bean name matters
  for that. It must match `[a-z][a-z0-9-]{0,63}` (at most 64 characters), or
  startup is refused with `INVALID_SOURCE_NAME`.
- `responseType()` returns the `@LlmExposedModel`-annotated record this
  adapter produces. It, and every user type nested in it, must be a record:
  any other class is refused at startup with `SOURCE_MODEL_NOT_A_RECORD`.
- `fetch(DataRequest request)` does the actual call. `DataRequest` carries
  only `entityType`, `subjectId` and a parameters map your adapter chooses to
  read — never a caller-supplied URL, path or query
  (`data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/DataRequest.java:6-12`).
  To refuse a call before anything is sent, throw `SourceCallRefusedException` with a code (an upper-case
  token such as `SOURCE_PATH_NOT_ALLOWED`) and a message that names the source and the rule, never a value from
  the request or an upstream. The source is then reported `REFUSED` with that code, nothing of it is returned,
  and its circuit breaker is told nothing: a caller cannot open a healthy source's breaker with a request the
  adapter would never send. The call itself is refused with that code only when no source is left to answer.
  Any other exception, including a plain `IllegalStateException` that begins with a code, is a failure of the
  source and counts toward its breaker.
  Check that your own encoding keeps the subject: a header, a charset or a URL builder can replace a character
  with `?` and so ask the source about somebody else. Refuse such a subject.

- `description()` is optional. It tells the catalog what the source holds:
  `entityTypes`, the `inputKeys` it accepts as a subject key (a `KeyNamespace`
  each), advisory `cost` and `freshness`, and neutral texts. The default
  declares nothing. A source is a target of a sealed link only for a key
  namespace in `inputKeys`. If it declares several `entityTypes`, it must also
  say which type a read keyed by each namespace answers, with the
  `namespaceTypes` map of `SourceDescription` (each key one of `inputKeys`,
  each value one of `entityTypes`; anything else is refused when the
  description is built). Without a mapping for a namespace, a source with
  several types is not a link target for it: no link is issued and an old link
  is refused. A source with no declared type, or exactly one, needs no mapping.
  The unmapped case is easy to miss: declare the mapping whenever you list
  more than one type and any input key.

The worked implementation:

```java
final class QuickstartCustomerAdapter implements DataSourceAdapter<CustomerModel> {

    private static final Logger LOG = LoggerFactory.getLogger(QuickstartCustomerAdapter.class);

    /** Must equal the {@code dataprism.sources.*} key this adapter is configured under. */
    static final String SOURCE_NAME = "customer";

    private final RestClient client;

    QuickstartCustomerAdapter(RestClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    @Override
    public String sourceName() {
        return SOURCE_NAME;
    }

    @Override
    public Class<CustomerModel> responseType() {
        return CustomerModel.class;
    }

    @Override
    public CustomerModel fetch(DataRequest request) {
        Objects.requireNonNull(request, "request");
        try {
            return client.get()
                    .uri("/customers/{id}", request.subjectId())
                    .retrieve()
                    .body(CustomerModel.class);
        } catch (HttpClientErrorException.NotFound absent) {
            LOG.debug("source {} holds no record for the requested subject", SOURCE_NAME);
            return null;
        }
    }
}
```

`data-prism-quickstart-extension/src/main/java/io/github/aindriub/dataprism/quickstart/extension/QuickstartCustomerAdapter.java:22-58`

Two things worth carrying over even though they are not enforced by the
platform: the subject id is passed as a URI *template variable*
(`"/customers/{id}"`, `request.subjectId()`) so `RestClient` encodes it,
rather than being concatenated into the path; and a 404 is treated as data —
this source has nothing for the subject — by returning `null`, not by
throwing. That is what lets the orchestrator record this source's outcome as
`NO_DATA` — a per-source status surfaced next to the result, not a
consistency finding — instead of tripping this source's circuit breaker
(`data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/SourceOutcome.java:19-23`,
`QuickstartCustomerAdapter.java:12-21`).

## Describing a source

`list_sources` and `describe_source` tell an agent what each source holds. An adapter describes itself by overriding
`description()`, which is called once, at startup. A configured JSON source does the same in its
[`description:` block](configuration.md#dataprismjson-sourcesconfig-location). The two are checked by the same rules.

```java
@Override
public SourceDescription description() {
    return new SourceDescription(
            Set.of("SHIPMENT"),
            "Parcel scans and delivery status",     // alias description: written for the model
            null,                                   // real description: the alias text is used
            List.of(new KeyNamespace("shipment-id")),
            CostHint.LOW,
            FreshnessHint.NEAR_LIVE);
}
```

`SourceDescription.undeclared()` is the default: the source is listed with the generated text `A data source.` and
no entity types, input keys or hints. A source that declares nothing is never a link target.

**The text rules.** The alias description is shown to the model, so it must say what the data is and never where it
lives. At startup each text is checked in order, and the first failing rule refuses startup naming the source and
the rule number, never the text:

1. not blank, one line, at most 240 characters;
2. only letters, digits, spaces and `. , ; : ( ) - _ / ' "`;
3. no key, address or location: nothing a sensitive-data scan matches, and nothing shaped like a URL, a host name
   (a dotted run of labels), an IP address, or a name followed by a port. This also refuses `e.g.` and `i.e.`,
   which look like host names; write "for example" and "that is";
4. the grammars and counts: entity types `[A-Za-z][A-Za-z0-9_-]{0,63}` without duplicates, at most eight input
   keys without duplicates, `namespaceTypes` keys in `inputKeys` and its values in `entityTypes`. These are enforced
   when the `SourceDescription` is constructed, so a bad one throws there, at construction, before the catalog sees it;
5. the alias text must not contain a source name, the adapter class name or the configured base-url host. The real
   text may name its own source, adapter class and host, but not another source, because a role may be granted this
   source and not that one. Another source's name is excused only where it lies whole inside the source's own name,
   as `parcel` does in `parcel-service`; the adapter class and the host excuse nothing. Names are compared after
   folding case and dropping punctuation. This one is `SOURCE_DESCRIPTION_LEAKS_NAME`;
6. the alias text must differ from the real text.

A rule failure is `INVALID_SOURCE_DESCRIPTION`. A description that cannot be built at all (the adapter's
`description()` throws, or the configured entry cannot be read) refuses with the message "description failed", and
nothing of the cause is shown. Two sources with one name have no stable code of their own. The startup check is a
guard rail: it catches the mistakes it can name, not every way a sentence can reveal a system. The operator is the
reviewer of what the text says ([Operating many sources](operations.md#reviewing-source-descriptions)).

**Chainable fields.** A model field that holds a key another source accepts is declared with `@Chainable(keyNamespace =
"...")`, on a field that is also `@InternalIdentifier` or `@SubjectIdentifier`; a configured source states
`chainable: true` and `keyNamespace` on an `identifier: true` entry. The value is still removed or pseudonymised as
before. Declaring it only lets a sealed link be issued, and only when `dataprism.links.enabled` is `true`.
`describe_source` shows the field's `chainable` and `keyNamespace` only while links are on.

## Writing a key resolver

When a link's key is in one namespace and the target source accepts another, `follow` asks a `KeyResolver` to
translate it. Without a resolver for the pair, no link is issued between them. A resolver is a bean; no property
names a class.

```java
public final class ShipmentToParcelResolver implements KeyResolver {

    @Override public String name() { return "shipment-to-parcel"; }
    @Override public KeyNamespace from() { return new KeyNamespace("shipment-id"); }
    @Override public KeyNamespace to() { return new KeyNamespace("parcel-id"); }

    @Override
    public Resolution resolve(String key, ResolutionContext context, int maxResults) {
        List<String> parcels = lookup(key);   // your own call; honour context.deadline()
        boolean more = parcels.size() > maxResults;
        return new Resolution(more ? parcels.subList(0, maxResults) : parcels, more);
    }
}
```

- `name()` is for the audit and the metrics, never shown to a client: `[a-z][a-z0-9-]{0,31}`, unique.
- `from()` and `to()` must differ, and a pair may have only one resolver. Violations refuse startup
  (`INVALID_KEY_RESOLVER`, `DUPLICATE_KEY_RESOLVER`).
- `resolve` returns zero or more keys in a stable order, and never more than `maxResults`
  (`dataprism.key-resolvers.max-targets`, default 5). Say `more = true` when it knew of more. An empty list is "no
  translation is known": the followed source reads `NO_DATA`. It is not an error.
- A failure is `KeyResolutionException` with one of the reasons `UNAVAILABLE`, `TIMEOUT`, `REJECTED` or `TOO_MANY`.
  It carries no message and no cause, and the key is never in it. The followed source then reads
  `RESOLVER_FAILED`, and nothing falls back to a direct read or to the untranslated key. Returning null, more keys
  than asked, or a null element is a contract violation and is treated as a failure.
- The resolver gets a `ResolutionContext`: the scope id, the principal, the purpose and a deadline. It never sees a
  record or another key. It is called through a bounded invoker with a timeout
  (`dataprism.key-resolvers.timeout`, default `PT2S`), and each call is charged `dataprism.key-resolvers.budget-cost`
  reads against the scope budget.
- A resolver sees a real key value, so it is reviewed code like an adapter: it must not log the key or send it
  anywhere beyond the lookup it exists to make.

## Using the caller's correlation id in an adapter

When the caller sent a correlation id and it passed validation, it arrives on
the request, not in `parameters`:

```java
@Override
public Object fetch(DataRequest request) {
    var spec = client.get().uri("/customers/{id}", request.subjectId());
    var withId = request.context().externalCorrelationId()
            .map(id -> spec.header("X-Correlation-Id", id.value()))
            .orElse(spec);
    return withId.retrieve().body(Customer.class);
}
```

The value has already been validated against the operator's policy, so it is
syntactically constrained (validation does not prove it is free of personal
data). Do not log it next to source data: it is what joins an
audit record to the caller's own systems, and logging it beside the payload
rebuilds that join in a place the privacy engine does not control. Do not send
it to a source unless that source's owner expects it; an unexpected header is a
disclosure to a third party.

The built-in REST and configured JSON sources do this for you, without any
adapter code. A source that sets `correlation-header` in its YAML has the id
set on that header by an interceptor that reads it from the request, so it is
correct under parallel fan-out. A source without the key sends nothing, unless
`dataprism.correlation.outbound.header` is set: that global default then
applies to every source without its own key, and each such source is one more
party that can join the id.

## React to audit events with `AuditEventListener`

Declare a bean to receive every audit event after it has been written, for
example to forward it to a log pipeline. Listeners are read-only and
best-effort; read [Audit event listeners](audit.md#audit-event-listeners)
first for when they are called, what they can lose, and who owns the
destination.

```java
import io.github.aindriub.dataprism.audit.AuditEventListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** Your own client for wherever the events go; a placeholder so this example compiles. */
interface SiemClient {
    void send(long sequence, String eventId, String tool, String policyDecision);
}

@Configuration(proxyBeanMethods = false)
class AuditForwarding {
    @Bean @Order(1)
    AuditEventListener auditForwarder(SiemClient siem) {
        // Runs on the shared listener thread: return promptly, and log your own failures.
        return event -> siem.send(event.sequence(), event.eventId(), event.tool(), event.policyDecision());
    }
}
```

Beans are called in `@Order`. A listener that throws is isolated and logged by
class name only; one that blocks delays the listeners after it, not the audited
call.

## Oversight: what you may replace

The pause, the approvals and the caller rate limit are applied by `ToolAdmission`, under the rules in
`OversightPolicy`, which is built from `dataprism.oversight.*`. You may replace the parts those checks use, not
the checks.

| Bean | May an application replace it? |
|---|---|
| `OversightState` | Yes: declare your own bean |
| `ApprovalStore` | Yes |
| `CallerRateLimiter` | Yes |
| `ParameterFingerprinter` | Yes |
| `ToolAdmission` | No |
| `OversightPolicy` | No: change `dataprism.oversight.*` instead |

Your `OversightState`, `ApprovalStore` or `CallerRateLimiter` also replaces the cluster-wide one, so on a cluster
it must be shared between the members, or a pause, an approval or a limit holds on one member only.

A bean of type `ToolAdmission` or `OversightPolicy`, or of a subtype, refuses startup with
`FORBIDDEN_PRIVACY_OVERRIDE`, with or without `@Primary`, in the application context or in a parent of it. Remove
the bean.

A test that replaces `ToolAdmission` with `@MockitoBean` is refused the same way. Mock `OversightState`,
`ApprovalStore` or `CallerRateLimiter` instead.

A `@Bean` method of yours under the framework's own name, `dataPrismToolAdmission` or `dataPrismOversightPolicy`,
does not replace the check. In a configuration class of the same context that is read before the framework's, it is
not refused with that code: by default Spring refuses the start itself with `BeanDefinitionOverrideException`, and
with `spring.main.allow-bean-definition-overriding=true` your bean is dropped without a message and the framework's
is used. With overriding allowed, the same method in an auto-configuration ordered after
`DataPrismAutoConfiguration` is refused with `FORBIDDEN_PRIVACY_OVERRIDE`, and so is one in a parent context. An
instance that an `ApplicationContextInitializer` registers under
`dataPrismToolAdmission` is dropped without a message too.

`HttpTransport` stays replaceable. An application that builds its own transport brings its own `ToolAdmission`,
through `ToolOptions`. Give it the framework's `ToolAdmission` bean: with `ToolAdmission.none()`, or `noAdmission()`,
the transport has no pause, approvals or rate limit, and startup does not refuse it.

The refusal looks at beans. Code of yours that reaches into the bean factory is inside the trust boundary and is not
detected: for example `registerResolvableDependency(ToolAdmission.class, ...)`, an instance supplier set on the
`dataPrismToolAdmission` definition, or a post-processor that replaces the bean under its own name.

## Implement `IdentityResolver`

`IdentityResolver` is how a subject's per-source keys relate to one canonical
identity:

```java
public interface IdentityResolver {

    /** The canonical subject a source record belongs to. */
    CanonicalId resolve(SourceRef ref);

    /**
     * The per-source keys to fetch for a subject. A source absent from the result
     * is not queried, which is how a subject known to only some systems avoids
     * pointless calls and misleading "no data" findings.
     */
    List<SourceRef> expand(CanonicalId id, List<String> sourceNames);
```

`data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/IdentityResolver.java:22-32`

Most integrations do not need a custom implementation. `PassThroughIdentityResolver`
is the honest default:

```java
public final class PassThroughIdentityResolver implements IdentityResolver {

    @Override
    public CanonicalId resolve(SourceRef ref) {
        return new CanonicalId(Objects.requireNonNull(ref, "ref").key());
    }

    @Override
    public List<SourceRef> expand(CanonicalId id, List<String> sourceNames) {
        Objects.requireNonNull(id, "id");
        return sourceNames.stream().map(name -> new SourceRef(name, id.value())).toList();
    }
}
```

`data-prism-core/src/main/java/io/github/aindriub/dataprism/core/spi/PassThroughIdentityResolver.java:14-26`

Use it **only** when every configured source genuinely keys its records on
the same identifier (see the README's "Building and running" section): it
does nothing, treating the subject id you were asked for as every source's
own key. If your sources disagree about identity — different customer
numbers, a probabilistic match on name and date of birth, a master data
service you must call first — write your own `IdentityResolver`; that
difficulty is exactly what the interface exists to hold, and nothing in the
platform will paper over a wrong pass-through.

The worked example wires `PassThroughIdentityResolver` because its one
fixture source shares a single id:

```java
    @Bean
    @ConditionalOnMissingBean
    IdentityResolver quickstartIdentityResolver() {
        // Every source the quickstart configures already keys on the same
        // subjectId, so the honest default resolver is the correct one — see
        // PassThroughIdentityResolver's own Javadoc.
        return new PassThroughIdentityResolver();
    }
```

`data-prism-quickstart-extension/src/main/java/io/github/aindriub/dataprism/quickstart/extension/QuickstartExtensionAutoConfiguration.java:36-43`

## Classify the model with `@LlmExposedModel`

!!! warning "A response type must be a record"
    The response type, and every user type nested inside it, must be a Java
    `record`. Enums, JDK types (`String`, numbers, `Instant`, `UUID`, ...),
    `JsonNode`, and collections, maps (with String, enum, number, UUID, date or
    similar keys, and values that are not records), `Optional`s and arrays of
    those are also fine. A record is read
    by its components only; an extra `getX()` on it is not emitted. Any other
    class (a bean or POJO, a subclass of a collection, a `Throwable`), at any
    depth, is refused at startup with `SOURCE_MODEL_NOT_A_RECORD`, and again at
    runtime if one turns up behind an `Object`- or interface-typed component.
    A source model must not be generic: a record that declares type parameters,
    or a component of a parameterized user type (`Envelope<Leaf>`), is refused
    with `SOURCE_MODEL_GENERIC`, because the fields it holds are its own and not
    its type argument's. A map's values must not be records, at any depth
    (`Map<String, Leaf>`, `Map<String, List<Leaf>>`): that is refused with
    `SOURCE_MODEL_MAP_OF_RECORD`, since the keys are data and are not classified.
    Use a list of records, or a record with named fields, instead.
    A record must not sit inside a collection inside a collection
    (`List<List<Leaf>>`, `Leaf[][]`, `List<Leaf[]>`, `Set<List<Leaf>>`): that is
    refused with `SOURCE_MODEL_NESTED_COLLECTION_OF_RECORD`, since a field's own
    policy cannot tell what the inner arrays hold. Wrap the inner list in a record.
    From 0.8 the engine reads a source record itself, component by component and
    from the fields, so a Jackson annotation on a record, its components, its
    methods or the enums it holds changes nothing and is refused at startup with
    `SOURCE_MODEL_JACKSON_ANNOTATION`; only `@JsonAlias`, `@JsonCreator`,
    `@JsonDeserialize`, `@JsonSetter` and `@JsonIgnoreProperties(ignoreUnknown = true)`
    are allowed, because they affect only how an adapter reads the upstream
    response. A record must sit at a position declared as that record itself. A
    plain-Java embedder that builds the engine without Spring must call
    `SourceModels.require` on every response type before serving, because that is
    where an unreadable record is refused. Adapter code, and the objects it
    builds, are trusted: a callback in such an object can stall a request or
    exhaust memory but cannot bypass the scrub. The walk of a value is stopped,
    and that source refused, once it exceeds 1,000,000 nodes or 67,108,864 units
    (one byte of a binary value or one `char` of text, map keys included); neither
    is a memory limit: memory can still run out before a cap is reached, and a
    number is not counted in units, however large (see the
    [trust model for source adapters](architecture.md#boundaries-that-must-not-be-crossed)).
    The message names the place (`Model.component`, or the class) and the
    annotation's simple name, never a value.

    To fix a model refused with `SOURCE_MODEL_JACKSON_ANNOTATION`, remove the annotation the message names. From 0.8, Data Prism reads a source record itself: each component is written under its own name with its own value, and Jackson annotations on the record, its components, its methods and the enums it holds change nothing. If the annotation renamed a component in the output, rename the component. If `@JsonProperty` mapped an upstream response's name onto the component, use `@JsonAlias` for that name instead. If it changed how a value is written (`@JsonValue`, `@JsonSerialize`, `@JsonFormat`), give the component the type you want written: for a single sensitive value, a `String` with `@SensitiveData` instead of a record that serialises as one; for a formatted date, a `String` holding the text. If it hid a component (`@JsonIgnore`), remove the component or classify it. If it added keys to the object (`@JsonAnyGetter`), the keys can no longer sit beside the components: hold them in a named `Map<String, Object>` or `JsonNode` component. That component is never descended into. Classify it as a whole: unannotated or marked `@NonSensitive`, the profile's setting for unclassified data decides the whole value, and the bundled DEFAULT profile refuses it. If the keys must be handled one by one, serve that payload as a configured JSON source instead. `@JsonAlias`, `@JsonCreator`, `@JsonDeserialize`, `@JsonSetter` and `@JsonIgnoreProperties(ignoreUnknown = true)` stay allowed, because they affect only how an adapter reads the upstream response. To fix `SOURCE_MODEL_RECORD_NOT_DECLARED`, declare the position as the record type itself, not `Object`, an interface, `Record`, a type variable, an unbounded wildcard or a raw collection. To fix `SOURCE_MODEL_NOT_READABLE`, which can happen only on the module path, add an unqualified `opens` for the model's package to its `module-info.java`. To fix `SOURCE_MODEL_NOT_A_RECORD` on an `AtomicReference` or another reference type, hold the value itself, or an `Optional` of it. On a `Stream`, an `Iterator` or another single-use type, collect it into a `List` first. To fix `SOURCE_MODEL_FOREIGN_NODE`, build the tree from Jackson's own node types and do not put a Java object into it (`putPOJO`).

A response type is never exposed through MCP unless it carries
`@LlmExposedModel`, and every field of an annotated type must then carry one
of four annotations: `@SensitiveData`, `@NonSensitive`, `@InternalIdentifier`
or `@SubjectIdentifier` — the exact set `LlmExposedModelProcessor` checks for
(`data-prism-processor/src/main/java/io/github/aindriub/dataprism/processor/LlmExposedModelProcessor.java:43-45`).
The worked model:

```java
@LlmExposedModel
public record CustomerModel(

        @InternalIdentifier
        String customerId,

        @SensitiveData(
                classifications = DataClassification.PII,
                namespace = PrivacyNamespace.PERSON_NAME,
                suggestedAction = PrivacyAction.SYNTHESIZE)
        String customerName,

        @SensitiveData(
                classifications = DataClassification.CONTACT,
                namespace = PrivacyNamespace.EMAIL,
                suggestedAction = PrivacyAction.REDACT)
        String email,

        @NonSensitive(reason = "Enumerated lifecycle state; no free text and no bearing on identity")
        String status) {
}
```

`data-prism-quickstart-extension/src/main/java/io/github/aindriub/dataprism/quickstart/extension/CustomerModel.java:17-37`

- `@InternalIdentifier` marks the field holding this record's own correlation
  id — the default pseudonymisation subject for any `@SensitiveData` field on
  the same record that does not name one explicitly
  (`data-prism-annotations/src/main/java/io/github/aindriub/dataprism/annotations/InternalIdentifier.java:10-19`).
- `@SensitiveData` classifies a field: `classifications` says what kind of
  data it is, `namespace` is what makes the same person's name synthesize to
  the same value across sources, and `suggestedAction` is what the model
  author believes should happen — a suggestion policy may tighten but never
  loosen
  (`data-prism-annotations/src/main/java/io/github/aindriub/dataprism/annotations/SensitiveData.java:9-38`).
  The GDPR Art. 9 special categories are `PHI`, `BIOMETRIC`, `GENETIC`,
  `ETHNIC_ORIGIN`, `POLITICAL_OPINION`, `RELIGIOUS_BELIEF`, `TRADE_UNION` and
  `SEX_LIFE_ORIENTATION`. No profile can expose them: a profile that maps one
  weaker than `REDACT` fails at startup with `SPECIAL_CATEGORY_EXPOSED`, and a
  field carrying one is removed when the profile has no rule for it. This
  supports data minimisation under GDPR Art. 9; it is one control among
  those a deployment needs.
- `@NonSensitive` asserts a field is safe to emit unchanged and requires a
  `reason()` — that string is the review artefact; "not sensitive" is
  explicitly called out as not a reason
  (`data-prism-annotations/src/main/java/io/github/aindriub/dataprism/annotations/NonSensitive.java:9-25`).
- `@SubjectIdentifier` is for a record describing more than one subject — an
  applicant and a guarantor — where `@InternalIdentifier`'s single default
  is wrong
  (`data-prism-annotations/src/main/java/io/github/aindriub/dataprism/annotations/SubjectIdentifier.java:9-25`).

Two more exist for cases the quickstart model does not need: `@SensitiveObject`
marks a nested type as safe to descend into rather than treated as an
unclassified blob
(`data-prism-annotations/src/main/java/io/github/aindriub/dataprism/annotations/SensitiveObject.java:9-25`),
and `undeclaredFields()` on `@LlmExposedModel` lets a large legacy model state
one retrofit decision for every field nobody annotated, instead of annotating
each of them
(`data-prism-annotations/src/main/java/io/github/aindriub/dataprism/annotations/LlmExposedModel.java:26-37`).

### Profiles that admit unclassified data

A source payload can carry a property the model does not declare. Its name comes
from the payload, not from reviewed code, and a name can be personal data (a map
keyed by email address). The profile's `unclassified` setting decides what
happens to an undeclared property's name and value:

| Setting | Name | Value |
|---|---|---|
| `FAIL_REQUEST` (default) | the request is refused with `UNKNOWN_FIELD`; the refusal path shows `<undeclared>`, never the key | not emitted |
| `REDACT_AND_WARN` | replaced by `<undeclared-1>`, `<undeclared-2>`, and so on, numbered by raw key in alphabetical order within each object | `[REDACTED]` |
| `DROP_AND_WARN` | not emitted | not emitted |
| `PASS_THROUGH_UNSAFE` | **emitted unchanged** | emitted unchanged |

Under `PASS_THROUGH_UNSAFE`, property names from the source payload reach the
model unchanged. The leak validators scan property names as well as values, under
every profile: a name shaped like an identifier the scanner knows (an email
address, a card number, an IBAN and so on) is refused by
`SensitivePatternValidator`, and a name equal to a prohibited raw source value is
refused by `RawValueLeakValidator`. A name in the scope's emitted set is exempt,
as a value is. The violation path shows `<undeclared>` in place of the name, and
so does everything beneath it. A name that matches no known shape still reaches
the model, so use that setting only for data whose keys carry nothing
sensitive.

Declared fields keep their names under every setting. Audit records and
disposition keys use the single segment `<undeclared>` for any undeclared
property, never the numbered form.

No `dataprism.*` property selects a profile that admits unclassified data. Such
a profile is built in Java.

### What the processor actually rejects — proven by compiling

The rule above is not a style preference; `LlmExposedModelProcessor` fails
the build. To see the real diagnostic rather than take that on faith, this
throwaway file was written outside the repository (it is not part of this
module and does not exist in this codebase) with one field left unclassified:

```java
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;

@LlmExposedModel
public record BadModel(
        @InternalIdentifier
        String customerId,
        String unclassifiedField) {
}
```

It was compiled directly against this repository's own built
`data-prism-annotations` and `data-prism-processor` jars (recorded against
0.3.0), with the processor placed on `-processorpath`, the same way
`annotationProcessorPaths` places it for Maven:

```
$ javac -cp data-prism-annotations-0.3.0.jar \
    -processorpath data-prism-processor-0.3.0.jar:data-prism-annotations-0.3.0.jar \
    -d out BadModel.java
BadModel.java:8: error: field is on an @LlmExposedModel but carries no classification. Add @SensitiveData, or @NonSensitive(reason = "...") stating why it is safe to expose.
        String unclassifiedField) {
               ^
1 error
```

That is the literal, only `Diagnostic.Kind.ERROR` this processor ever emits
(`data-prism-processor/src/main/java/io/github/aindriub/dataprism/processor/LlmExposedModelProcessor.java:70-75`).
A type that sets `undeclaredFields()` to anything other than the default is
exempt from this check entirely — it has already made the statement once, for
the whole class (`LlmExposedModelProcessor.java:58-64`).

## The pom shape

`data-prism-quickstart-extension/pom.xml` is where the shape below comes
from, but it cannot be copied verbatim into a pom outside this repository.
Its dependencies carry no `<version>`, and its `annotationProcessorPaths`
names `${project.version}`:

```xml
  <dependencies>
    <dependency>
      <groupId>io.github.aindriub</groupId>
      <artifactId>data-prism-core</artifactId>
      <scope>provided</scope>
    </dependency>
    <dependency>
      <groupId>io.github.aindriub</groupId>
      <artifactId>data-prism-annotations</artifactId>
      <scope>provided</scope>
    </dependency>
    <dependency>
      <groupId>org.springframework</groupId>
      <artifactId>spring-web</artifactId>
      <scope>provided</scope>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-autoconfigure</artifactId>
      <scope>provided</scope>
    </dependency>
```

`data-prism-quickstart-extension/pom.xml:39-59`

That works inside this repository, and only inside it, because this module
inherits from the reactor's own parent pom
(`data-prism-quickstart-extension/pom.xml:7-11`), which pins every
`io.github.aindriub` artifact to `${project.version}`, imports
`spring-boot-dependencies` to pin `spring-web` and
`spring-boot-autoconfigure`, and sets `<maven.compiler.release>21</maven.compiler.release>`
(`pom.xml:68`). A consumer project has no relationship to that parent, and
loses all three inherited settings, not just the versions: copying the
dependency block above as shown gets a missing-version error for the two
`io.github.aindriub` dependencies; copying `${project.version}` into
`annotationProcessorPaths` (below) asks for a `data-prism-processor` at *the
consumer's own project version*, an artifact that does not exist; and with
no `release` set at all, `maven-compiler-plugin` falls back to its own
default of `1.8`, at which point a `record` (used below) is a syntax error
and `data-prism-core-0.3.0.class` files — compiled for 21 — fail to load
with `class file has wrong version 65.0`.

The version-complete equivalent, standing alone, with no parent from this
repository. It assumes your own pom already has the usual top-level
`<modelVersion>`, `groupId`, `artifactId`, `version` and
`<packaging>jar</packaging>` — only the three blocks below are specific to
depending on Data Prism:

```xml
  <properties>
    <maven.compiler.release>21</maven.compiler.release>
    <data-prism.version>0.8.0</data-prism.version>
    <spring-boot.version>4.1.4</spring-boot.version>
  </properties>

  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-dependencies</artifactId>
        <version>${spring-boot.version}</version>
        <type>pom</type>
        <scope>import</scope>
      </dependency>
    </dependencies>
  </dependencyManagement>

  <dependencies>
    <dependency>
      <groupId>io.github.aindriub</groupId>
      <artifactId>data-prism-core</artifactId>
      <version>${data-prism.version}</version>
      <scope>provided</scope>
    </dependency>
    <dependency>
      <groupId>io.github.aindriub</groupId>
      <artifactId>data-prism-annotations</artifactId>
      <version>${data-prism.version}</version>
      <scope>provided</scope>
    </dependency>
    <dependency>
      <groupId>org.springframework</groupId>
      <artifactId>spring-web</artifactId>
      <scope>provided</scope>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-autoconfigure</artifactId>
      <scope>provided</scope>
    </dependency>
  </dependencies>
```

`spring-boot.version` (`4.1.4`, which brings `spring-web` `7.0.12` and
`spring-boot-autoconfigure` `4.1.4`) is the Spring Boot version this repository
builds against. The published `0.8.0` was built with Spring Boot `4.1.1`.
Importing the `spring-boot-dependencies` BOM is what lets `spring-web` and
`spring-boot-autoconfigure` above go unversioned safely: both are `provided`,
so the running server's classpath supplies them.
The reason for
`provided` itself is otherwise unchanged from the trap section above:
`data-prism-server` already carries all four dependencies on its own
classpath, `-Dloader.path` never supplies them, and a real
(non-`provided`) scope would bundle a redundant copy this jar does not need
to ship. (The in-repo module also
carries six `test`-scope dependencies at lines 62-105: three
`data-prism-quickstart-*`/`data-prism-server` entries and two MCP SDK entries
that exist only so the Maven reactor builds the packaged artifacts this
module's own smoke test starts as subprocesses and drives, and
`spring-boot-test` for its `ApplicationContextRunner` test. A consumer's
extension pom has no reason to carry the first five.)

Every application that embeds `data-prism-spring-boot-starter` resolves Spring
Boot, Jackson and Tomcat through its own Spring Boot BOM, unless its pom inherits
`io.github.aindriub:data-prism`. The `dependencyManagement` of this repository's
parent pom is not published to consumers of the starter (Maven 3 does not apply a
dependency's own management to the consumer). Use Spring Boot `4.1.4` or later,
which manages Jackson 3 at `3.1.9` and Tomcat at `11.0.30`. An application on an
older Spring Boot BOM must raise it, including one that embeds `0.8.0`:
`spring-boot-security` before `4.1.3` is affected on the 4.1 line by
GHSA-qrf8-rpgm-gx6r (CVE-2026-59414), and Boot `4.1.1` also manages Jackson and
Tomcat versions with known advisories. An application that inherits
`spring-boot-starter-parent` raises that parent's version. The adapter jar built
from the snippet above bundles none of these.

The snippet above, in its Spring Boot `4.1.4` form without a Jackson import, has
not been built as a consumer's pom. The record below describes earlier forms.

What has been checked, and what has not (recorded 2026-10-07, updated 2026-10-20). The two XML
blocks in this section were extracted programmatically and pasted unmodified
into a pom whose only other content is `modelVersion`, `groupId`,
`artifactId`, `version` and `packaging`. Alongside a minimal
`DataSourceAdapter` and an `@LlmExposedModel` record, that pom was built with
`mvn package` against Maven Central, with an empty local repository, in its
`0.4.1` form. It resolved `data-prism-core`, `data-prism-annotations` and
`data-prism-processor` `0.4.1`, `spring-web` `7.0.9` and
`spring-boot-autoconfigure` `4.1.1` (Spring Boot `4.1.1`), and the build
produced a jar. The `0.5.0` and `0.6.0` forms of the snippet differ from it only in
`data-prism.version`. The snippet's Spring dependencies were re-resolved
against Spring Boot `4.1.1` and `spring-web` `7.0.9` during the Spring Boot 4.1
migration, at `data-prism.version` `0.4.1`; those Spring versions come from the
imported BOM and do not depend on `data-prism.version`. On 2026-10-08, after publication, a full `mvn package` of the `0.5.0` form
of the snippet against the published `0.5.0` artifacts, with an empty local
repository, resolved `data-prism-core`, `data-prism-annotations` and
`data-prism-processor` `0.5.0`, `spring-web` `7.0.9` and
`spring-boot-autoconfigure` `4.1.1`, and produced a jar. The annotation
processor ran and rejected an unclassified `@LlmExposedModel` field at compile
time. On 2026-10-09, before publication, a full `mvn package` of the `0.6.0`
form of the snippet, with the same minimal `DataSourceAdapter` (importing
`core.spi`) and an `@LlmExposedModel` record, was built with an empty local
repository against a scratch file repository holding the `0.6.0` reactor build
of this repository before the tag, not against Maven Central. It resolved `data-prism-core`,
`data-prism-annotations` and `data-prism-processor` `0.6.0`, `spring-web`
`7.0.9` and `spring-boot-autoconfigure` `4.1.1`, and produced a jar. That run
shows the snippet and the reactor's POMs agree; it is not evidence about the
artifacts Central will serve. The same was done on 2026-10-20, before
publication, for the `0.7.0` form: a full `mvn package` with an empty local
repository against a scratch file repository holding the `0.7.0` reactor build
of this repository, not against Maven Central. It resolved `data-prism-core`,
`data-prism-annotations` and `data-prism-processor` `0.7.0`, `spring-web`
`7.0.9` and `spring-boot-autoconfigure` `4.1.1`, and produced a jar. The
`0.7.0` form differs from the earlier ones in `data-prism.version` and in the
`tools.jackson:jackson-bom` import ahead of the Spring Boot BOM, and the
`tools.jackson` artifacts it resolved (`jackson-databind`, `jackson-core` and
`jackson-dataformat-yaml`) were `3.1.8`. Without that import they resolve to
`3.1.5`, the version the Spring Boot BOM manages, because a consumer's own
dependency management decides it and this repository's parent pom does not
reach it. Like the `0.6.0` run, it shows the snippet and the
reactor's POMs agree and is not evidence about the artifacts Central will
serve. Nothing here has been shown for any other version.

The annotation processor is configured separately, and only here — with an
explicit version, not `${project.version}`, for the reason above. If your
pom already has a `<build><plugins>` section, add this `<plugin>` inside it
instead of duplicating the wrapper:

```xml
  <build>
    <plugins>
      <plugin>
        <groupId>org.apache.maven.plugins</groupId>
        <artifactId>maven-compiler-plugin</artifactId>
        <configuration>
          <annotationProcessorPaths>
            <path>
              <groupId>io.github.aindriub</groupId>
              <artifactId>data-prism-processor</artifactId>
              <version>${data-prism.version}</version>
            </path>
          </annotationProcessorPaths>
        </configuration>
      </plugin>
    </plugins>
  </build>
```

The `<plugin>` itself is adapted from
`data-prism-quickstart-extension/pom.xml:111-126`, which reads identically
except for the version (the `<build><plugins>` wrapper around it is already
present elsewhere in that module's pom, so its own citation does not include
one). That module's own comment explains the placement:

> On the processor path, not the compile classpath: this module depends on
> the `@LlmExposedModel` classification check running, not on the checker's
> own classes.

— `data-prism-quickstart-extension/pom.xml:115-117`

`data-prism-processor` must never appear as a `<dependency>` — only under
`annotationProcessorPaths`, as above. It is a build-time tool that runs
during your compile, not a class your adapter code calls; giving it a real
dependency scope would put a build tool on the classpath a `-Dloader.path`
extension eventually ships from.

## Authorise cases and restrict clients

Two decisions have no default. A deployment that has made neither refuses to start, with
`MISSING_CASE_AUTHORIZER` or `MISSING_CLIENT_ALLOWLIST`. You make each by supplying a bean, or by one of the
settings listed in
[`dataprism.security-policy`: case authorisation and client allowlist](configuration.md#dataprismsecurity-policy-case-authorisation-and-client-allowlist),
which also lists the other startup codes (a setting together with a bean of the same type is a conflict, for
example). This page covers the bean route.

A `CaseAuthorizer` decides whether a principal may work on the case named in its token. `ScopeResolver` calls it
once per request, after the purpose check and before any privacy context is built:

```java
public final class AssignmentCaseAuthorizer implements CaseAuthorizer {

    private final CaseAssignments assignments; // your own lookup; not a Data Prism type

    public AssignmentCaseAuthorizer(CaseAssignments assignments) {
        this.assignments = assignments;
    }

    @Override
    public boolean isAuthorised(CaseAccessRequest request) {
        return assignments.isAssigned(request.principalId(), request.caseId());
    }
}
```

`CaseAccessRequest` carries `principalId`, `clientId`, `caseId`, `purpose` and `roles`, all from the verified
token. Returning `false` refuses the call with `CASE_NOT_AUTHORISED`. Throwing any `RuntimeException` refuses it
with `CASE_AUTHORISATION_UNAVAILABLE`; an `Error` is not caught and propagates. Both refusals are listed in
[Caller and call refusals](tools.md#caller-and-call-refusals).

Keep case data out of the messages of exceptions you throw. Data Prism logs only the exception's class and
returns only the code to the client, but a message that quotes a case id or a name can still reach whatever
collects your own logs and tracing.

A `ClientAllowlist` restricts which client ids may call at all. `ClientAllowlist.of(Set.of("client-a", "client-b"))`
admits exactly those ids (case-sensitive, nothing trimmed; an empty set or a blank entry is an
`IllegalArgumentException`), and a caller outside it is refused with `CLIENT_NOT_ALLOWED` before capabilities
are checked. The allowlist is an access check on the caller's client id. It does not control which model
endpoint a client sends output to, or where data goes afterwards: enforcing that belongs to a gateway or egress
control outside Data Prism.

The allowlist is compared by value. Two `ClientAllowlist` instances built from the same set of ids are equal, and the
check that refuses a bypass (`CLIENT_ALLOWLIST_BYPASSED`) tests value equality, not identity: an
`AuthorizationService` built with an equal allowlist passes, one built with a different set is refused. A
`CaseAuthorizer` is compared by identity, so it must be the bean itself.

Two beans of either type fail startup with Spring's own `NoUniqueBeanDefinitionException` unless one is
`@Primary`. A bean that is injected but never used, because an application `ScopeResolver` or
`AuthorizationService` was built around another authorizer or allowlist, is refused with
`CASE_AUTHORIZER_BYPASSED` or `CLIENT_ALLOWLIST_BYPASSED`. If you build those two by hand, pass your own beans:

```java
ScopeResolver scopeResolver = new ScopeResolver(
        pseudonymisationVersion, Duration.ofHours(8), purposeValidator, caseAuthorizer);
AuthorizationService authorizationService = new AuthorizationService(
        policy, "DEFAULT", PrivacyScopeType.INVESTIGATION, ClientAllowlist.of(Set.of("client-a")));
```

### Load a `CaseAuthorizer` into a standalone server

The packaged server has no place for Java in its YAML, so a `CaseAuthorizer` arrives the way an adapter does:
an extension jar on `loader.path`, registered through an `@AutoConfiguration` as in
[Register the extension](#register-the-extension) and loaded as in [Load the extension](#load-the-extension).
The jar's classes compile against `data-prism-security` (add it, `provided`, next to the dependencies in
[The pom shape](#the-pom-shape)):

```java
@AutoConfiguration
public class CaseAuthorizerExtensionAutoConfiguration {

    @Bean
    CaseAuthorizer assignmentCaseAuthorizer() {
        // Build your own lookup here; nothing in Data Prism or the server supplies a CaseAssignments bean.
        return new AssignmentCaseAuthorizer(new CaseAssignments());
    }
}
```

The jar's bean must be the only `CaseAuthorizer`, and `case-authorisation` must stay unset. The published server
image bakes `case-authorisation: token-trusted` and `client-allowlist: unrestricted` into its default
configuration, so an extension jar with that image is refused as a conflict (`CASE_AUTHORISATION_CONFLICT`):
override `/app/config/application.yaml`, or build your own image, as the configuration page explains.
Data Prism checks that a decision was made, not what it decides: a bean that always returns `true` starts.

## An engine of your own

If you replace or wrap the `ScrubbingEngine`, pass `prohibitedValues` on to the engine you wrap. It names the values
of a record that no other source of the same call may show. A configured JSON payload is an `EngineReadRecord`: its
class does not say which values are sensitive, so an engine that does not answer for it gets every call to a
configured source refused with `RAW_VALUES_UNKNOWN`. A value that is sensitive in one source is refused in every
other source of the call; the source that shows it is `REFUSED` with `VALIDATION_FAILED`, and asking it alone with
`targetSources` tells you whether another source holds the value. The check holds within one call. A value under a
key that a configured catalogue does not declare is not held, and neither are the names of properties.

For a Java-first record the orchestrator reads the sensitive values from its own `FieldMetadataResolver` bean. An
engine built with a different resolver must use the same one, or what only its resolver calls sensitive is not kept
out of the other sources. A record that is over the engine's caps, or that throws while it is read, adds only what was
read, and the other sources still answer.

## Add a free-text recogniser

Data Prism's shape scan looks for a fixed set of identifier formats. A `FreeTextRecogniser` lets you add your own
check, for example a call to an entity-recognition service, on every string the scan reads:

```java
@FunctionalInterface
public interface FreeTextRecogniser {
    Set<DataClassification> recognise(String value);
}
```

It is called for every non-blank string value and every property name, because a map key can carry data as readily as a
value can. Return an empty set when you recognise nothing, and the classifications you recognised otherwise;
never return `null`. A recogniser can only add refusals: a non-empty result withholds the source or response with
`FREE_TEXT_RECOGNISED`, and nothing it returns relaxes another validator's refusal. It is given only the value,
never the privacy context or the path. Values that are the scope's own pseudonyms are not passed to it.

Each call receives one scalar value on its own, as a string, or one property name. It never receives an object, an
array or a neighbouring field, so a recogniser cannot use the rest of the record as context: a name in one field and
an identifier in another reach it as two separate calls.

In a Spring deployment, declare each recogniser as a bean. They run in `@Order` order (lowest first):

```java
@Bean
@Order(10)
FreeTextRecogniser caseNoteRecogniser(NoteClassifier classifier) { // NoteClassifier is yours
    return value -> classifier.mentionsPerson(value)
            ? Set.of(DataClassification.PII)
            : Set.of();
}
```

Outside Spring, pass the list to the validator yourself; the list order is the run order:

```java
SensitivePatternValidator validator = new SensitivePatternValidator(
        new SensitiveDataScanner(), List.of(firstRecogniser, secondRecogniser));
```

`DataClassification` is in `io.github.aindriub.dataprism.annotations`; the recogniser types are in
`data-prism-validation`.

A recogniser that throws, or returns `null`, fails closed: the value is not cleared, and the result is
`FREE_TEXT_RECOGNISER_FAILED`. Nothing from the exception is kept, because its message may quote the value. The
recogniser runs on the request thread, so it must bound its own runtime: give any remote call a timeout, because
Data Prism does not interrupt a recogniser that is slow. Recognisers share the scan's depth and size budget, and
an exhausted budget stops them as it stops the shape scan.

The shape scan itself (`SensitivePatternValidator`) first runs in the Spring starter, the packaged server and the
configured-JSON-sources mode in 0.7.0; recognisers arrive in 0.8. A `FREE_TEXT`-classified
model field is redacted under the `DEFAULT` profile and removed under `STRICT`, whether or not you add a
recogniser. The two codes the client-facing result can carry are in
[Scrub and validation refusals](tools.md#scrub-and-validation-refusals).

## Register the extension

Spring Boot needs to be told which auto-configuration class to load from a
jar arriving via `-Dloader.path`, since nothing on that path is
component-scanned. Registration is one line in one file:

```
io.github.aindriub.dataprism.quickstart.extension.QuickstartExtensionAutoConfiguration
```

`data-prism-quickstart-extension/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`

That class is an ordinary `@AutoConfiguration` providing your `IdentityResolver`
and `DataSourceAdapter` beans:

```java
@AutoConfiguration
public class QuickstartExtensionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    IdentityResolver quickstartIdentityResolver() {
        // Every source the quickstart configures already keys on the same
        // subjectId, so the honest default resolver is the correct one — see
        // PassThroughIdentityResolver's own Javadoc.
        return new PassThroughIdentityResolver();
    }

    @Bean
    @ConditionalOnMissingBean
    DataSourceAdapter<CustomerModel> quickstartCustomerAdapter(
            @Value("${dataprism.sources.customer.base-url}") String baseUrl,
            @Value("${dataprism.sources.customer.timeout}") String timeout) {
        Duration readTimeout = DurationStyle.detectAndParse(timeout);
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) readTimeout.toMillis());
        requestFactory.setReadTimeout((int) readTimeout.toMillis());
        RestClient client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
        return new QuickstartCustomerAdapter(client);
    }
}
```

`data-prism-quickstart-extension/src/main/java/io/github/aindriub/dataprism/quickstart/extension/QuickstartExtensionAutoConfiguration.java:33-60`

Note what this class reads its base URL and timeout from — `dataprism.sources.customer.*`
— which is exactly the vocabulary [`docs/configuration.md`](configuration.md)
describes for `dataprism.sources.<name>`; nothing here lets an MCP caller
choose a host or path.

## Load the extension

With the jar built (`mvn package` in your extension module), two equivalent
ways to load it into the packaged server exist, both documented already in
the README's "Building and running" section:

```bash
LOADER_PATH=/opt/data-prism/extensions \
  java -jar data-prism-server/target/data-prism-server-0.8.0.jar \
  --spring.config.additional-location=file:/etc/data-prism/application.yaml
```

— `LOADER_PATH` names a directory; every `*.jar` placed directly inside it is
added. The single-jar form used directly is `-Dloader.path=/path/to/your-extension.jar`
as a JVM system property, passed before `-jar`. Both are the same mechanism
`ServerPackagingIT.executableLoadsAReviewedAdapterExtensionFromLoaderPath`
proves against a real packaged server jar
(`docker/distribution/Dockerfile:39`), and both are subject to the trap
above: only the jar's own classes travel this way.

## Bind `dataprism.sources.<name>` to your adapter

Binding is by **return value**, not by bean name, class name or annotation:
the server compares the set of names configured under `dataprism.sources`
against the set of strings every `DataSourceAdapter` bean's `sourceName()`
returns, and refuses startup unless the two sets are identical:

```java
        Set<String> configured=properties.getSources().keySet(); Set<String> supplied=adapterList.stream().map(DataSourceAdapter::sourceName).collect(Collectors.toSet());
        if(configured.isEmpty()) throw new DataPrismConfigurationException("MISSING_SOURCE_ADAPTER","dataprism.sources must name at least one reviewed adapter");
        if(!configured.equals(supplied)) throw new DataPrismConfigurationException("UNRESOLVED_SOURCE_ADAPTER","configured sources and DataSourceAdapter beans differ");
```

`data-prism-spring-boot-autoconfigure/src/main/java/io/github/aindriub/dataprism/spring/boot/validation/DataPrismContractValidator.java`

The Spring bean method name (`quickstartCustomerAdapter`, above) and the
class name (`QuickstartCustomerAdapter`) are never consulted for this check —
only the string `sourceName()` returns is. Configure your source under a
different key than that string, and every source in `dataprism.sources`
still refuses to start, with `UNRESOLVED_SOURCE_ADAPTER`. This refusal is
proven in this repository's own test suite
(`data-prism-server/src/test/java/io/github/aindriub/dataprism/server/ServerStartupTest.java:55`),
and it was reproduced here directly against the real packaged jars — the
quickstart extension's `sourceName()` returns `"customer"`, so configuring
`dataprism.sources.customer` (satisfied) alongside a second, unbacked
`dataprism.sources.wrongsource` entry (no adapter returns that name)
triggers the same refusal:

```
$ java -Dloader.path=$EXTENSION_JAR -jar $SERVER_JAR \
    --dataprism.sources.customer.base-url=https://customer.example \
    --dataprism.sources.customer.timeout=2s \
    --dataprism.sources.wrongsource.base-url=https://wrongsource.example \
    --dataprism.sources.wrongsource.timeout=2s \
    [... rest of the required dataprism.* configuration, see docs/configuration.md ...]
...
Caused by: io.github.aindriub.dataprism.spring.boot.DataPrismConfigurationException: UNRESOLVED_SOURCE_ADAPTER: configured sources and DataSourceAdapter beans differ
	at io.github.aindriub.dataprism.spring.boot.validation.DataPrismContractValidator.validateIntegrations(DataPrismContractValidator.java)
	at io.github.aindriub.dataprism.spring.boot.PropertiesValidation.dataPrismPropertiesValidated(PropertiesValidation.java:50)
```

`$EXTENSION_JAR` and `$SERVER_JAR` were the built
`data-prism-quickstart-extension-0.3.0.jar` and `data-prism-server-0.3.0.jar`
(recorded against 0.3.0) from this repository's own `target/` directories;
the omitted arguments are
the same security, privacy, audit, metrics and Hazelcast configuration
`docs/configuration.md` requires for any protected deployment and are unrelated
to this refusal.

The full `dataprism.sources.<name>` shape — `base-url`, `timeout`, mTLS and
credential references — is documented in the `dataprism.*` vocabulary table of
[`docs/configuration.md`](configuration.md); this section covers only how the
name binds to your code.
