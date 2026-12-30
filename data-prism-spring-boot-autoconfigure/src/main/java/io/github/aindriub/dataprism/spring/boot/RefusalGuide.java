package io.github.aindriub.dataprism.spring.boot;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * What an operator changes for each startup refusal code, and the block both failure analyzers print.
 * The block holds only this class's own text, the code and the core type's {@code where}: never a message.
 */
final class RefusalGuide {

    /** The site is not versioned: the anchor is the code's row in the index of docs/configuration.md. */
    private static final String PAGE = "https://aindriub.github.io/data-prism/configuration/#";

    record Hint(String place, String example) {}

    private static final Map<String, Hint> HINTS = hints();

    private RefusalGuide() {
    }

    static Optional<Hint> hint(String code) {
        return Optional.ofNullable(HINTS.get(code));
    }

    static Set<String> codes() {
        return HINTS.keySet();
    }

    static FailureAnalysis analysis(Throwable cause, String code, String where) {
        String description = "Data Prism refused to start: a required piece of deployment configuration is "
                + "missing, invalid, or unsafe.\n\nRefusal: " + cause.getClass().getSimpleName() + ": " + code
                + (where.isEmpty() ? "" : "\nWhere: " + where);
        Hint hint = HINTS.get(code);
        String action = hint == null
                ? String.format("Supply the configuration this refusal names. See the deployment contract in "
                        + "docs/configuration.md for what `%s` requires, and docs/quickstart.md for a "
                        + "runnable, fully-configured demo to compare against.", code)
                : "Set: " + hint.place() + "\nExample: " + hint.example()
                        + "\nRead: " + PAGE + code.toLowerCase(Locale.ROOT) + " (docs/configuration.md)"
                        + "\nFor a runnable, fully configured demo to compare against, see docs/quickstart.md.";
        return new FailureAnalysis(description, action, cause);
    }

    private static Map<String, Hint> hints() {
        Map<String, Hint> hints = new HashMap<>();
        transport(hints);
        security(hints);
        privacy(hints);
        sources(hints);
        links(hints);
        audit(hints);
        clustering(hints);
        oversight(hints);
        jsonSources(hints);
        return Map.copyOf(hints);
    }

    // Transport, correlation and the MCP surface.
    private static void transport(Map<String, Hint> hints) {
        property(hints, "INVALID_TRANSPORT", "dataprism.transport.mode", "dataprism.transport.mode: http");
        property(hints, "STDIO_DEVELOPMENT_ONLY", "dataprism.transport.mode", "dataprism.transport.mode: http");
        property(hints, "FIXTURE_DEVELOPMENT_STDIO_ONLY",
                "dataprism.transport.fixture-development",
                "dataprism.transport.fixture-development: false");
        property(hints, "STDIO_TRANSPORT_UNSUPPORTED",
                "dataprism.transport.mode, with dataprism.transport.fixture-development false or removed: only "
                    + "stdio accepts it",
                "dataprism.transport: {mode: http, fixture-development: false}");
        property(hints, "STANDALONE_HTTP_ONLY",
                "dataprism.transport.mode and dataprism.transport.fixture-development",
                "dataprism.transport: {mode: http, fixture-development: false}");
        spring(hints, "MCP_TRANSPORT_UNAVAILABLE",
                "spring.main.web-application-type, with a servlet web starter on the classpath",
                "spring.main.web-application-type: servlet");
        property(hints, "INVALID_HTTP_PATH", "dataprism.transport.http.path", "dataprism.transport.http.path: /mcp");
        bean(hints, "MISSING_CALLER_CONTEXT_EXTRACTOR",
                "McpTransportContextExtractor<HttpServletRequest>",
                "return a non-null extractor from your McpTransportContextExtractor bean, or remove the bean");
        dependency(hints, "MISSING_MCP_SECURITY",
                "spring-boot-starter-oauth2-resource-server, with McpSecurityWiring not excluded",
                "org.springframework.boot:spring-boot-starter-oauth2-resource-server");
        property(hints, "INVALID_CORRELATION_HEADER",
                "dataprism.correlation.inbound.header, dataprism.correlation.outbound.header or the "
                    + "json-sources key correlation-header: the one that is not an HTTP header name, or that names a "
                    + "header such as Authorization, Cookie or Host",
                "dataprism.correlation.outbound.header: X-Correlation-Id");
        property(hints, "INVALID_CORRELATION_FORMAT",
                "dataprism.correlation.inbound.format",
                "dataprism.correlation.inbound.format: opaque");
        property(hints, "CORRELATION_PATTERN_NOT_APPLICABLE",
                "dataprism.correlation.inbound.pattern, which dataprism.correlation.inbound.format: "
                    + "traceparent does not use: remove it",
                "remove dataprism.correlation.inbound.pattern");
        property(hints, "INVALID_CORRELATION_PATTERN",
                "dataprism.correlation.inbound.pattern",
                "dataprism.correlation.inbound.pattern: '[A-Za-z0-9-]{8,64}'");
        property(hints, "CORRELATION_REQUIRED_WITHOUT_HEADER",
                "dataprism.correlation.inbound.header",
                "dataprism.correlation.inbound.header: X-Correlation-Id");
        property(hints, "CORRELATION_REQUIRES_HTTP_TRANSPORT",
                "dataprism.transport.mode, with dataprism.transport.fixture-development false or removed: "
                    + "dataprism.correlation.inbound.required needs http",
                "dataprism.transport: {mode: http, fixture-development: false}");
        property(hints, "INVALID_CORRELATION_MDC_KEY",
                "dataprism.correlation.mdc-key",
                "dataprism.correlation.mdc-key: upstreamRequestId");
        property(hints, "CORRELATION_MDC_KEY_RESERVED",
                "dataprism.correlation.mdc-key",
                "dataprism.correlation.mdc-key: upstreamRequestId");
        property(hints, "CORRELATION_MDC_KEY_WITHOUT_HEADER",
                "dataprism.correlation.inbound.header",
                "dataprism.correlation.inbound.header: X-Correlation-Id");
    }

    // JWT, callers and authorisation.
    private static void security(Map<String, Hint> hints) {
        property(hints, "MISSING_JWT_ISSUER",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri: https://issuer.example");
        property(hints, "MISSING_JWT_AUDIENCE",
                "spring.security.oauth2.resourceserver.jwt.audiences",
                "spring.security.oauth2.resourceserver.jwt.audiences: data-prism");
        property(hints, "INVALID_JWT_LOCATION",
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri, or with it unset "
                    + "spring.security.oauth2.resourceserver.jwt.issuer-uri",
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri: https://issuer.example/jwks");
        property(hints, "JWT_DISCOVERY_FAILED",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri, or set "
                    + "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri: https://issuer.example/jwks");
        property(hints, "JWT_SETTINGS_MOVED",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri, .jwk-set-uri and .audiences in place of "
                    + "any key under dataprism.security.jwt: remove those keys",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri: https://issuer.example # and remove "
                    + "every key under dataprism.security.jwt");
        spring(hints, "JWT_SETTINGS_UNSUPPORTED",
                "spring.security.oauth2.resourceserver.jwt.jws-algorithms or "
                    + "spring.security.oauth2.resourceserver.jwt.public-key-location, or a JwtDecoder bean of your "
                    + "own, which then has to check issuer, audience and expiry itself",
                "remove spring.security.oauth2.resourceserver.jwt.jws-algorithms and "
                    + "spring.security.oauth2.resourceserver.jwt.public-key-location");
        property(hints, "MISSING_CALLER_CLAIM",
                "dataprism.security.caller-claims.principal, .roles and .investigation",
                "dataprism.security.caller-claims: {principal: sub, roles: roles, investigation: case_id}");
        property(hints, "DUPLICATE_CALLER_CLAIM",
                "dataprism.security.caller-claims.principal, .roles and .investigation: three different claims",
                "dataprism.security.caller-claims: {principal: sub, roles: roles, investigation: case_id}");
        property(hints, "RESERVED_CALLER_CLAIM",
                "dataprism.security.caller-claims.principal, .roles and .investigation",
                "dataprism.security.caller-claims: {principal: sub, roles: roles, investigation: case_id}");
        property(hints, "MISSING_ROLE_POLICY",
                "dataprism.security-policy.roles",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT");
        property(hints, "BLANK_ROLE",
                "dataprism.security-policy.roles: the entry with no name. Name it or remove it",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT # in place of the entry with "
                    + "no name");
        property(hints, "EMPTY_ROLE_CAPABILITIES",
                "dataprism.security-policy.roles.<role>: list what the role may do. A role that may do nothing "
                    + "is removed instead",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT");
        property(hints, "UNKNOWN_CAPABILITY",
                "dataprism.security-policy.roles.<role>, with only GET_ENTITY_CONTEXT, COMPARE_ENTITY_SOURCES, "
                    + "FOLLOW, LIST_SOURCES, DESCRIBE_SOURCE, DESCRIBE_ENTITY_MODEL, GET_ENTITY_CONTEXTS, "
                    + "FOLLOW_BULK or EXPOSE_SOURCE_NAMES. Grant "
                    + "only what the role needs; the last can show it real source names",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT");
        property(hints, "MISSING_ROLE_SOURCES",
                "dataprism.security-policy.role-sources.<role>: every role in dataprism.security-policy.roles "
                    + "with a capability other than EXPOSE_SOURCE_NAMES names the sources it may use. A source "
                    + "that no pattern matches is denied; \"*\" grants every source, which keeps the 0.8 behaviour",
                "dataprism.security-policy.role-sources.investigator: customer # a registered source name, "
                    + "or \"*\" for every source");
        property(hints, "INVALID_SOURCE_ROLE",
                "dataprism.security-policy.role-sources.<role>: <role> is one of dataprism.security-policy.roles "
                    + "with a capability other than EXPOSE_SOURCE_NAMES. Correct the name or remove the entry",
                "dataprism.security-policy.role-sources.investigator: customer # under a role that calls a tool");
        property(hints, "INVALID_SOURCE_PATTERN",
                "dataprism.security-policy.role-sources.<role>: each entry is a source name, a name prefix ending "
                    + "in one *, or * alone. Case matters and nothing is trimmed",
                "dataprism.security-policy.role-sources.investigator: customer,crm-*");
        property(hints, "EMPTY_PURPOSE_LIST",
                "dataprism.security-policy.purposes",
                "dataprism.security-policy.purposes: investigation");
        property(hints, "BLANK_PURPOSE",
                "dataprism.security-policy.purposes",
                "dataprism.security-policy.purposes: investigation");
        property(hints, "UNSUPPORTED_CASE_AUTHORISATION",
                "dataprism.security-policy.case-authorisation: remove it and declare a CaseAuthorizer bean. "
                    + "Its only value, token-trusted, is for development: it drops the check that the caller is "
                    + "assigned to the case",
                "remove dataprism.security-policy.case-authorisation and declare a CaseAuthorizer @Bean");
        property(hints, "CASE_AUTHORISATION_CONFLICT",
                "dataprism.security-policy.case-authorisation and the CaseAuthorizer bean: keep the bean. The "
                    + "setting drops the check that the caller is assigned to the case",
                "remove dataprism.security-policy.case-authorisation to use your bean");
        bean(hints, "MISSING_CASE_AUTHORIZER",
                "CaseAuthorizer, which checks that the caller is assigned to the case. "
                    + "dataprism.security-policy.case-authorisation: token-trusted starts without one, but is for "
                    + "development: it drops that check",
                "a CaseAuthorizer @Bean whose isAuthorised returns true only for a caller assigned to the case");
        bean(hints, "CASE_AUTHORIZER_BYPASSED",
                "CaseAuthorizer and ScopeResolver",
                "make the CaseAuthorizer a singleton and pass that bean to your ScopeResolver, or remove your "
                    + "ScopeResolver");
        property(hints, "UNSUPPORTED_CLIENT_ALLOWLIST",
                "dataprism.security-policy.allowed-clients, to restrict clients, in place of "
                    + "dataprism.security-policy.client-allowlist. The only value client-allowlist accepts is "
                    + "unrestricted, which opens the server to every client",
                "dataprism.security-policy.allowed-clients: support-agent # and remove "
                    + "dataprism.security-policy.client-allowlist");
        property(hints, "CLIENT_ALLOWLIST_CONFLICT",
                "dataprism.security-policy.allowed-clients, dataprism.security-policy.client-allowlist and the "
                    + "ClientAllowlist bean: keep one, but not client-allowlist: unrestricted, which opens the "
                    + "server to every client",
                "remove dataprism.security-policy.client-allowlist, and "
                    + "dataprism.security-policy.allowed-clients too if you have a ClientAllowlist bean");
        property(hints, "EMPTY_CLIENT_ALLOWLIST",
                "dataprism.security-policy.allowed-clients",
                "dataprism.security-policy.allowed-clients: support-agent");
        property(hints, "BLANK_ALLOWED_CLIENT",
                "dataprism.security-policy.allowed-clients",
                "dataprism.security-policy.allowed-clients: support-agent");
        bean(hints, "MISSING_CLIENT_ALLOWLIST",
                "ClientAllowlist, or dataprism.security-policy.allowed-clients. "
                    + "dataprism.security-policy.client-allowlist: unrestricted also starts, but opens the server to "
                    + "every client",
                "dataprism.security-policy.allowed-clients: support-agent");
        bean(hints, "CLIENT_ALLOWLIST_BYPASSED",
                "ClientAllowlist and AuthorizationService",
                "make the ClientAllowlist a singleton and pass that bean to your AuthorizationService, or remove "
                    + "your AuthorizationService");
        bean(hints, "FORBIDDEN_PRIVACY_OVERRIDE",
                "an application bean of a framework-owned type: PrivacyPolicyResolver, RequestLimits, "
                    + "SourceCatalog, SourceVisibility, OrchestrationOptions, CatalogQueries, LinkKeys, LinkCodec, "
                    + "LinkAttemptGate, ToolAdmission, OversightPolicy or the link wiring",
                "remove that bean from the application context");
    }

    // Privacy, keys and models.
    private static void privacy(Map<String, Hint> hints) {
        property(hints, "MISSING_PRIVACY_PROFILE",
                "dataprism.privacy.profile: STRICT or DEFAULT, in capitals. DEFAULT gives personal data and "
                    + "addresses synthetic values that can be linked within a scope; STRICT redacts them",
                "dataprism.privacy.profile: STRICT");
        property(hints, "UNKNOWN_PRIVACY_PROFILE",
                "dataprism.privacy.profile: STRICT or DEFAULT, in capitals. DEFAULT gives personal data and "
                    + "addresses synthetic values that can be linked within a scope; STRICT redacts them",
                "dataprism.privacy.profile: STRICT");
        sourceCode(hints, "SPECIAL_CATEGORY_EXPOSED",
                "a privacy profile YAML your application loads",
                "action: REDACT");
        property(hints, "INVALID_SCOPE_LIFETIME",
                "dataprism.privacy.scope-lifetime",
                "dataprism.privacy.scope-lifetime: 8h");
        property(hints, "UNSUPPORTED_LOCALE", "dataprism.privacy.locale", "dataprism.privacy.locale: neutral");
        property(hints, "MISSING_HMAC_KEY_REFERENCE",
                "dataprism.privacy.hmac-key.key-id, with exactly one of "
                    + "dataprism.privacy.hmac-key.environment-variable and "
                    + "dataprism.privacy.hmac-key.provider-reference",
                "dataprism.privacy.hmac-key: {key-id: privacy1, environment-variable: DATAPRISM_HMAC_KEY} # "
                    + "and no provider-reference beside it");
        property(hints, "LITERAL_SECRET_FORBIDDEN",
                "dataprism.privacy.hmac-key.value, dataprism.hazelcast.security.cluster-key.value (also .next.value "
                    + "and .previous.value) or dataprism.hazelcast.security.name-key.value: remove it and reference the "
                    + "key with .environment-variable or .provider-reference",
                "dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY");
        bean(hints, "MISSING_KEY_PROVIDER",
                "HmacKeyReferenceResolver, for any key reference: dataprism.privacy.hmac-key, "
                    + "dataprism.audit.hmac-key, dataprism.audit.retired-hmac-keys.<key-id>, "
                    + "dataprism.hazelcast.security.cluster-key (also .next and .previous), "
                    + "dataprism.hazelcast.security.name-key or dataprism.links.keys.<key-id>. A provider-reference needs "
                    + "a bean that overrides resolveProviderReference; the packaged server reads environment-variable "
                    + "only, so there use that in its place",
                "an HmacKeyReferenceResolver @Bean that overrides resolve and resolveProviderReference");
        property(hints, "HMAC_KEY_UNRESOLVED",
                "dataprism.privacy.hmac-key.environment-variable, whose variable must be set for the server "
                    + "process, or dataprism.privacy.hmac-key.provider-reference, which your "
                    + "HmacKeyReferenceResolver bean must resolve",
                "dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY # and set that variable");
        property(hints, "HMAC_KEY_WEAK",
                "the key named by dataprism.privacy.hmac-key.environment-variable or "
                    + "dataprism.privacy.hmac-key.provider-reference",
                "dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY # holding at least 32 random "
                    + "bytes");
        property(hints, "UNSUPPORTED_IDENTITY_RESOLVER",
                "dataprism.identity.resolver, whose only value is pass-through: one key for every source, so set it "
                    + "only if that is right for all of them. For a resolver of your own, remove it and declare an "
                    + "IdentityResolver bean",
                "remove dataprism.identity.resolver and declare your IdentityResolver @Bean with the return type "
                    + "IdentityResolver");
        bean(hints, "MISSING_IDENTITY_RESOLVER",
                "IdentityResolver, declared with a type that names IdentityResolver (a @Bean method that returns "
                    + "Object is not seen). dataprism.identity.resolver: pass-through accepts one key for every source, so "
                    + "set it only if that is right for all of them. With no source configured, configure one",
                "a @Bean method with the return type IdentityResolver");
        property(hints, "MODEL_DESCRIPTOR_FILE_NOT_FOUND",
                "dataprism.privacy.descriptor-file: the plain path of a file that exists, with no file: or "
                    + "classpath: before it",
                "dataprism.privacy.descriptor-file: /etc/dataprism/models.yaml");
        property(hints, "MODEL_DESCRIPTOR_FILE_UNREADABLE",
                "dataprism.privacy.descriptor-file: a file, not a directory, that the server user may read",
                "dataprism.privacy.descriptor-file: /etc/dataprism/models.yaml");
        property(hints, "INVALID_MODEL_DESCRIPTOR_FILE",
                "the models and other content of the file named by dataprism.privacy.descriptor-file",
                "models: {com.example.Customer: {fields: {note: {classifications: PII}}}}");
        property(hints, "UNSAFE_MODEL_DESCRIPTOR_UNDECLARED_FIELDS",
                "undeclaredFields in the file named by dataprism.privacy.descriptor-file",
                "undeclaredFields: PROFILE_DEFAULT");
        bean(hints, "MODEL_DESCRIPTOR_RESOLVER_REPLACED",
                "FieldMetadataResolver or JsonTreeScrubbingEngine, your own, which replaces what is built from "
                    + "dataprism.privacy.descriptor-file. Removing that property instead drops the classification the file "
                    + "adds",
                "remove your FieldMetadataResolver or JsonTreeScrubbingEngine bean");
        sourceCode(hints, "INVALID_CHAINABLE_FIELD",
                "@Chainable on a model component, the descriptor file, or the json-sources keys chainable and "
                    + "keyNamespace. Only an identifier may be chainable, and in a json-sources file only the "
                    + "subject field, when every name in its path is only letters, digits and _ and starts with no "
                    + "digit; otherwise remove chainable and keyNamespace. The two go together, and keyNamespace is "
                    + "[a-z][a-z0-9-]{0,31}",
                "{identifier: true, chainable: true, keyNamespace: customer} # the subject field");
        sourceCode(hints, "SOURCE_MODEL_NOT_A_RECORD",
                "the response model of the source, and every type inside it",
                "public record Customer(String customerId) {}");
        sourceCode(hints, "SOURCE_MODEL_GENERIC",
                "the response model of the source",
                "public record Orders(List<Order> orders) {} // no type parameter of your own");
        sourceCode(hints, "SOURCE_MODEL_MAP_OF_RECORD",
                "a Map component of the source model, to be a List",
                "List<Order> orders");
        sourceCode(hints, "SOURCE_MODEL_NESTED_COLLECTION_OF_RECORD",
                "a nested collection or array in the source model, to be a single List",
                "List<Order> orders");
        sourceCode(hints, "SOURCE_MODEL_JACKSON_ANNOTATION",
                "the Jackson annotation on the source model. It is no way to hide a value: to keep one out, "
                    + "remove its component",
                "remove it, or use one that only affects reading, such as @JsonAlias");
        sourceCode(hints, "SOURCE_MODEL_NOT_READABLE",
                "the module-info.java of the model's module",
                "opens com.example.model;");
    }

    // Sources and the catalog.
    private static void sources(Map<String, Hint> hints) {
        property(hints, "MISSING_SOURCE_ADAPTER",
                "dataprism.sources.<name> with a DataSourceAdapter bean of that name, or "
                    + "dataprism.json-sources.config-location",
                "dataprism.json-sources.config-location: file:/etc/dataprism/sources.yaml");
        bean(hints, "UNRESOLVED_SOURCE_ADAPTER",
                "DataSourceAdapter, one for every name under dataprism.sources",
                "a DataSourceAdapter bean whose sourceName() is the name under dataprism.sources, such as customer");
        property(hints, "UNREVIEWED_SOURCE_ADAPTER",
                "dataprism.sources.<name>, named after the sourceName() of the DataSourceAdapter bean. The "
                    + "entry states that you reviewed that adapter, which the server cannot check; if you did not, "
                    + "remove the bean",
                "dataprism.sources: {customer: {base-url: https://api.example.invalid, timeout: 2s}}");
        property(hints, "BLANK_SOURCE_NAME",
                "dataprism.sources.<name>: the entry with no name. Name it or remove it",
                "dataprism.sources: {customer: {base-url: https://api.example.invalid, timeout: 2s}} # in "
                    + "place of the entry with no name");
        property(hints, "INVALID_SOURCE",
                "dataprism.sources.<name>",
                "dataprism.sources: {customer: {base-url: https://api.example.invalid, timeout: 2s}}");
        sourceCode(hints, "INVALID_SOURCE_NAME",
                "the name of @DataPrismSource, the value DataSourceAdapter.sourceName() returns, or an entry's key "
                    + "under json-sources",
                "customer-records");
        property(hints, "INVALID_SOURCE_URL",
                "dataprism.sources.<name>.base-url",
                "dataprism.sources.customer.base-url: https://api.example.invalid");
        property(hints, "INVALID_SOURCE_TIMEOUT",
                "dataprism.sources.<name>.timeout",
                "dataprism.sources.customer.timeout: 2s");
        property(hints, "INVALID_SOURCE_MTLS",
                "dataprism.sources.<name>.mtls.key-reference and dataprism.sources.<name>.mtls.trust-reference: set "
                    + "both, or neither. Data Prism does not read them and gives the source no client certificate; "
                    + "only an adapter of your own can act on them",
                "dataprism.sources: {customer: {mtls: {key-reference: CUSTOMER_MTLS_KEY_REF, trust-reference: CUSTOMER_MTLS_TRUST_REF}}}");
        property(hints, "INVALID_SOURCE_CREDENTIAL_REFERENCE",
                "dataprism.sources.<name>.service-credential-reference",
                "dataprism.sources.customer.service-credential-reference: CUSTOMER_CREDENTIAL_REF");
        property(hints, "UNSUPPORTED_SOURCE_SETTING",
                "dataprism.sources.<name>.mtls.key-reference, dataprism.sources.<name>.mtls.trust-reference "
                    + "and dataprism.sources.<name>.service-credential-reference of a declared source, which nothing "
                    + "reads: remove them. A source that needs one takes a DataSourceAdapter bean of your own",
                "remove the mtls block and service-credential-reference of that entry under dataprism.sources");
        sourceCode(hints, "SOURCE_HEADER_NOT_ALLOWED",
                "the headers of the @DataPrismSource interface: only Accept, Accept-Language, Content-Type, "
                    + "User-Agent, X-Client-Name, X-Client-Version, Api-Version and X-Api-Version, with no "
                    + "credential in them; or the name of its @RequestHeader subject, which must end in -Id and name "
                    + "no credential",
                "headers = \"Accept=application/json\"");
        sourceCode(hints, "INVALID_DECLARED_SOURCE",
                "the @DataPrismSource type: an @LlmExposedModel record with a relative path holding one {subject} "
                    + "segment, or an HTTP interface, with no path, with one exchange method returning such a record and "
                    + "taking the subject id; no host in its url, and each name answered once. After the source name, "
                    + "Where: can name a part. url or base-url: no . or .. segment, and the url starts with /. "
                    + "@PathVariable: the url holds its {name} before any #. @RequestParam Content-Type: a form is "
                    + "application/x-www-form-urlencoded with no parameter. @RequestBody Content-Type: text/plain for a "
                    + "String; for a record one value, not in US-ASCII. @RequestBody constructor: it accepts any String. "
                    + "startup probe: accept and contentType are media types, the url has no other {variable}, and a "
                    + "converter can write the record as its contentType, such as application/json",
                "@DataPrismSource(name = \"customers\", path = \"/customers/{subject}\") on an @LlmExposedModel "
                    + "record");
        jsonKey(hints, "INVALID_SOURCE_DESCRIPTION",
                "description of a json-sources entry, or description() of your DataSourceAdapter. "
                    + "alias-description and real-description differ; each is one line, not blank, of at most 240 "
                    + "letters, digits and plain punctuation, with no URL, host name or personal data. entity-types: "
                    + "[A-Za-z][A-Za-z0-9_-]{0,63}. input-keys: at most 8, [a-z][a-z0-9-]{0,31}. namespace-types: "
                    + "input key to entity type. cost: low, medium or high. freshness: live, near_live, hourly, daily "
                    + "or periodic. No duplicates",
                "alias-description: Reference entries");
        jsonKey(hints, "SOURCE_DESCRIPTION_LEAKS_NAME",
                "description.alias-description and real-description of a json-sources entry, or of your adapter's "
                    + "description(): neither may name another source; alias-description also not this source, its "
                    + "adapter class or its host",
                "alias-description: Reference entries");
        property(hints, "INVALID_CATALOG_SETTING",
                "dataprism.catalog.unselected-source-limit (positive, no more than "
                    + "dataprism.limits.max-sources) or dataprism.catalog.real-names-scopes (each a scope id, or a "
                    + "prefix ending in one *; a scope that matches can be shown real source names)",
                "dataprism.catalog.unselected-source-limit: 1 # no more than dataprism.limits.max-sources");
        property(hints, "UNKNOWN_SOURCE_PATTERN",
                "dataprism.security-policy.role-sources.<role>: a full name must be a registered source. Correct "
                    + "it, remove it, or use a prefix ending in one * for a source that comes later",
                "dataprism.security-policy.role-sources.investigator: customer # a registered source name");
        property(hints, "MISSING_PAGING_KEY",
                "dataprism.links.key-id with dataprism.links.keys.<key-id>.environment-variable",
                "dataprism.links.key-id: link1");
        property(hints, "INVALID_PAGING_SETTING",
                "dataprism.paging.lifetime (positive and, while links are enabled, no longer than "
                    + "dataprism.links.lifetime), dataprism.paging.list-sources.page-size (positive, no more than "
                    + "max-page-size) or dataprism.paging.list-sources.max-page-size (1 to 65535)",
                "dataprism.paging.lifetime: PT1M # no longer than dataprism.links.lifetime");
        property(hints, "INVALID_REQUEST_LIMITS",
                "dataprism.limits.max-sources, dataprism.limits.max-records, "
                    + "dataprism.limits.max-response-size, dataprism.limits.max-concurrency, "
                    + "dataprism.limits.scope-read-budget, dataprism.limits.scope-total-read-budget, "
                    + "dataprism.limits.per-source-timeout, dataprism.limits.request-timeout, "
                    + "dataprism.limits.max-records-per-source (at least 2, at most max-records) or "
                    + "dataprism.limits.max-source-response-size (at most max-response-size): each positive, "
                    + "max-response-size below 2GB, and request-timeout not shorter than per-source-timeout. Where "
                    + "the data-prism auto-configuration is excluded, remove every dataprism.limits setting",
                "dataprism.limits: {per-source-timeout: 3s, request-timeout: 10s}");
        property(hints, "INVALID_BATCH_SETTING",
                "dataprism.batch.default-size (positive, at most dataprism.batch.ceiling), "
                    + "dataprism.batch.ceiling (positive), dataprism.batch.scope-sizes (each a scope pattern, = and "
                    + "a size at most the ceiling), dataprism.batch.max-response-size (at least "
                    + "dataprism.limits.max-response-size, below 2GB) or dataprism.batch.deadline (at least "
                    + "dataprism.limits.per-source-timeout)",
                "dataprism.batch.default-size: 16 # a whole number, at most dataprism.batch.ceiling");
        property(hints, "INVALID_BULK_SETTING",
                "dataprism.bulk.max-links (positive), dataprism.bulk.max-exception-links (positive, at most "
                    + "dataprism.bulk.max-links) or dataprism.bulk.deadline (at least "
                    + "dataprism.limits.per-source-timeout)",
                "dataprism.bulk.max-links: 100");
    }

    // Links and key resolvers.
    private static void links(Map<String, Hint> hints) {
        property(hints, "LINK_KEY_UNRESOLVED",
                "dataprism.links.key-id, which must name an entry of dataprism.links.keys.<key-id>, and in "
                    + "each entry exactly one of .environment-variable and .provider-reference: the variable that "
                    + "environment-variable names must be set for the server process; a provider-reference needs an "
                    + "HmacKeyReferenceResolver bean that reads it",
                "dataprism.links: {key-id: link1, keys: {link1: {environment-variable: DATAPRISM_LINK_KEY}}} # "
                    + "and set that variable");
        property(hints, "LINK_KEY_WEAK",
                "the key named by dataprism.links.keys.<key-id>.environment-variable or .provider-reference",
                "dataprism.links.keys.link1.environment-variable: DATAPRISM_LINK_KEY # holding at least 32 random "
                    + "bytes");
        property(hints, "LINK_KEY_SHARED",
                "dataprism.links.key-id and dataprism.links.keys.<key-id>: no entry may have the id or the key "
                    + "of dataprism.privacy.hmac-key. Rename or replace the one that does",
                "dataprism.links: {key-id: link1, keys: {link1: {environment-variable: DATAPRISM_LINK_KEY}}} # "
                    + "a key of its own, not the pseudonymisation key");
        property(hints, "INVALID_LINK_LIFETIME", "dataprism.links.lifetime", "dataprism.links.lifetime: PT15M");
        property(hints, "INVALID_LINK_LIMIT",
                "dataprism.links.key-id (1 to 16 letters, digits, _ and -), .max-per-response (1 to 500), "
                    + ".max-length (616 to 4096), .invalid-attempt-limit (positive), .invalid-attempt-window (a "
                    + "positive duration) or .clock-skew (0 to PT30S)",
                "dataprism.links.max-per-response: 100");
        bean(hints, "MISSING_SHARED_LINK_LIMITER",
                "ClusterWideLinkAttemptLimiter, for a limiter whose failed-attempt count every member shares. "
                    + "The type asserts that and the server cannot check it: with a count per member, a caller gets "
                    + "the limit again on each",
                "declare your shared limiter @Bean with the return type ClusterWideLinkAttemptLimiter");
        property(hints, "FOLLOW_NOT_APPROVAL_GATED",
                "dataprism.oversight.approval-required-tools: add follow, and follow_bulk where a role has "
                    + "FOLLOW_BULK, and keep the tools it lists. A tool left out runs without approval",
                "dataprism.oversight.approval-required-tools: get_entity_context, follow, follow_bulk # your own "
                    + "list, with follow and follow_bulk added");
        bean(hints, "INVALID_KEY_RESOLVER",
                "KeyResolver",
                "name() returns a lower-case name such as crm-to-billing, with from() and to() different");
        bean(hints, "DUPLICATE_KEY_RESOLVER",
                "KeyResolver",
                "keep one bean per (from, to) pair, each with its own name()");
        property(hints, "INVALID_KEY_RESOLVER_SETTING",
                "dataprism.key-resolvers.max-targets (1 to 16), .timeout (a positive duration) or .budget-cost "
                    + "(a positive whole number)",
                "dataprism.key-resolvers.max-targets: 4");
    }

    // Audit and metrics.
    private static void audit(Map<String, Hint> hints) {
        property(hints, "MISSING_AUDIT_SINK",
                "dataprism.audit.sink: hash-chained, slf4j or approved-sink. hash-chained writes a "
                    + "tamper-evident chain and needs dataprism.audit.file-path or dataprism.audit.directory; slf4j "
                    + "writes log lines with no chain; approved-sink is your own AuditSink bean",
                "dataprism.audit: {sink: hash-chained, file-path: /var/log/dataprism/audit.log}");
        property(hints, "UNKNOWN_AUDIT_SINK",
                "dataprism.audit.sink: hash-chained, slf4j or approved-sink. hash-chained writes a "
                    + "tamper-evident chain and needs dataprism.audit.file-path or dataprism.audit.directory; slf4j "
                    + "writes log lines with no chain; approved-sink is your own AuditSink bean",
                "dataprism.audit: {sink: hash-chained, file-path: /var/log/dataprism/audit.log}");
        bean(hints, "AUDIT_SINK_BEAN_REQUIRED",
                "AuditSink, which dataprism.audit.sink: approved-sink needs. With none of your own, "
                    + "dataprism.audit.sink: hash-chained with dataprism.audit.file-path writes a tamper-evident "
                    + "chain; slf4j writes none",
                "declare an AuditSink @Bean");
        property(hints, "MISSING_AUDIT_WRITER",
                "dataprism.audit.writer-id or spring.application.name",
                "dataprism.audit.writer-id: data-prism-1");
        property(hints, "INVALID_AUDIT_WRITER", "dataprism.audit.writer-id", "dataprism.audit.writer-id: data-prism-1");
        property(hints, "INVALID_AUDIT_REFERENCE",
                "dataprism.audit.credential-reference: refused if set, Data Prism does not read it",
                "remove dataprism.audit.credential-reference");
        property(hints, "MISSING_AUDIT_FILE_PATH",
                "dataprism.audit.file-path or dataprism.audit.directory",
                "dataprism.audit.file-path: /var/log/dataprism/audit.log");
        property(hints, "AMBIGUOUS_AUDIT_LOCATION",
                "dataprism.audit.directory and dataprism.audit.file-path: keep one",
                "remove dataprism.audit.file-path");
        property(hints, "AUDIT_SINK_FILE_UNUSABLE",
                "dataprism.audit.file-path or dataprism.audit.directory: a path the server user may write to. "
                    + "The directory that holds file-path must exist",
                "dataprism.audit.file-path: /var/log/dataprism/audit.log");
        property(hints, "RETENTION_REQUIRES_CHECKPOINT",
                "dataprism.audit.checkpoint.file-path, which dataprism.audit.directory needs: a file outside "
                    + "that directory",
                "dataprism.audit.checkpoint.file-path: /var/lib/dataprism-checkpoints/checkpoints.log");
        property(hints, "AUDIT_CHECKPOINT_SAME_AS_AUDIT_FILE",
                "dataprism.audit.checkpoint.file-path: neither the file of dataprism.audit.file-path nor "
                    + "inside dataprism.audit.directory",
                "dataprism.audit.checkpoint.file-path: /var/lib/dataprism-checkpoints/checkpoints.log # "
                    + "outside dataprism.audit.directory");
        property(hints, "AUDIT_CHECKPOINT_FILE_UNUSABLE",
                "dataprism.audit.checkpoint.file-path: a file the server user may write to, in a directory "
                    + "that exists",
                "dataprism.audit.checkpoint.file-path: /var/lib/dataprism/checkpoints.log");
        property(hints, "INVALID_AUDIT_CHECKPOINT_INTERVAL",
                "dataprism.audit.checkpoint.interval",
                "dataprism.audit.checkpoint.interval: PT5M");
        property(hints, "AUDIT_RETENTION_BELOW_MINIMUM",
                "dataprism.audit.retention, at least P6M. dataprism.audit.retention-override: true accepts a shorter "
                    + "period, which EU AI Act Art. 19 allows only under Union or national law",
                "dataprism.audit.retention: P6M");
        property(hints, "AUDIT_SEGMENT_SIZE_REQUIRES_DIRECTORY",
                "dataprism.audit.directory, which dataprism.audit.segment-max-size needs, in place of "
                    + "dataprism.audit.file-path and with dataprism.audit.checkpoint.file-path outside it",
                "dataprism.audit: {directory: /var/log/dataprism/audit, checkpoint: {file-path: "
                    + "/var/lib/dataprism-checkpoints/checkpoints.log}} # and remove dataprism.audit.file-path");
        property(hints, "INVALID_AUDIT_SEGMENT_SIZE",
                "dataprism.audit.segment-max-size",
                "dataprism.audit.segment-max-size: 64MB");
        property(hints, "INVALID_AUDIT_LISTENER_QUEUE_CAPACITY",
                "dataprism.audit.listeners.queue-capacity",
                "dataprism.audit.listeners.queue-capacity: 1024");
        bean(hints, "AUDIT_RECORDER_REPLACED_WITH_HMAC_KEY",
                "AuditRecorder, or dataprism.audit.hmac-key: keep one. Without the key, whoever can write the "
                    + "audit file can rebuild its chain",
                "remove your AuditRecorder bean");
        bean(hints, "AUDIT_EVENT_LISTENERS_NOT_REPLACEABLE",
                "AuditEventListeners",
                "declare AuditEventListener beans and remove your AuditEventListeners bean");
        property(hints, "INVALID_AUDIT_ENTITY_TYPE",
                "dataprism.audit.entity-types",
                "dataprism.audit.entity-types: Customer, Order");
        property(hints, "UNKNOWN_AUDIT_FIELD",
                "dataprism.audit.output.field-names.<field>: the key that is not a field of the audit event, "
                    + "such as tool, clientId or principalId. Rename it or remove it",
                "dataprism.audit.output.field-names.tool: custom.action # in place of the unknown key");
        property(hints, "INVALID_AUDIT_FIELD_PATH",
                "dataprism.audit.output.field-names.<field>",
                "dataprism.audit.output.field-names.tool: custom.action");
        property(hints, "AUDIT_FIELD_MAPPING_CONFLICT",
                "dataprism.audit.output.field-names.<field> and dataprism.audit.output.routing: no two output "
                    + "paths may be equal, and none may be the start of another, as event is of event.dataset",
                "dataprism.audit.output.field-names.tool: custom.action");
        property(hints, "INVALID_AUDIT_FIELD_PRESET",
                "dataprism.audit.output.field-preset",
                "dataprism.audit.output.field-preset: ecs");
        property(hints, "INVALID_AUDIT_ROUTING_VALUE",
                "dataprism.audit.output.routing.event-dataset and .data-stream-dataset (a-z, 0-9, _ and .), "
                    + ".data-stream-namespace (a-z, 0-9 and _) or .data-stream-type (logs only), each at most 100 "
                    + "characters",
                "dataprism.audit.output.routing.data-stream-type: logs");
        property(hints, "AUDIT_JSON_REQUIRES_SEGMENTED_SINK",
                "dataprism.audit.sink: hash-chained and dataprism.audit.directory, which "
                    + "dataprism.audit.output.json-directory needs, in place of dataprism.audit.file-path and with "
                    + "dataprism.audit.checkpoint.file-path outside it",
                "dataprism.audit: {sink: hash-chained, directory: /var/log/dataprism/audit, checkpoint: "
                    + "{file-path: /var/lib/dataprism-checkpoints/checkpoints.log}} # and remove "
                    + "dataprism.audit.file-path");
        property(hints, "AUDIT_JSON_DIRECTORY_SAME_AS_AUDIT",
                "dataprism.audit.output.json-directory and dataprism.audit.directory: two directories, neither "
                    + "inside the other",
                "dataprism.audit.output.json-directory: /var/log/dataprism-audit-json # outside "
                    + "dataprism.audit.directory");
        property(hints, "AUDIT_JSON_DIRECTORY_UNUSABLE",
                "dataprism.audit.output.json-directory: a directory the server user may create and write to",
                "dataprism.audit.output.json-directory: /var/log/dataprism/audit-json");
        bean(hints, "AUDIT_JSON_PROJECTION_MISSING",
                "the framework's JSON audit projection, which your bean of the same name replaced",
                "remove your bean named dataPrismJsonAuditProjection");
        bean(hints, "AUDIT_JSON_PROJECTION_WITHOUT_BUILT_IN_SINK",
                "your AuditSink, or dataprism.audit.output.json-directory",
                "remove your AuditSink bean");
        property(hints, "AUDIT_HMAC_REQUIRES_HASH_CHAINED",
                "dataprism.audit.sink, with dataprism.audit.hmac-key or dataprism.audit.retired-hmac-keys",
                "dataprism.audit.sink: hash-chained");
        property(hints, "AUDIT_RETIRED_KEYS_REQUIRE_HMAC_KEY",
                "dataprism.audit.hmac-key.key-id, which is no id under dataprism.audit.retired-hmac-keys, and "
                    + "dataprism.audit.hmac-key.environment-variable or .provider-reference",
                "dataprism.audit.hmac-key: {key-id: audit2, environment-variable: DATAPRISM_AUDIT_KEY} # an id "
                    + "no retired key has");
        property(hints, "MISSING_AUDIT_HMAC_KEY_REFERENCE",
                "dataprism.audit.hmac-key.key-id, and exactly one of .environment-variable and "
                    + ".provider-reference, there and in every dataprism.audit.retired-hmac-keys.<key-id>",
                "dataprism.audit.hmac-key: {key-id: audit2, environment-variable: DATAPRISM_AUDIT_KEY} # and "
                    + "no provider-reference beside it");
        property(hints, "DUPLICATE_AUDIT_KEY_ID",
                "dataprism.audit.hmac-key.key-id, which must be no id under dataprism.audit.retired-hmac-keys. "
                    + "Give the new key a new id: a retired key keeps the id its records carry",
                "dataprism.audit.hmac-key.key-id: audit2 # an id no retired key has");
        property(hints, "AUDIT_HMAC_KEY_UNRESOLVED",
                "dataprism.audit.hmac-key or dataprism.audit.retired-hmac-keys.<key-id>: the variable that "
                    + "environment-variable names must be set for the server process; a provider-reference needs an "
                    + "HmacKeyReferenceResolver bean that reads it",
                "dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # and set that variable");
        property(hints, "AUDIT_HMAC_KEY_TOO_SHORT",
                "the key named under dataprism.audit.hmac-key or dataprism.audit.retired-hmac-keys.<key-id>",
                "dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # holding at least 32 random "
                    + "bytes");
        property(hints, "AUDIT_KEY_REUSES_PSEUDONYMISATION_KEY",
                "dataprism.audit.hmac-key or dataprism.audit.retired-hmac-keys.<key-id>: neither the reference "
                    + "nor the key of dataprism.privacy.hmac-key",
                "dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # a key of its own");
        property(hints, "MISSING_METRICS_SINK", "dataprism.metrics.sink", "dataprism.metrics.sink: micrometer");
        property(hints, "UNKNOWN_METRICS_SINK", "dataprism.metrics.sink", "dataprism.metrics.sink: micrometer");
        property(hints, "INVALID_METRICS_REFERENCE",
                "dataprism.metrics.registry-reference: refused if set, Data Prism does not read it",
                "remove dataprism.metrics.registry-reference");
        bean(hints, "MISSING_METRICS_BINDING",
                "MeterRegistry, or PrivacyMetrics",
                "add spring-boot-starter-actuator, or declare a PrivacyMetrics bean");
    }

    // Clustering.
    private static void clustering(Map<String, Hint> hints) {
        property(hints, "UNSUPPORTED_HAZELCAST_TOPOLOGY",
                "dataprism.hazelcast.topology: embedded for several replicas, or single-node for exactly one. "
                    + "single-node on several replicas keeps read budgets, pauses and approvals per replica, and "
                    + "nothing refuses that",
                "dataprism.hazelcast.topology: embedded # for exactly one replica, single-node");
        dependency(hints, "MISSING_SHARED_BUDGET", "data-prism-hazelcast", "io.github.aindriub:data-prism-hazelcast");
        property(hints, "MISSING_CLUSTER_NAME",
                "dataprism.hazelcast.cluster-name",
                "dataprism.hazelcast.cluster-name: dataprism-prod");
        property(hints, "RESERVED_CLUSTER_NAME",
                "dataprism.hazelcast.cluster-name",
                "dataprism.hazelcast.cluster-name: dataprism-prod");
        property(hints, "MISSING_CLUSTER_JOIN",
                "dataprism.hazelcast.join.mode: tcp-ip or kubernetes for several replicas, or none for exactly one "
                    + "member. none on several replicas keeps read budgets, pauses and approvals per replica, and nothing "
                    + "refuses that",
                "dataprism.hazelcast.join.mode: none # one member only; several replicas need tcp-ip or kubernetes");
        property(hints, "UNSUPPORTED_CLUSTER_JOIN",
                "dataprism.hazelcast.join.mode: tcp-ip or kubernetes for several replicas, or none for exactly one "
                    + "member. none on several replicas keeps read budgets, pauses and approvals per replica, and nothing "
                    + "refuses that",
                "dataprism.hazelcast.join.mode: none # one member only; several replicas need tcp-ip or kubernetes");
        property(hints, "INVALID_CLUSTER_MEMBERS",
                "dataprism.hazelcast.join.members, used only with dataprism.hazelcast.join.mode: tcp-ip. It must "
                    + "name every member, this one included: unless dataprism.hazelcast.approval-minimum-members is "
                    + "set, approvals take their majority from it, so with a member left out both sides of a split "
                    + "cluster can use the same approval. With any other mode, remove it",
                "dataprism.hazelcast.join.members: 10.0.0.1:5701, 10.0.0.2:5701, 10.0.0.3:5701 # list every member; "
                    + "with another mode, remove the setting");
        property(hints, "INVALID_KUBERNETES_JOIN",
                "dataprism.hazelcast.join.kubernetes.namespace with exactly one of .service-name and .service-dns, "
                    + "used only with dataprism.hazelcast.join.mode: kubernetes. With any other mode, remove them",
                "dataprism.hazelcast.join.kubernetes: {namespace: dataprism, service-name: data-prism} # for "
                    + "join.mode kubernetes, without service-dns; with another mode, remove these keys");
        property(hints, "MISSING_MEMBER_INTERFACE",
                "dataprism.hazelcast.member.interface",
                "dataprism.hazelcast.member.interface: 10.0.0.*");
        property(hints, "INVALID_CLUSTER_INTERFACE",
                "dataprism.hazelcast.member.interface, an IPv4 literal or wildcard pattern; with "
                    + "dataprism.hazelcast.join.mode: none, remove it. Also remove any hazelcast.socket bind-any or local "
                    + "address system property",
                "dataprism.hazelcast.member.interface: 10.0.0.* # with join.mode none, remove the setting instead");
        property(hints, "UNBOUNDED_MEMBER_INTERFACE",
                "dataprism.hazelcast.member.interface",
                "dataprism.hazelcast.member.interface: 10.0.0.*");
        property(hints, "INVALID_CLUSTER_PORT",
                "dataprism.hazelcast.member.port, 1 to 65535 and the same on every member. With "
                    + "dataprism.hazelcast.join.mode: kubernetes, also remove any other port that Hazelcast's discovery "
                    + "reads first: the system property hazelcast.kubernetes.service-port, or an environment variable "
                    + "of that name or named HAZELCAST_KUBERNETES_SERVICE_PORT. Kubernetes sets the last one itself "
                    + "when the namespace has a Service named hazelcast-kubernetes: rename that Service, or set "
                    + "enableServiceLinks: false in the pod spec",
                "dataprism.hazelcast.member.port: 5701 # if the port is already right, remove the override instead");
        property(hints, "CLUSTER_PORT_SHARED",
                "dataprism.hazelcast.member.port, 5701 by default: it must differ from server.port, "
                    + "management.server.port and dataprism.operator.port. Use the new port on every member and in "
                    + "dataprism.hazelcast.join.members. Or change the other port instead: if the member port moves, "
                    + "move the firewall or NetworkPolicy rule that isolates it too, because "
                    + "dataprism.hazelcast.trusted-network then speaks for the new port",
                "dataprism.hazelcast.member.port: 5702 # a port no other setting uses");
        property(hints, "MISSING_TRUSTED_NETWORK",
                "dataprism.hazelcast.trusted-network. true asserts that only Data Prism members can reach the member "
                    + "port (dataprism.hazelcast.member.port, 5701 by default), which the server cannot check: approvals "
                    + "and counters on that port are unsealed, so anyone else who can reach it can read and forge them. "
                    + "Restrict the port first; see docs/multiple-instances.md for Kubernetes",
                "dataprism.hazelcast.trusted-network: true # only if nothing but Data Prism members can reach the "
                    + "member port");
        property(hints, "INVALID_TRUSTED_RANGE",
                "dataprism.hazelcast.member.trusted-ranges: IPv4 CIDR blocks for a "
                    + "dataprism.hazelcast.member.interface outside 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16 and "
                    + "127.0.0.0/8. Each must be /24 or longer and cover the interface, and lets the unsealed member "
                    + "port listen on public addresses. For a private interface, remove the setting",
                "dataprism.hazelcast.member.trusted-ranges: 203.0.113.0/24 # for the interface 203.0.113.*; "
                    + "with a private one, remove the setting");
        property(hints, "PUBLIC_MEMBER_INTERFACE",
                "dataprism.hazelcast.member.interface, in 10.0.0.0/8, 172.16.0.0/12 or 192.168.0.0/16. Also "
                    + "remove any hazelcast.local address or hazelcast.socket bind-any system property. To stay on a "
                    + "public address takes dataprism.hazelcast.member.trusted-ranges and "
                    + "dataprism.hazelcast.trusted-network: true, which asserts that only Data Prism members can "
                    + "reach the member port: approvals and counters on it are unsealed, so anyone else who can "
                    + "reach it can read and forge them",
                "dataprism.hazelcast.member.interface: 10.0.0.*");
        property(hints, "CLUSTER_SETTINGS_IGNORED",
                "dataprism.hazelcast.topology: embedded, which cluster settings and a PrivacyCluster bean "
                    + "need; for exactly one replica, remove them instead. With dataprism.hazelcast.join.mode: none, "
                    + "remove dataprism.hazelcast.trusted-network and dataprism.hazelcast.member.trusted-ranges. "
                    + "Beside your own PrivacyCluster bean, remove the cluster-name, join, member, security, "
                    + "trusted-network, approval-minimum-members and approval-sweep-interval settings",
                "dataprism.hazelcast.topology: embedded # already embedded: remove the settings that have no "
                    + "effect");
        property(hints, "MISSING_CLUSTER_KEY",
                "dataprism.hazelcast.security.cluster-key (also .next and .previous when used) and "
                    + "dataprism.hazelcast.security.name-key: each a key-id with exactly one of environment-variable "
                    + "and provider-reference",
                "dataprism.hazelcast.security: {cluster-key: {key-id: cluster1, environment-variable: "
                    + "DATAPRISM_CLUSTER_KEY}, name-key: {key-id: name1, environment-variable: DATAPRISM_NAME_KEY}}");
        property(hints, "CLUSTER_KEY_UNRESOLVED",
                "dataprism.hazelcast.security.cluster-key (also .next and .previous): a key-id with no dot, "
                    + "and a key that resolves: the variable that environment-variable names must be set for the "
                    + "server process",
                "dataprism.hazelcast.security.cluster-key: {key-id: cluster1, environment-variable: "
                    + "DATAPRISM_CLUSTER_KEY} # and set that variable");
        property(hints, "CLUSTER_KEY_WEAK",
                "the key named under dataprism.hazelcast.security.cluster-key (also .next and .previous)",
                "dataprism.hazelcast.security.cluster-key.environment-variable: DATAPRISM_CLUSTER_KEY # holding at "
                    + "least 32 random bytes");
        property(hints, "CLUSTER_KEY_SHARED",
                "dataprism.hazelcast.security.cluster-key (also .next and .previous): neither the id nor the "
                    + "key of dataprism.privacy.hmac-key, dataprism.audit.hmac-key, "
                    + "dataprism.audit.retired-hmac-keys or dataprism.links.keys",
                "dataprism.hazelcast.security.cluster-key: {key-id: cluster2, environment-variable: "
                    + "DATAPRISM_CLUSTER_KEY} # a key of its own");
        property(hints, "NAME_KEY_UNRESOLVED",
                "dataprism.hazelcast.security.name-key: a key-id with no dot, and a key that resolves: the "
                    + "variable that environment-variable names must be set for the server process",
                "dataprism.hazelcast.security.name-key: {key-id: name1, environment-variable: "
                    + "DATAPRISM_NAME_KEY} # and set that variable");
        property(hints, "NAME_KEY_WEAK",
                "the key named under dataprism.hazelcast.security.name-key",
                "dataprism.hazelcast.security.name-key.environment-variable: DATAPRISM_NAME_KEY # holding at least "
                    + "32 random bytes");
        property(hints, "NAME_KEY_SHARED",
                "dataprism.hazelcast.security.name-key: neither the id nor the key of "
                    + "dataprism.hazelcast.security.cluster-key, dataprism.privacy.hmac-key, "
                    + "dataprism.audit.hmac-key, dataprism.audit.retired-hmac-keys or dataprism.links.keys",
                "dataprism.hazelcast.security.name-key: {key-id: name2, environment-variable: "
                    + "DATAPRISM_NAME_KEY} # a key of its own");
        property(hints, "DUPLICATE_CLUSTER_KEY_ID",
                "dataprism.hazelcast.security.cluster-key, .cluster-key.next, .cluster-key.previous and "
                    + "dataprism.hazelcast.security.name-key: each a different key-id. Rename the key you added "
                    + "last: one in use keeps its id on every member",
                "dataprism.hazelcast.security.name-key.key-id: name1 # or, if .next is the new one, its key-id");
        cluster(hints, "CLUSTER_KEY_MISMATCH",
                "give this member the running cluster's own key id and key as "
                    + "dataprism.hazelcast.security.cluster-key itself. To change the key instead is a full restart "
                    + "of every member, not a rolling one, and the cluster's state is lost",
                "dataprism.hazelcast.security.cluster-key: {key-id: cluster1, environment-variable: "
                    + "DATAPRISM_CLUSTER_KEY} # the running cluster's own id and key");
        sourceCode(hints, "CLUSTER_SETTINGS_MISMATCH",
                "every PrivacyCluster your application wraps over one Hazelcast instance",
                "wrap one instance with the same pause lease, clock skew tolerance and cluster keys");
        cluster(hints, "UNSEALED_CLUSTER_STATE",
                "stop every 0.7 member, then start the 0.8 members. Read counts, pauses and pending approvals "
                    + "are lost: set again every pause you still need",
                "a full restart of every member");
        cluster(hints, "LEGACY_OVERSIGHT_STATE",
                "restart every member of the cluster, which clears its state. That lifts every pause: set "
                    + "again those you still need",
                "a full restart of every member; a rolling upgrade is not supported");
        property(hints, "INVALID_HAZELCAST_TTL",
                "dataprism.hazelcast.identity-cache-ttl: refused if set, Data Prism does not read it",
                "remove dataprism.hazelcast.identity-cache-ttl");
        property(hints, "INVALID_LOCK_TIMEOUT",
                "dataprism.hazelcast.lock-timeout",
                "dataprism.hazelcast.lock-timeout: PT5S");
        property(hints, "INVALID_APPROVAL_SWEEP_INTERVAL",
                "dataprism.hazelcast.approval-sweep-interval",
                "dataprism.hazelcast.approval-sweep-interval: PT1M");
        property(hints, "MISSING_APPROVAL_QUORUM",
                "dataprism.hazelcast.approval-minimum-members: more than half of the members, which the server "
                    + "cannot count here; with fewer, both sides of a split cluster can use the same approval",
                "dataprism.hazelcast.approval-minimum-members: 2 # for three members");
        property(hints, "INVALID_APPROVAL_QUORUM",
                "dataprism.hazelcast.approval-minimum-members: more than half of the distinct "
                    + "dataprism.hazelcast.join.members and never above their number; with fewer, both sides of a "
                    + "split cluster can use the same approval. join.members must name every member, this one "
                    + "included: add any missing one before this number is lowered. With "
                    + "dataprism.hazelcast.join.mode: none, remove it. "
                    + "While approvals are in use each join.members entry must be countable: no wildcard, a range in "
                    + "the last octet only, a valid port",
                "dataprism.hazelcast.approval-minimum-members: 2 # a majority of the members, never more than "
                    + "their number; with join.mode none, remove the setting");
        property(hints, "UNSAFE_HAZELCAST_PERSISTENCE",
                "dataprism.hazelcast.persistence-enabled and dataprism.hazelcast.map-store-enabled",
                "dataprism.hazelcast: {persistence-enabled: false, map-store-enabled: false}");
        property(hints, "HAZELCAST_TLS_UNSUPPORTED",
                "dataprism.hazelcast.tls-key-reference and dataprism.hazelcast.tls-trust-reference, or SSL and "
                    + "security on your Hazelcast Config: remove them. Traffic between members then has no TLS, so "
                    + "put them on an isolated network",
                "remove dataprism.hazelcast.tls-key-reference and dataprism.hazelcast.tls-trust-reference");
        sourceCode(hints, "UNSAFE_HAZELCAST_DISCOVERY",
                "the Hazelcast Config of the instance your application supplies",
                "disable auto-detection, multicast and the advanced network config");
        sourceCode(hints, "UNSAFE_HAZELCAST_SERIALIZATION",
                "the Hazelcast Config of the instance your application supplies, which needs the "
                    + "java-serialization-filter of PrivacyCluster.requiredSerializationFilter(). With "
                    + "PrivacyCluster.using, the filter may also name classes of your own, but no further prefix or "
                    + "package",
                "config.getSerializationConfig().setJavaSerializationFilterConfig(PrivacyCluster.requiredSerializationFilter()); "
                    + "disable Jet, user code deployment, memcache, phone-home and every REST group but "
                    + "HEALTH_CHECK; no global serializer override; a non-empty Management Center trusted-interfaces "
                    + "list");
    }

    // Oversight, re-identification and the operator surface.
    private static void oversight(Map<String, Hint> hints) {
        property(hints, "UNKNOWN_OVERSIGHT_TOOL",
                "dataprism.oversight.approval-required-tools, with only get_entity_context, get_entity_contexts, "
                    + "compare_entity_sources, follow, follow_bulk, list_sources, describe_source or "
                    + "describe_entity_model. "
                    + "Correct the wrong name and keep the others: a tool left out runs without approval",
                "dataprism.oversight.approval-required-tools: get_entity_context # your own list, corrected");
        property(hints, "INVALID_OVERSIGHT_LIMIT",
                "dataprism.oversight.approval-ttl, dataprism.oversight.caller-rate-limit, "
                    + "dataprism.oversight.max-pending-per-requester, dataprism.reidentification.approval-ttl or "
                    + "dataprism.reidentification.max-pending-per-requester: each must be positive",
                "dataprism.oversight.approval-ttl: PT15M");
        property(hints, "OVERSIGHT_REQUIRES_OPERATOR_SURFACE",
                "dataprism.operator.enabled",
                "dataprism.operator.enabled: true");
        property(hints, "MISSING_OPERATOR_SECURITY",
                "dataprism.operator.port, dataprism.operator.required-audience and "
                    + "dataprism.operator.required-scope",
                "dataprism.operator: {port: 9443, required-audience: data-prism-operator, required-scope: "
                    + "operator}");
        property(hints, "OPERATOR_AUDIENCE_SHARED",
                "dataprism.operator.required-audience and spring.security.oauth2.resourceserver.jwt.audiences: "
                    + "the first must not be in the second, or one token opens both surfaces",
                "dataprism.operator.required-audience: data-prism-operator # and not listed in "
                    + "spring.security.oauth2.resourceserver.jwt.audiences");
        property(hints, "OPERATOR_PORT_SHARED",
                "dataprism.operator.port: it must differ from server.port and management.server.port",
                "dataprism.operator.port: 9444 # a port no other setting uses");
        property(hints, "INVALID_OPERATOR_ADDRESS",
                "dataprism.operator.address",
                "dataprism.operator.address: 127.0.0.1");
        dependency(hints, "REIDENTIFICATION_MODULE_MISSING",
                "data-prism-reidentification",
                "io.github.aindriub:data-prism-reidentification");
        property(hints, "REIDENTIFICATION_INDEX_DISABLED",
                "dataprism.hazelcast.reidentification-enabled, which dataprism.reidentification.enabled needs. "
                    + "It keeps in the cluster the link from a synthetic identity back to its subject",
                "dataprism.hazelcast.reidentification-enabled: true");
        property(hints, "REIDENTIFICATION_REQUIRES_CLUSTER",
                "dataprism.hazelcast.topology",
                "dataprism.hazelcast.topology: embedded");
        property(hints, "REIDENTIFICATION_REQUIRES_OPERATOR_SURFACE",
                "dataprism.operator.enabled",
                "dataprism.operator.enabled: true");
        property(hints, "EMPTY_REIDENTIFICATION_PURPOSES",
                "dataprism.reidentification.purposes",
                "dataprism.reidentification.purposes: subject-access-request");
        property(hints, "NO_REIDENTIFICATION_APPROVER",
                "dataprism.reidentification.roles.<role>",
                "dataprism.reidentification.roles.supervisor: APPROVE");
        property(hints, "MISSING_REIDENTIFICATION_CONTROLS",
                "dataprism.hazelcast.reidentification-controls-reference: the reference of your review of the "
                    + "re-identification controls. Setting it asserts that the review took place, which the server "
                    + "cannot check; with no review, turn off dataprism.reidentification.enabled and "
                    + "dataprism.hazelcast.reidentification-enabled",
                "dataprism.hazelcast.reidentification-controls-reference: controls-review-2026 # only for a "
                    + "review that took place");
    }

    // JSON source files.
    private static void jsonSources(Map<String, Hint> hints) {
        dependency(hints, "JSON_SOURCES_NOT_SERVED",
                "data-prism-connectors-rest, with dataprism.json-sources.config-location set where Spring Boot "
                    + "reads it before the context starts",
                "io.github.aindriub:data-prism-connectors-rest");
        property(hints, "JSON_SOURCE_FILE_UNREADABLE",
                "dataprism.json-sources.config-location: each location a file the server user may read, with "
                    + "file: before a path on disk",
                "dataprism.json-sources.config-location: file:/etc/dataprism/sources.yaml");
        jsonKey(hints, "JSON_SOURCE_CONFIG_INVALID",
                "the structure of the file: a json-sources mapping of named entries, each with model-version and "
                    + "fields",
                "model-version: \"1\"");
        jsonKey(hints, "DUPLICATE_JSON_SOURCE",
                "the entry names under json-sources, across all files",
                "rename one of the two entries, for example customers-archive");
        jsonKey(hints, "JSON_SOURCE_BASE_URL_INVALID",
                "base-url of the entry",
                "base-url: https://api.example.invalid");
        property(hints, "JSON_SOURCE_BASE_URL_MISMATCH",
                "dataprism.sources.<name>.base-url against the base-url of the same json-sources entry, which is the "
                    + "one dialled: make the two equal, or remove the whole dataprism.sources.<name> entry",
                "remove the whole customers entry under dataprism.sources");
        jsonKey(hints, "JSON_SOURCE_PATH_INVALID",
                "path of the entry, which starts with /, names no scheme and no host, and has {subject} as its only "
                    + "variable, before any #",
                "path: /customers/{subject}");
        jsonKey(hints, "JSON_SOURCE_TIMEOUT_INVALID", "timeout of the entry", "timeout: PT2S");
        jsonKey(hints, "JSON_SOURCE_SUBJECT_INVALID",
                "subject-json-path, which must name, with no [*], the one field marked identifier: true",
                "subject-json-path: $.customerId");
        jsonKey(hints, "JSON_SOURCE_FIELD_INVALID",
                "one entry under fields: exactly one of identifier: true, nonSensitive with a reason, or "
                    + "classifications with an optional namespace and action. nonSensitive declares the value safe to "
                    + "expose, so classify a value you are not sure of",
                "classifications: PII");
        jsonKey(hints, "JSON_SOURCE_NESTED_CATALOGUE_RETIRED",
                "nested-catalogues and nested, to be replaced by path keys under fields",
                "$.address.city");
        jsonKey(hints, "JSON_SOURCE_TLS_INVALID",
                "the tls block, in one file only: key-store, key-store-password-env, trust-store, "
                    + "trust-store-password-env and store-type, all five",
                "store-type: PKCS12");
        jsonKey(hints, "JSON_SOURCE_TLS_UNUSABLE",
                "the tls key that the refusal names. Check that the file can be read, that the password and "
                    + "store-type match the store, that the store is not damaged, and that the variable that holds "
                    + "the password is set",
                "store-type: PKCS12");
        jsonKey(hints, "JSON_PATH_NULL_KEY", "an empty key under fields, or an empty subject-json-path", "$.name");
        jsonKey(hints, "JSON_PATH_MALFORMED", "a key under fields, or subject-json-path", "$.address.city");
        jsonKey(hints, "JSON_PATH_RECURSIVE_DESCENT",
                "a key under fields, or subject-json-path: write every step",
                "$.orders[*].sku");
        jsonKey(hints, "JSON_PATH_FILTER", "a key under fields, or subject-json-path", "$.orders[*].sku");
        jsonKey(hints, "JSON_PATH_UNION", "a key under fields, or subject-json-path: one key per field", "$.firstName");
        jsonKey(hints, "JSON_PATH_INDEX", "a key under fields, or subject-json-path: use [*]", "$.orders[*].sku");
        jsonKey(hints, "JSON_PATH_SLICE", "a key under fields, or subject-json-path: use [*]", "$.orders[*].sku");
        jsonKey(hints, "JSON_PATH_UNSUPPORTED", "a key under fields, or subject-json-path", "$.orders[*].sku");
        jsonKey(hints, "JSON_PATH_DUPLICATE", "two keys under fields that are the same path: keep one", "$.name");
        jsonKey(hints, "JSON_PATH_LEAF_CROSSED",
                "two keys under fields where one goes through the other: declare the leaves only",
                "$.address.city");
        jsonKey(hints, "JSON_PATH_NOT_A_FIELD", "a key under fields: start it with a name", "$.orders[*].sku");
        jsonKey(hints, "JSON_PATH_OBJECT_IN_NESTED_ARRAY",
                "a key under fields that reaches an object inside an array of arrays",
                "$.matrix[*][*]");
        jsonKey(hints, "JSON_PATH_MIXED_ARRAY_SHAPE",
                "the keys under fields at one position: all objects or all scalars",
                "$.tags[*]");
        jsonKey(hints, "JSON_PATH_TOO_MANY_OBJECTS",
                "the number of distinct objects under fields",
                "at most 64 object positions; model a larger response Java-first");
        jsonKey(hints, "JSON_PATH_TOO_DEEP",
                "a key under fields with too many steps: at most 15 after $",
                "$.orders[*].sku");
        jsonKey(hints, "JSON_PATH_RESERVED_KEY",
                "a key under fields that the connector reserves",
                "rename the field, for example to $.subjectReference");
        jsonKey(hints, "JSON_PATH_CHAINABLE_WILDCARD",
                "the chainable identifier field, which must not sit in an array",
                "$.account.ref");
        jsonKey(hints, "UNKNOWN_CONFIG_KEY",
                "a key that is not one of these. Root: json-sources, tls. Source entry: base-url, path, timeout, "
                    + "model-version, subject-json-path, fields, description, correlation-header. description: "
                    + "entity-types, alias-description, real-description, input-keys, cost, freshness, namespace-types. "
                    + "tls: key-store, key-store-password-env, trust-store, trust-store-password-env, store-type. Field "
                    + "entry: identifier with chainable and keyNamespace, or nonSensitive, or classifications with "
                    + "namespace and action",
                "rename a misspelt key to a listed one, such as tsl to tls");
        jsonKey(hints, "DUPLICATE_CONFIG_KEY",
                "the mapping that writes one key twice",
                "timeout: PT2S # keep one of the two");
        jsonKey(hints, "TRAILING_CONFIG_CONTENT",
                "the end of the file: one YAML document only",
                "remove the second --- document and everything after the first");
        jsonKey(hints, "NON_STRING_CONFIG_SCALAR",
                "the value that the refusal names: quote it",
                "model-version: \"1\"");
        jsonKey(hints, "INVALID_CONFIG_BOOLEAN", "the value that the refusal names", "identifier: true");
        jsonKey(hints, "UNSUPPORTED_CONFIG_YAML",
                "the alias, anchor or tag in the file: write the value out",
                "timeout: PT2S");
        hints.put("INVALID_CONFIG_SHAPE", new Hint(
                "configuration key that the refusal names. In a json-sources file, tls, description and "
                    + "namespace-types are mappings, entity-types and input-keys are lists. A dataprism section "
                    + "that is set but empty above other settings or that cannot be empty, or an empty list "
                    + "of tools that another value names: remove the empty value, or write the values under it. "
                    + "A list entry in an environment variable that is not read: number the entries from 0 "
                    + "without a gap, or write the list as one value. Where two spellings of it differ, keep "
                    + "one spelling",
                "# remove a key that has nothing after it, or write its entries under it"));
        jsonKey(hints, "NULL_LIKE_CONFIG_SCALAR", "the value that the refusal names", "model-version: \"1\"");
        sourceCode(hints, "LEADING_ZERO_CONFIG_NUMBER",
                "a number in a vocabulary or privacy profile YAML your application loads",
                "version: 1");
    }

    private static void property(Map<String, Hint> hints, String code, String place, String example) {
        hints.put(code, new Hint("property " + place, example));
    }

    private static void spring(Map<String, Hint> hints, String code, String place, String example) {
        hints.put(code, new Hint("spring key " + place, example));
    }

    private static void jsonKey(Map<String, Hint> hints, String code, String place, String example) {
        hints.put(code, new Hint("json-sources key " + place, example));
    }

    private static void bean(Map<String, Hint> hints, String code, String place, String example) {
        hints.put(code, new Hint("bean " + place, example));
    }

    private static void dependency(Map<String, Hint> hints, String code, String place, String example) {
        hints.put(code, new Hint("dependency " + place, example));
    }

    private static void sourceCode(Map<String, Hint> hints, String code, String place, String example) {
        hints.put(code, new Hint("source code " + place, example));
    }

    private static void cluster(Map<String, Hint> hints, String code, String place, String example) {
        hints.put(code, new Hint("cluster action " + place, example));
    }
}
