# Protect your own API: a YAML-only walkthrough

You have a JSON REST API whose response is flat or nests objects and arrays
(a path may have at most 15 steps), and you want Data Prism to sit in
front of it and answer MCP callers with a pseudonymised view instead of your
raw data. This walkthrough takes you from that API to a working
`get_entity_context` call, writing only YAML. No Java class, no `pom.xml`, no
`META-INF` registration step appears anywhere below.

That is `data-prism-connectors-rest`'s configuration-driven JSON REST mode: a
published artifact
(`io.github.aindriub:data-prism-connectors-rest`), loaded into a running
`data-prism-server` the same way any other reviewed adapter is —
`-Dloader.path` — but configured entirely by a `json-sources:` catalogue
instead of compiled Java. A field of that catalogue is keyed by a restricted
JSONPath, so a response can nest objects and carry arrays: `$.name`
(or the bare name `name`), `$.address.postcode`, `$.orders[*].sku`. The grammar is
deliberately small (`$`, `.name`, `['odd key']` and `[*]`), and the section "A
nested response" below walks it. It has real limits, stated here so you can
check them against your own API before going further: recursive descent,
filters, unions, indexes and slices refuse at startup, as does an object inside
an array of arrays (`$.rows[*][*].name`); arrays of arrays of scalars work. A
path may have at most 15 steps after `$`, where each name and each `[*]` is
one step; a longer path refuses at startup with `JSON_PATH_TOO_DEEP`. If
your response needs custom fetch logic beyond a single templated `GET`, or
needs a model this catalogue cannot express, stop here and read
[`docs/extending.md`](extending.md) instead.

This walkthrough does not restate the full `dataprism.*` configuration
vocabulary — that is [`docs/configuration.md`](configuration.md) — or the two
MCP tools an agent calls — that is [`docs/tools.md`](tools.md). It is the
YAML-only counterpart to [`docs/extending.md`](extending.md): the same
destination, without writing code.

## What you need

- A running `data-prism-server` distribution and the
  `data-prism-connectors-rest` jar alongside it. This walkthrough runs both
  from this repository's own `mvn package` output
  (`data-prism-server/target/data-prism-server-0.8.0.jar` and
  `data-prism-connectors-rest/target/data-prism-connectors-rest-0.8.0.jar`).
  `data-prism-server` is never published to Maven Central at any version
  (`data-prism-server/pom.xml` sets `skipPublishing`); its distribution
  always comes from a from-source build like this one, a GitHub Release, or
  the GHCR image, never from Central. `data-prism-connectors-rest`, like the
  other library modules, is published to Central with each release, and the
  jar this walkthrough builds comes from this checkout's source, which is the
  source of the `0.8.0` release once it is tagged
  (`io.github.aindriub:data-prism-connectors-rest`).
  "Build the jars, then start the two fixtures" below gives the exact build
  command; every path in this walkthrough is relative to the repository
  root, and every command below is run from there.
- Your own flat JSON REST API. This walkthrough stands in
  `data-prism-quickstart-fixtures` for it — a real HTTPS service in this
  repository, built by the command below, with a `/customers/{id}` endpoint and two
  synthetic records, never a real person's data (see its own
  `CustomerController`). Swap its address in the catalogue below for your
  real API's, and its `fields:` for your real response's shape; nothing else
  about the steps changes.
- A JWT issuer your own deployment trusts. This walkthrough mints tokens from
  `data-prism-quickstart-issuer`, a local fixture issuer this repository also
  ships. A real deployment points `spring.security.oauth2.resourceserver.jwt.issuer-uri` and
  `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` at its own identity provider instead —
  see `docs/configuration.md`; nothing about the JSON REST connector changes
  that.

## Build the jars, then start the two fixtures

Everything below is run from the repository root. Build the jars for the
server, the connector, and the two fixtures this walkthrough stands in your
own API and identity provider for, once:

```sh
mvn -q -DskipTests package
```

Both fixtures speak TLS only — the standalone server refuses a plaintext
`http://` source `base-url` and a plaintext `http://` JWKS location outright
(task 21), fixture or not — so this walkthrough needs one throwaway,
self-signed keystore and a matching truststore before either process starts.
Like `QuickstartSmokeIT`'s `@TempDir` and `docker/certs-init/generate-certs.sh`'s
Docker volume, this key material is generated outside the repository working
tree, so it is never at risk of being committed. It also has to survive the
fixtures and server below running in three separate terminals, so it lives
at a fixed, re-derivable path under `$HOME` rather than a one-off `mktemp -d`
that only the terminal which created it would know: every command below that
touches this key material restates the same line first, so a fresh terminal
that has not seen any earlier command still resolves `$DP_WALKTHROUGH_CERT_DIR` to the same
place.

```sh
DP_WALKTHROUGH_CERT_DIR=$HOME/data-prism-walkthrough-certs
mkdir -p "$DP_WALKTHROUGH_CERT_DIR"
```

These are the same three `keytool` invocations `QuickstartSmokeIT`
(`data-prism-quickstart-extension`) and `docker/certs-init/generate-certs.sh`
both run, adapted to loopback-only use here:

```sh
DP_WALKTHROUGH_CERT_DIR=$HOME/data-prism-walkthrough-certs
mkdir -p "$DP_WALKTHROUGH_CERT_DIR"

keytool -genkeypair -alias walkthrough -keyalg RSA -keysize 2048 -validity 2 \
  -keystore "$DP_WALKTHROUGH_CERT_DIR/walkthrough.p12" -storetype PKCS12 \
  -storepass walkthrough-demo-only -keypass walkthrough-demo-only \
  -dname "CN=data-prism-walkthrough" \
  -ext "san=ip:127.0.0.1,dns:localhost"

keytool -exportcert -alias walkthrough -keystore "$DP_WALKTHROUGH_CERT_DIR/walkthrough.p12" \
  -storetype PKCS12 -storepass walkthrough-demo-only -file "$DP_WALKTHROUGH_CERT_DIR/walkthrough.cer"

keytool -importcert -alias walkthrough -file "$DP_WALKTHROUGH_CERT_DIR/walkthrough.cer" \
  -keystore "$DP_WALKTHROUGH_CERT_DIR/walkthrough-trust.p12" -storetype PKCS12 \
  -storepass walkthrough-demo-only -noprompt
```

If `$DP_WALKTHROUGH_CERT_DIR` already holds a keystore from an earlier run of
this walkthrough, skip the `keytool` block above — reusing the existing
material is fine — or delete the directory first to start fresh; re-running
it against an alias that already exists fails with `keytool error:
java.lang.Exception: Key pair not generated, alias walkthrough already exists`.

`$DP_WALKTHROUGH_CERT_DIR/walkthrough.p12` is the keystore the two fixtures serve HTTPS from;
`$DP_WALKTHROUGH_CERT_DIR/walkthrough-trust.p12` is the truststore the server trusts it with
below. Neither is committed or reused anywhere else — remove the whole
directory (`rm -rf "$DP_WALKTHROUGH_CERT_DIR"`) once you are done with this walkthrough.

Start `data-prism-quickstart-fixtures` — the flat JSON REST API this
walkthrough stands in for your own — on port 8543:

```sh
DP_WALKTHROUGH_CERT_DIR=$HOME/data-prism-walkthrough-certs

java -jar data-prism-quickstart-fixtures/target/data-prism-quickstart-fixtures-0.8.0.jar \
  --server.port=8543 \
  --server.ssl.key-store="file:$DP_WALKTHROUGH_CERT_DIR/walkthrough.p12" \
  --server.ssl.key-store-password=walkthrough-demo-only \
  --server.ssl.key-store-type=PKCS12 \
  --server.ssl.key-alias=walkthrough
```

```sh
curl -sk https://127.0.0.1:8543/health
```

```json
{"status":"UP"}
```

Start `data-prism-quickstart-issuer` — the JWT issuer this walkthrough mints
tokens from — on port 8544, in a second terminal. This terminal has not run
any earlier command in this walkthrough, so restate `DP_WALKTHROUGH_CERT_DIR` before using it:

```sh
DP_WALKTHROUGH_CERT_DIR=$HOME/data-prism-walkthrough-certs

java -jar data-prism-quickstart-issuer/target/data-prism-quickstart-issuer-0.8.0.jar \
  --server.port=8544 \
  --server.ssl.key-store="file:$DP_WALKTHROUGH_CERT_DIR/walkthrough.p12" \
  --server.ssl.key-store-password=walkthrough-demo-only \
  --server.ssl.key-store-type=PKCS12 \
  --server.ssl.key-alias=walkthrough \
  --quickstart.issuer.issuer-id=https://issuer.walkthrough.invalid \
  --quickstart.issuer.audience=data-prism-walkthrough
```

```sh
curl -sk https://127.0.0.1:8544/health
```

```json
{"status":"UP"}
```

Leave both running for the rest of this walkthrough.

## The catalogue

[`examples/json-sources/customer-api.yaml`](../examples/json-sources/customer-api.yaml)
is the exact file this walkthrough runs, committed alongside this document
with every key commented in place:

```yaml
json-sources:
  customer-api:
    base-url: https://127.0.0.1:8543
    path: /customers/{subject}
    timeout: PT5S
    model-version: customer-v1
    subject-json-path: customerId
    fields:
      customerId:
        identifier: true
      customerName:
        classifications: [PII]
        namespace: PERSON_NAME
        action: SYNTHESIZE
      email:
        classifications: [CONTACT]
        namespace: EMAIL
        action: REDACT
      status:
        nonSensitive: "enumerated lifecycle state"
```

`base-url`, `path` and `timeout` are this source's transport, stated here and
nowhere else — `dataprism.sources.customer-api` never has to repeat it (task
54 removed that duplication; the one remaining `dataprism.sources` entry the
older duplication needed is simply absent below, and the server still
starts). `model-version` is a tag you commit to, not a runtime schema check.
`subject-json-path` names the response field carrying the correlation id, and
must point at a `fields:` entry marked `identifier: true`. `fields:` is the
allowlist: every property the response may ever carry, including the subject
field, named with exactly one of `identifier: true`, `nonSensitive: <reason>`,
or a `classifications`/`namespace`/`action` triple. A property present in a
response but absent here is refused before it reaches the scrubbing engine —
demonstrated below, not just asserted.

A source can name an optional `correlation-header`, for example
`X-Correlation-ID`. When the caller supplied a valid correlation id, Data Prism
sends it to that source on that header, and sends nothing otherwise. The name
must be an RFC 9110 token and cannot be `Authorization`, `Proxy-Authorization`,
`Cookie`, `Host`, `Content-Length`, `Transfer-Encoding` or `Forwarded`; any
other value fails startup with `INVALID_CORRELATION_HEADER`. Setting
`dataprism.correlation.outbound.header` supplies a global default that sends
the id to every configured source that has no `correlation-header` of its own.
Each such source is one more party that can join the id to the caller's own
systems, so prefer the per-source key and use the global default only when
every source's owner expects the header.

The catalogue also protects its values in the other sources of a call. A value that is sensitive in one source is
refused in every other source of the same call, so two services that classify one value differently make the one that
shows it `REFUSED`, with `REFUSED:VALIDATION_FAILED` in the audit. Ask that source alone with `targetSources`; if it
answers, add the others one at a time, then declare the field alike in both. The check holds within one call, so a
source asked alone shows what it declares non-sensitive. A value under a property your `fields:` does not declare is
not held, and neither are the names of properties. An engine of your own around the connector's must pass
`prohibitedValues` on. [A refused source is withheld](tools.md) has the full list of limits.

### Which fields are compared

When more than one source answers, their values are compared by `namespace` and
the answer carries a finding for a disagreement, as for Java-first sources. A
text value is also checked for content shaped like an instruction to a model.

A value is compared wherever it sits: at the root of the response, in a nested
object or in a list, at any position your `fields:` paths declare. A Java-first
model is compared at the positions its declared types reach. Each source holds a
set of values per namespace, and the sets are compared, so order and repeats
change nothing.

Only values about the record's own subject are compared. A configured JSON
source declares one identifier, so all of its values are about that subject. In
a Java-first model another person's values are left out only where the model
says so: by `subject=` on a field, or by an `@InternalIdentifier` of its own on
a nested object. A `@SubjectIdentifier` alone does not change the subject. Text
is checked for instruction content whoever it belongs to.

The id a source was asked for counts as the record's own subject too. A value is
compared where its `subject=` field, or the `@InternalIdentifier` of its nested
object, holds that id, even if the record has an identifier of its own. It is
the id the source was asked for, which is not the call's `subjectId` where the
identity resolver gives that source another key. An id is matched as text, so a
record that names the person by another of their ids is still left out. For the
same reason, another person's value counts as the record's own when that
person's id is the same text as the id the source was asked for.

Text, numbers and booleans are compared. A number is compared by its value, as
plain digits with no exponent and no trailing zeros after the decimal point:
1200, 1200.00 and 1.2E+3 are one value. A text is compared as it is written, so
the text `"1200"` equals that number and the text `"1200.00"` does not. A number
whose plain form would be longer than 64 characters keeps its short form. A
boolean is `true` or `false`.

A configured JSON source is read with every number exact, also over your own
`RestClient`, whose mapper settings still apply, where Spring's own
`JacksonJsonHttpMessageConverter` reads the body. A converter of your own, a
subclass of Spring's included, reads it as you wrote it. If that leaves a
`double` or `float` in the body, the source fails and a log line names it:
switch on `USE_BIG_DECIMAL_FOR_FLOATS` in that converter's mapper. The plain
form is also the text a number is tokenised and hashed as, the subject it names,
and the way a passed-through JSON number is shown: 1200.0 is `1200`. An upgrade
therefore changes some tokens, those of Java-first numbers with trailing zeros
included. JSON writes a passed-through number below 0.000001 with an exponent. A
number id matches the requested id by its plain form only: an id of 1200.0
matches `1200` and not `1200.0`.

A sensitive number is refused in a response also when it is written another
way, apart from the cases under "What is left" below: 1200, `1200.00`, `12E2`
and a map key `1200.0` where 1200 is sensitive, whether the response holds it as
a number, a text or a property name. A sensitive text such
as `1200` refuses each form of the number it spells. A sensitive text written
with a point or an exponent, such as `1200.00`, refuses the number or text that
has a point or an exponent and the same value. A decimal text longer than 1,100
characters is refused, as its value is not read. A sensitive decimal of more
than 1,100 characters refuses every decimal beside it, in the whole call.

A followed number is asked of its target as the source sent it, `1200.50` as
`1200.50`, but never with an exponent: 1.0E7 is asked for as `10000000`. A
Java-first `BigDecimal` is asked for without its trailing zeros, 1200.50 as
`1200.5`. A number whose plain form would be longer than 64 characters keeps its
short form. A target or key resolver that expected `1.0E7` now has to take
`10000000`.

What is left:

- A sensitive text written with a point or an exponent is not matched against a
  whole number, or a text without either: a sensitive text `1200.00` lets the
  number 1200 and the text `1200` through. A number inside a longer text, or
  rounded, or written with a plus sign, a comma or a currency sign, is not
  matched.
- A whole number of more than 64 digits, and the same number written with an
  exponent or a point, are not always matched with each other, whichever of the
  two is the sensitive one.
- A whole number written as a text with a leading zero, or as `-0`, is not
  matched by its value: where 1200 is sensitive, the text `01200` gets through.
- In a Java-first record only a `BigDecimal` or a whole-number type is exact.
  Declare an amount as `BigDecimal`: a `double` has lost its digits by its own
  type, and a `JsonNode`, `Object` or `Number` component is read as a double.
- A JSON number longer than 1,000 characters is refused, and its source fails.
- A number whose exponent is too large to hold, such as 1E2147483648, fails its
  source. The message does not repeat the number.
- The pattern check sees the digits. A passed-through number with a fraction or
  an exponent can match a detector, as a long integer can, and the whole response
  is refused: 4111111111111111.0 looks like a payment card. Declare such an
  amount with an action that hides or generalises it.
- A passed-through 5.0 is shown as `5`, so it is refused, with
  `RAW_SOURCE_VALUE`, where 5 or the text "5" is sensitive, and a sensitive 0.0
  refuses a passed-through 0.
- A `NaN` or an infinity is not read exactly, so the source fails. By default
  the same is true of a decimal in a YAML body; a YAML converter whose mapper
  has `USE_BIG_DECIMAL_FOR_FLOATS` reads it exactly.

## Load the connector — no Java, no `META-INF`

`-Dloader.path` adds the connector jar's own classes to the running server's
classpath, the same mechanism any reviewed adapter extension uses (see
`docs/extending.md`'s own trap section on this). The catalogue's location is
the one property this mode reads:

```sh
-Dloader.path=data-prism-connectors-rest/target/data-prism-connectors-rest-0.8.0.jar
-Ddataprism.json-sources.config-location=file:examples/json-sources/customer-api.yaml
```

That is the entire extension mechanism for this mode: one jar on the loader
path, one property naming a YAML file. There is no auto-configuration class
to register, because `data-prism-connectors-rest` already ships and registers
its own (`ConfiguredJsonSourcesAutoConfiguration`,
`ConfiguredJsonSourcesInitializer`) — that registration belongs to the
connector's own jar, not to anything you write.

## The identity resolver — one property, one source by default

`dataprism.identity.resolver` selects the built-in default from
configuration, so a deployment where every source genuinely keys its records
on the same subject id needs no Java for this either:

```
--dataprism.identity.resolver=pass-through
```

You can leave it out for this walkthrough, which serves one source: with the
property unset, `pass-through` is the default while exactly one source is
served, and the startup report lists it as defaulted. With two or more sources
and no resolver, startup refuses with `MISSING_IDENTITY_RESOLVER`, because a
pass-through resolver would use one key for every source and silently join
records from sources that key a person differently. Set the property
explicitly to accept that, or supply an `IdentityResolver` bean. See
[`docs/configuration.md`](configuration.md#dataprismidentityresolver). Name
anything other than `pass-through` and startup refuses with
`UNSUPPORTED_IDENTITY_RESOLVER` rather than falling back silently; that is
proven below, not just asserted. `pass-through` means the source's own record
key — here, `customerId`, the field `subject-json-path` names above — *is* the
canonical subject id, used as-is, with no lookup or matching step in between.
If your sources disagree about identity — different customer numbers across
systems, a probabilistic match — this property cannot express that; you still
need a real `IdentityResolver` and the Java path in `docs/extending.md`.

**PROOF: an unrecognised value refuses startup.** The same command with
`--dataprism.identity.resolver=probabilistic-match` instead:

```
***************************
APPLICATION FAILED TO START
***************************

Description:

Data Prism refused to start: a required piece of deployment configuration is missing, invalid, or unsafe.

Refusal: DataPrismConfigurationException: UNSUPPORTED_IDENTITY_RESOLVER

Action:

Set: property dataprism.identity.resolver, whose only value is pass-through: one key for every source, so set it only if that is right for all of them. For a resolver of your own, remove it and declare an IdentityResolver bean
Example: remove dataprism.identity.resolver and declare your IdentityResolver @Bean with the return type IdentityResolver
Read: https://aindriub.github.io/data-prism/configuration/#unsupported_identity_resolver (docs/configuration.md)
For a runnable, fully configured demo to compare against, see docs/quickstart.md.
```

## Run it

The rest of the command line is the same security, privacy, audit, metrics
and Hazelcast configuration any protected deployment needs — see
`docs/configuration.md` for that vocabulary in full; none of it is specific
to this connector. Trust for the server's own outbound calls (the fixture
API, JWKS discovery) is set the same way `docs/quickstart.md` sets it, via
the JVM's own trust store system properties. Both fixtures above are
foreground processes occupying their own terminals, so run the server itself
in a third terminal, restating `DP_WALKTHROUGH_CERT_DIR` again:

```sh
DP_WALKTHROUGH_CERT_DIR=$HOME/data-prism-walkthrough-certs

export DATAPRISM_WALKTHROUGH_HMAC_KEY=walkthrough-demo-hmac-key-material-32-bytes-plus

java \
  -Djavax.net.ssl.trustStore="$DP_WALKTHROUGH_CERT_DIR/walkthrough-trust.p12" \
  -Djavax.net.ssl.trustStorePassword=walkthrough-demo-only \
  -Djavax.net.ssl.trustStoreType=PKCS12 \
  -Dloader.path=data-prism-connectors-rest/target/data-prism-connectors-rest-0.8.0.jar \
  -Ddataprism.json-sources.config-location=file:examples/json-sources/customer-api.yaml \
  -jar data-prism-server/target/data-prism-server-0.8.0.jar \
  --server.port=8080 \
  --dataprism.identity.resolver=pass-through \
  --spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.walkthrough.invalid \
  --spring.security.oauth2.resourceserver.jwt.audiences=data-prism-walkthrough \
  --spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://127.0.0.1:8544/jwks \
  --dataprism.security.caller-claims.principal=sub \
  --dataprism.security.caller-claims.roles=roles \
  --dataprism.security.caller-claims.investigation=case_id \
  --dataprism.security-policy.purposes[0]=investigation \
  --dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT \
  --dataprism.privacy.profile=DEFAULT \
  --dataprism.privacy.scope-lifetime=8h \
  --dataprism.privacy.hmac-key.key-id=walkthrough-v1 \
  --dataprism.privacy.hmac-key.environment-variable=DATAPRISM_WALKTHROUGH_HMAC_KEY \
  --dataprism.audit.sink=slf4j \
  --dataprism.audit.writer-id=walkthrough \
  --dataprism.metrics.sink=micrometer \
  --dataprism.hazelcast.topology=single-node
```

```
Tomcat started on port 8080 (http) with context path '/'
Started DataPrismServerApplication in 3.63 seconds (process running for 4.105)
```

```sh
curl -s http://127.0.0.1:8080/health
```

```json
{"status":"UP"}
```

## Get a token and call it

Minting a token and driving the MCP Streamable HTTP handshake is unrelated
to this connector — the same three curl calls `docs/quickstart.md` walks
through by hand:

```sh
TOKEN=$(curl -sk -X POST https://127.0.0.1:8544/token \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')

SESSION=$(curl -sD - -o /dev/null -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -H "Authorization: Bearer $TOKEN" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"protect-your-own-api-walkthrough","version":"1.0.0"}}}' \
  | grep -i '^Mcp-Session-Id:' | tr -d '\r' | cut -d' ' -f2)

curl -s -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -H "Authorization: Bearer $TOKEN" \
  -H "Mcp-Session-Id: $SESSION" \
  -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'

curl -s -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -H "Authorization: Bearer $TOKEN" \
  -H "Mcp-Session-Id: $SESSION" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_entity_context","arguments":{"entityType":"CUSTOMER","subjectId":"1001"}}}'
```

The fixture API's own record for subject `1001` (see its `CustomerController`)
has real name `Fixture Person One` and real email
`fixture.person.one@example.invalid`. The `tools/call` curl above sends
`Accept: text/event-stream`, so what actually came back is SSE-framed, not
bare JSON — one `id:`/`event:`/`data:` frame, the JSON-RPC response inside
`data:`:

```
id: fa3d691c-e017-4e89-81d0-d8da7b7d73d3
event: message
data: {"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"{\"entityType\":\"CUSTOMER\",\"subject\":\"SUBJ-VHK4SXCQ\",\"sources\":{\"ORGANISATION_IDENTITY-6BE1NJ46\":{\"status\":\"ANSWERED\",\"entity\":{\"customerName\":\"Casey Okafor (G2C8D3R4)\",\"email\":\"[REDACTED]\",\"status\":\"ACTIVE\"}}},\"findings\":[]}"}],"isError":false,"structuredContent":{"entityType":"CUSTOMER","subject":"SUBJ-VHK4SXCQ","sources":{"ORGANISATION_IDENTITY-6BE1NJ46":{"status":"ANSWERED","entity":{"customerName":"Casey Okafor (G2C8D3R4)","email":"[REDACTED]","status":"ACTIVE"}}},"findings":[]},"_meta":{"io.github.aindriub.dataprism/correlationId":"72819a63-c607-46c2-a079-3da81c87d664"}}}
```

Neither raw value appears. `customerName` is a stable synthetic substitute in
the `PERSON_NAME` namespace (the catalogue's own `namespace:` above), `email`
is redacted outright per its `action: REDACT`, and `status` passes through
unchanged because the catalogue marked it `nonSensitive`. The subject itself
(`SUBJ-VHK4SXCQ`) is a pseudonym too, not `1001`. This ran with
`-Dloader.path=data-prism-connectors-rest/target/data-prism-connectors-rest-0.7.0.jar`
(recorded on 2026-10-20 at commit 04720f98, on the pre-release 0.7 source; the jar was then named `-0.6.0.jar`, and the path above shows its 0.7.0 release name) alone — no second jar,
no custom extension, no `IdentityResolver` bean compiled anywhere — and
against the catalogue exactly as it is committed in
`examples/json-sources/customer-api.yaml`, comments included: the transport
this response actually dialled is stated in that one file, once.

## Prove it fails closed

An incomplete catalogue — the same file with `timeout:` deleted — refuses at
startup, before any traffic reaches the source, naming the offending source
and the missing key. This is a catalogue variant, not key material, so it
gets its own scratch directory rather than sharing `$DP_WALKTHROUGH_CERT_DIR`; the same
re-derivable-path shape applies, so it also survives a fresh terminal:

```sh
DP_WALKTHROUGH_SCRATCH_DIR=$HOME/data-prism-walkthrough-scratch
mkdir -p "$DP_WALKTHROUGH_SCRATCH_DIR"

sed '/timeout: PT5S/d' examples/json-sources/customer-api.yaml \
  > "$DP_WALKTHROUGH_SCRATCH_DIR/customer-api-no-timeout.yaml"
```

Start the server with the same command as "Run it". This is again its own
terminal, so restate both variables it needs first: `DP_WALKTHROUGH_CERT_DIR`
for the keystore/truststore, and `DP_WALKTHROUGH_SCRATCH_DIR` for the
catalogue variant the `sed` command above just produced:

```sh
DP_WALKTHROUGH_CERT_DIR=$HOME/data-prism-walkthrough-certs
DP_WALKTHROUGH_SCRATCH_DIR=$HOME/data-prism-walkthrough-scratch
```

with
`-Ddataprism.json-sources.config-location=file:examples/json-sources/customer-api.yaml`
replaced by
`-Ddataprism.json-sources.config-location=file:$DP_WALKTHROUGH_SCRATCH_DIR/customer-api-no-timeout.yaml`
and nothing else changed:

```
***************************
APPLICATION FAILED TO START
***************************

Description:

Data Prism refused to start: a required piece of deployment configuration is missing, invalid, or unsafe.

Refusal: StartupRefusalException: JSON_SOURCE_TIMEOUT_INVALID
Where: customer-api timeout

Action:

Set: json-sources key timeout of the entry
Example: timeout: PT2S
Read: https://aindriub.github.io/data-prism/configuration/#json_source_timeout_invalid (docs/configuration.md)
For a runnable, fully configured demo to compare against, see docs/quickstart.md.
```

A response carrying a property the catalogue never named is refused before
it reaches the caller, the same `UNKNOWN_FIELD` refusal a Java-first model's
own undeclared field gets — proven directly against this mechanism (not
reproduced here) in
`data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonSourceEndToEndTest.java`,
`unknownFieldFailsClosed`.

## A nested response

[`examples/json-sources/customer-api-nested.yaml`](../examples/json-sources/customer-api-nested.yaml)
is `customer-api.yaml`'s sibling: the same source, plus a nested object,
`address`, and an array of objects, `orders`, each declared by the path of every
value it may carry:

```yaml
    fields:
      customerId:
        identifier: true
      customerName:
        classifications: [PII]
        namespace: PERSON_NAME
        action: SYNTHESIZE
      email:
        classifications: [CONTACT]
        namespace: EMAIL
        action: REDACT
      status:
        nonSensitive: "enumerated lifecycle state"
      $.address.line1:
        nonSensitive: "street address line, reviewed as inert structure"
      $.address.postcode:
        classifications: [PII]
        namespace: ADDRESS
        action: SYNTHESIZE
      $.orders[*].sku:
        nonSensitive: "catalogue code, no free text"
      $.orders[*].note:
        classifications: [PII]
        action: REDACT
```

A bare name is read as `$.name`, so a flat catalogue needs no change. Every value in a
response is covered by exactly one path, and a value no path covers is refused
before anything is returned. `[*]` stands for every element of an array and
never matches the members of an object. A path covers only the form it declares:
`$.address.postcode` covers an object at `address`, `$.address[*].postcode` covers
an array of objects there, and a response that may send either declares both. The
form a catalogue did not declare is refused. `subject-json-path` takes the same
syntax, but names one value, so it has no `[*]`. The `nested:` and
`nested-catalogues:` keys of 0.8 are gone: a catalogue that uses them refuses at
startup with `JSON_SOURCE_NESTED_CATALOGUE_RETIRED`, and the same catalogue in
path form scrubs to the same output. A 0.8 nested catalogue accepted an object or an
array of objects at its field, so a retired catalogue whose API sent either form
declares both paths for each of its keys. This is loaded and scrubbed below by the
real engine, not asserted in prose:
[`examples/json-sources/NestedResponseWalkthrough.java`](../examples/json-sources/NestedResponseWalkthrough.java)
is a complete, runnable program, `public` but living in
`io.github.aindriub.dataprism.connectors.rest` (the exact package
`ConfiguredJsonPathScrubbingTest` in that module is in, because
`ConfiguredJsonPayload` is package-private), calling the same public
`ConfiguredJsonSources.fromYaml` this connector uses to read every
`json-sources:` catalogue, and the same `ConfiguredJsonScrubbingEngine` that
test drives directly. Its own header comment gives the exact `javac`/`java`
invocation; in short, `install` first, to run this branch's code —
`package` alone leaves `data-prism-pseudonymisation` and
`data-prism-orchestration` (imported here transitively) not installed in your
local repository. The `-am` flag installs every upstream module this one depends
on (`mvn -q install -DskipTests -pl data-prism-connectors-rest -am`); note this
replaces any artifacts of the same version already in your local `~/.m2`
repository. Then compile and run this one file against `data-prism-core`'s and
`data-prism-connectors-rest`'s `target/classes` plus
`data-prism-connectors-rest`'s Maven dependency classpath (`mvn -q
dependency:build-classpath`) — no jar, no elided wiring: every line that runs
is in that file.

Run as written, it loads `customer-api-with-address` from
`customer-api-nested.yaml` and prints its declared paths:

```
sources: [customer-api-with-address]
paths: [$.address.line1, $.address.postcode, $.orders[*].note, $.orders[*].sku, customerId, customerName, email, status]
  $.address.line1 -> classifications=[] namespace=NONE action=null nonSensitiveReason=street address line, reviewed as inert structure
  $.address.postcode -> classifications=[PII] namespace=ADDRESS action=SYNTHESIZE nonSensitiveReason=null
  $.orders[*].note -> classifications=[PII] namespace=NONE action=REDACT nonSensitiveReason=null
  $.orders[*].sku -> classifications=[] namespace=NONE action=null nonSensitiveReason=catalogue code, no free text
  customerId -> classifications=[] namespace=NONE action=null nonSensitiveReason=null
  customerName -> classifications=[PII] namespace=PERSON_NAME action=SYNTHESIZE nonSensitiveReason=null
  email -> classifications=[CONTACT] namespace=EMAIL action=REDACT nonSensitiveReason=null
  status -> classifications=[] namespace=NONE action=null nonSensitiveReason=enumerated lifecycle state
```

then scrubs the fixture-shaped response
`{"customerId":"1001","customerName":"Fixture Person One","email":"fixture.person.one@example.invalid","status":"ACTIVE","address":{"line1":"123 Main St","postcode":"90210"},"orders":[{"sku":"SKU-1","note":"leave at the side door"},{"sku":"SKU-2","note":null}]}`
against the `DEFAULT` profile:

```json
{"customerName":"Remy Hoffmann (6EY80DNZ)","email":"[REDACTED]","status":"ACTIVE","address":{"line1":"123 Main St","postcode":"185 Juniper Row, Glenbrook (5T32GAZC)"},"orders":[{"sku":"SKU-1","note":"[REDACTED]"},{"sku":"SKU-2","note":null}]}
```

`address.line1` passes through unchanged (`nonSensitive`), `address.postcode`
is synthesised in the `ADDRESS` namespace (task 71's discriminator, the same
eight-character Crockford base32 tag every other synthetic value in this
walkthrough now carries) exactly like a root-level `SYNTHESIZE` field, each
order's `note` is redacted, a null stays null, and no raw value (`90210`,
`Fixture Person One`, `leave at the side door`) appears anywhere in the result.

**PROOF: the shape refusal.** `$.address.postcode` declares a scalar. A
response where that property arrives as a structure instead — a stale catalogue
against a wire shape that changed — refuses as `NESTED_LEAF_NOT_SCALAR`,
distinct from both `UNCLASSIFIED_STRUCTURE` and `UNKNOWN_FIELD`, before anything
is scrubbed. The same program's second scrub call, against that stale-shaped
body, prints:

```
REFUSED: NESTED_LEAF_NOT_SCALAR at $.address.postcode: a field declared as a scalar or an array of scalars carries a structure; the catalogue is stale against the wire shape (source customer-api-with-address)
```

No raw value, and nothing from inside the unexpected structure, appears in
that message — only the declared path `$.address.postcode` does; a key the
catalogue never declared is shown as `<undeclared>`, since a key can be personal
data. That line is the exception on the server's side. The MCP caller is sent
the code and the path only (`refused: NESTED_LEAF_NOT_SCALAR at
$.address.postcode`), and the path does not name the source: the caller may see
it only under an alias. The message and the audit entry of the refused call
name the source. The mirror-image failure — a scalar arriving where a path descends — is
`NESTED_FIELD_NOT_STRUCTURED`, and a property inside the nested object that no
path names is refused as `UNKNOWN_FIELD`, the identical code the root
catalogue's own undeclared fields get. `ConfiguredJsonPathScrubbingTest` and
`ConfiguredJsonNestedHttpTest` (`data-prism-integration-tests`, the latter
against the real MCP HTTP/SSE transport) both drive these codes directly.

## Close-out

Every code fence above was executed, not transcribed:

| What it shows | Command that produced it |
|---|---|
| The two fixtures' health checks | `curl -sk https://127.0.0.1:8543/health` and `curl -sk https://127.0.0.1:8544/health`, against processes started with the `java -jar data-prism-quickstart-fixtures/...`/`data-prism-quickstart-issuer/...` commands in "Build the jars, then start the two fixtures" |
| Server starts, no `dataprism.sources.customer-api` entry anywhere on the command line | `java -Dloader.path=data-prism-connectors-rest/target/data-prism-connectors-rest-0.7.0.jar -Ddataprism.json-sources.config-location=file:examples/json-sources/customer-api.yaml -jar data-prism-server/target/data-prism-server-0.7.0.jar ...` (re-run on 2026-10-20 against the 0.7.0 jars built from the release branch; server log, "Started DataPrismServerApplication") |
| `GET /health` | `curl -s http://127.0.0.1:8080/health` |
| `UNSUPPORTED_IDENTITY_RESOLVER` | the same server command with `--dataprism.identity.resolver=probabilistic-match` |
| The pseudonymised `get_entity_context` response, SSE frame included | the `initialize` / `notifications/initialized` / `tools/call` sequence in "Get a token and call it", run against a token freshly minted by `curl -sk -X POST https://127.0.0.1:8544/token` |
| The missing-`timeout` refusal | the same server command, config-location pointed at the `sed`-produced `$DP_WALKTHROUGH_SCRATCH_DIR/customer-api-no-timeout.yaml` |
| The declared paths, the scrubbed nested response, and the `NESTED_LEAF_NOT_SCALAR` refusal in "A nested response" | one run of `NestedResponseWalkthrough.java`, built against `data-prism-connectors-rest`'s own `target/classes` plus `mvn -q dependency:build-classpath` (after `mvn -q install -DskipTests -pl data-prism-connectors-rest -am`), against `examples/json-sources/customer-api-nested.yaml`; this one run prints all three outputs shown above, in order (run again on 2026-12-29 with `javac --release 21`, after the path stopped naming the source) |
| *(no captured output)* | `mvn -q -DskipTests package` and the three `keytool` commands in "Build the jars, then start the two fixtures" ran, but produce nothing worth capturing — a quiet build and key material respectively, not output that documents behaviour |

`$DP_WALKTHROUGH_CERT_DIR/walkthrough.p12`/`$DP_WALKTHROUGH_CERT_DIR/walkthrough-trust.p12` above are a
throwaway self-signed keystore and truststore generated with the
`keytool -genkeypair`/`-exportcert`/`-importcert` commands in "Build the jars,
then start the two fixtures", inside `$HOME/data-prism-walkthrough-certs`, a
directory outside this repository's working tree — the same three
invocations `QuickstartSmokeIT` (`data-prism-quickstart-extension`) and
`docker/certs-init/generate-certs.sh` both run, kept out of the tree the same
way those two precedents do — never committed, never reused. Its path is
fixed rather than a fresh `mktemp -d` each time precisely so that the second
and third terminals this walkthrough uses can restate `$DP_WALKTHROUGH_CERT_DIR` and resolve
to the same directory without inheriting it from the terminal that created
it. `$DP_WALKTHROUGH_SCRATCH_DIR/customer-api-no-timeout.yaml` in "Prove it fails closed" is
a catalogue variant, not key material, so it lives in its own directory,
`$HOME/data-prism-walkthrough-scratch`, for the same reason.

```sh
DP_WALKTHROUGH_CERT_DIR=$HOME/data-prism-walkthrough-certs
DP_WALKTHROUGH_SCRATCH_DIR=$HOME/data-prism-walkthrough-scratch
rm -rf "$DP_WALKTHROUGH_CERT_DIR" "$DP_WALKTHROUGH_SCRATCH_DIR"
```

removes everything either directory holds once you are done with this
walkthrough. `data-prism-quickstart-fixtures` and `data-prism-quickstart-issuer`
were started as plain `java -jar` processes on `127.0.0.1`, standing in for
your own API and your own identity provider respectively; nothing about the
JSON REST connector itself depends on either being a Data Prism fixture
rather than your real infrastructure.
