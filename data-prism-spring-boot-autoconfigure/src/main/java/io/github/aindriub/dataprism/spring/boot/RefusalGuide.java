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
        property(hints, "STDIO_TRANSPORT_UNSUPPORTED", "dataprism.transport.mode", "dataprism.transport.mode: http");
        property(hints, "STANDALONE_HTTP_ONLY",
                "dataprism.transport.mode and dataprism.transport.fixture-development",
                "dataprism.transport.mode: http");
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
                "dataprism.correlation.inbound.header, dataprism.correlation.outbound.header or the json-sources "
                    + "key correlation-header",
                "dataprism.correlation.outbound.header: X-Correlation-Id");
        property(hints, "INVALID_CORRELATION_FORMAT",
                "dataprism.correlation.inbound.format",
                "dataprism.correlation.inbound.format: opaque");
        property(hints, "CORRELATION_PATTERN_NOT_APPLICABLE",
                "dataprism.correlation.inbound.pattern",
                "remove dataprism.correlation.inbound.pattern");
        property(hints, "INVALID_CORRELATION_PATTERN",
                "dataprism.correlation.inbound.pattern",
                "dataprism.correlation.inbound.pattern: '[A-Za-z0-9-]{8,64}'");
        property(hints, "CORRELATION_REQUIRED_WITHOUT_HEADER",
                "dataprism.correlation.inbound.header",
                "dataprism.correlation.inbound.header: X-Correlation-Id");
        property(hints, "CORRELATION_REQUIRES_HTTP_TRANSPORT",
                "dataprism.transport.mode, or dataprism.correlation.inbound.required",
                "dataprism.transport.mode: http");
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
                "spring.security.oauth2.resourceserver.jwt.issuer-uri, .jwk-set-uri and .audiences in place of any "
                    + "key under dataprism.security.jwt",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri: https://issuer.example");
        spring(hints, "JWT_SETTINGS_UNSUPPORTED",
                "spring.security.oauth2.resourceserver.jwt.jws-algorithms or "
                    + "spring.security.oauth2.resourceserver.jwt.public-key-location, or a JwtDecoder bean",
                "remove spring.security.oauth2.resourceserver.jwt.jws-algorithms and "
                    + "spring.security.oauth2.resourceserver.jwt.public-key-location");
        property(hints, "MISSING_CALLER_CLAIM",
                "dataprism.security.caller-claims.principal, .roles and .investigation",
                "dataprism.security.caller-claims.principal: sub");
        property(hints, "DUPLICATE_CALLER_CLAIM",
                "dataprism.security.caller-claims.principal, .roles and .investigation",
                "dataprism.security.caller-claims.investigation: case_id");
        property(hints, "RESERVED_CALLER_CLAIM",
                "dataprism.security.caller-claims.principal, .roles and .investigation",
                "dataprism.security.caller-claims.investigation: case_id");
        property(hints, "MISSING_ROLE_POLICY",
                "dataprism.security-policy.roles",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT");
        property(hints, "BLANK_ROLE",
                "dataprism.security-policy.roles",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT");
        property(hints, "EMPTY_ROLE_CAPABILITIES",
                "dataprism.security-policy.roles.<role>",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT");
        property(hints, "UNKNOWN_CAPABILITY",
                "dataprism.security-policy.roles.<role>",
                "dataprism.security-policy.roles.investigator: GET_ENTITY_CONTEXT, COMPARE_ENTITY_SOURCES");
        property(hints, "EMPTY_PURPOSE_LIST",
                "dataprism.security-policy.purposes",
                "dataprism.security-policy.purposes: investigation");
        property(hints, "BLANK_PURPOSE",
                "dataprism.security-policy.purposes",
                "dataprism.security-policy.purposes: investigation");
        property(hints, "UNSUPPORTED_CASE_AUTHORISATION",
                "dataprism.security-policy.case-authorisation, or a CaseAuthorizer bean",
                "dataprism.security-policy.case-authorisation: token-trusted");
        property(hints, "CASE_AUTHORISATION_CONFLICT",
                "dataprism.security-policy.case-authorisation and the CaseAuthorizer bean: keep one",
                "remove dataprism.security-policy.case-authorisation to use your bean");
        bean(hints, "MISSING_CASE_AUTHORIZER",
                "CaseAuthorizer, or dataprism.security-policy.case-authorisation",
                "dataprism.security-policy.case-authorisation: token-trusted");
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
                    + "ClientAllowlist bean: keep one",
                "remove dataprism.security-policy.client-allowlist");
        property(hints, "EMPTY_CLIENT_ALLOWLIST",
                "dataprism.security-policy.allowed-clients",
                "dataprism.security-policy.allowed-clients: support-agent");
        property(hints, "BLANK_ALLOWED_CLIENT",
                "dataprism.security-policy.allowed-clients",
                "dataprism.security-policy.allowed-clients: support-agent");
        bean(hints, "MISSING_CLIENT_ALLOWLIST",
                "ClientAllowlist, or dataprism.security-policy.allowed-clients or "
                    + "dataprism.security-policy.client-allowlist",
                "dataprism.security-policy.allowed-clients: support-agent");
        bean(hints, "CLIENT_ALLOWLIST_BYPASSED",
                "ClientAllowlist and AuthorizationService",
                "make the ClientAllowlist a singleton and pass that bean to your AuthorizationService, or remove "
                    + "your AuthorizationService");
        bean(hints, "FORBIDDEN_PRIVACY_OVERRIDE",
                "an application bean of a framework-owned type: PrivacyPolicyResolver, RequestLimits, "
                    + "SourceCatalog, OrchestrationOptions, CatalogQueries, LinkKeys, LinkCodec, LinkAttemptGate or "
                    + "the link wiring",
                "remove that bean from the application context");
    }

    // Privacy, keys and models.
    private static void privacy(Map<String, Hint> hints) {
        property(hints, "MISSING_PRIVACY_PROFILE", "dataprism.privacy.profile", "dataprism.privacy.profile: DEFAULT");
        property(hints, "UNKNOWN_PRIVACY_PROFILE", "dataprism.privacy.profile", "dataprism.privacy.profile: DEFAULT");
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
                "dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY");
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
                "dataprism.privacy.hmac-key.environment-variable or dataprism.privacy.hmac-key.provider-reference",
                "dataprism.privacy.hmac-key.environment-variable: DATAPRISM_HMAC_KEY");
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
                "dataprism.privacy.descriptor-file",
                "dataprism.privacy.descriptor-file: /etc/dataprism/models.yaml");
        property(hints, "MODEL_DESCRIPTOR_FILE_UNREADABLE",
                "dataprism.privacy.descriptor-file",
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
                    + "keyNamespace",
                "{identifier: true, chainable: true, keyNamespace: customer}");
        sourceCode(hints, "SOURCE_MODEL_NOT_A_RECORD",
                "the response model of the source, and every type inside it",
                "public record Customer(String customerId)");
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
                "the Jackson annotation on the source model",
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
                "dataprism.sources.<name> for the DataSourceAdapter bean",
                "dataprism.sources.customer.base-url: https://api.example.invalid");
        property(hints, "BLANK_SOURCE_NAME", "dataprism.sources.<name>", "dataprism.sources.customer.timeout: 2s");
        property(hints, "INVALID_SOURCE",
                "dataprism.sources.<name>",
                "dataprism.sources.customer.base-url: https://api.example.invalid");
        sourceCode(hints, "INVALID_SOURCE_NAME",
                "the name of @DataPrismSource, or an entry's key under json-sources",
                "customer-records");
        property(hints, "INVALID_SOURCE_URL",
                "dataprism.sources.<name>.base-url",
                "dataprism.sources.customer.base-url: https://api.example.invalid");
        property(hints, "INVALID_SOURCE_TIMEOUT",
                "dataprism.sources.<name>.timeout",
                "dataprism.sources.customer.timeout: 2s");
        property(hints, "INVALID_SOURCE_MTLS",
                "dataprism.sources.<name>.mtls.key-reference and dataprism.sources.<name>.mtls.trust-reference: set "
                    + "both, or neither, which connects with no client certificate",
                "dataprism.sources: {customer: {mtls: {key-reference: CUSTOMER_MTLS_KEY_REF, trust-reference: CUSTOMER_MTLS_TRUST_REF}}}");
        property(hints, "INVALID_SOURCE_CREDENTIAL_REFERENCE",
                "dataprism.sources.<name>.service-credential-reference",
                "dataprism.sources.customer.service-credential-reference: CUSTOMER_CREDENTIAL_REF");
        property(hints, "UNSUPPORTED_SOURCE_SETTING",
                "dataprism.sources.<name>.mtls.key-reference, dataprism.sources.<name>.mtls.trust-reference and "
                    + "dataprism.sources.<name>.service-credential-reference of a declared source",
                "remove dataprism.sources.customer.service-credential-reference");
        sourceCode(hints, "SOURCE_HEADER_NOT_ALLOWED",
                "the headers of the @DataPrismSource interface",
                "headers = \"Accept=application/json\"");
        sourceCode(hints, "INVALID_DECLARED_SOURCE",
                "the @DataPrismSource type: an @LlmExposedModel record with a relative path holding one {subject} "
                    + "segment, or an HTTP interface with one exchange method returning such a record and taking the "
                    + "subject id; no host in its url, and each name answered once",
                "@DataPrismSource(name = \"customers\", path = \"/customers/{subject}\") on an @LlmExposedModel "
                    + "record");
        jsonKey(hints, "INVALID_SOURCE_DESCRIPTION",
                "description of a json-sources entry, or description() of your DataSourceAdapter",
                "alias-description: Customer records");
        jsonKey(hints, "SOURCE_DESCRIPTION_LEAKS_NAME",
                "description.alias-description of a json-sources entry, or of your adapter's description(): it must "
                    + "not name this or another source, the adapter class or the host",
                "alias-description: Reference entries");
        property(hints, "INVALID_CATALOG_SETTING",
                "dataprism.catalog.unselected-source-limit (positive, no more than dataprism.limits.max-sources) or "
                    + "dataprism.catalog.real-names-scopes",
                "dataprism.catalog.unselected-source-limit: 1 # no more than dataprism.limits.max-sources");
        property(hints, "MISSING_PAGING_KEY",
                "dataprism.links.key-id with dataprism.links.keys.<key-id>.environment-variable",
                "dataprism.links.key-id: link1");
        property(hints, "INVALID_PAGING_SETTING",
                "dataprism.paging.lifetime (positive and, while links are enabled, no longer than "
                    + "dataprism.links.lifetime), dataprism.paging.list-sources.page-size (positive, no more than "
                    + "max-page-size) or dataprism.paging.list-sources.max-page-size (1 to 65535)",
                "dataprism.paging.lifetime: PT1M # no longer than dataprism.links.lifetime");
        property(hints, "INVALID_REQUEST_LIMITS",
                "dataprism.limits.max-sources, dataprism.limits.max-records, dataprism.limits.max-response-size, "
                    + "dataprism.limits.max-concurrency, dataprism.limits.scope-read-budget, "
                    + "dataprism.limits.scope-total-read-budget, dataprism.limits.per-source-timeout or "
                    + "dataprism.limits.request-timeout, which may not be shorter than per-source-timeout. Where the "
                    + "data-prism auto-configuration is excluded, remove every dataprism.limits setting",
                "dataprism.limits: {per-source-timeout: 3s, request-timeout: 10s}");
    }

    // Links and key resolvers.
    private static void links(Map<String, Hint> hints) {
        property(hints, "LINK_KEY_UNRESOLVED",
                "dataprism.links.key-id and dataprism.links.keys.<key-id>.environment-variable or .provider-reference",
                "dataprism.links: {key-id: link1, keys: {link1: {environment-variable: DATAPRISM_LINK_KEY}}}");
        property(hints, "LINK_KEY_WEAK",
                "the key named by dataprism.links.keys.<key-id>.environment-variable or .provider-reference",
                "dataprism.links.keys.link1.environment-variable: DATAPRISM_LINK_KEY # holding at least 32 random "
                    + "bytes");
        property(hints, "LINK_KEY_SHARED",
                "dataprism.links.key-id and dataprism.links.keys.<key-id>",
                "dataprism.links: {key-id: link1, keys: {link1: {environment-variable: DATAPRISM_LINK_KEY}}} # a key "
                    + "of its own, not the pseudonymisation key");
        property(hints, "INVALID_LINK_LIFETIME", "dataprism.links.lifetime", "dataprism.links.lifetime: PT15M");
        property(hints, "INVALID_LINK_LIMIT",
                "dataprism.links.key-id, .max-per-response, .max-length, .invalid-attempt-limit, "
                    + ".invalid-attempt-window or .clock-skew",
                "dataprism.links.max-per-response: 100");
        bean(hints, "MISSING_SHARED_LINK_LIMITER",
                "ClusterWideLinkAttemptLimiter",
                "declare your limiter @Bean with the return type ClusterWideLinkAttemptLimiter");
        property(hints, "FOLLOW_NOT_APPROVAL_GATED",
                "dataprism.oversight.approval-required-tools",
                "dataprism.oversight.approval-required-tools: get_entity_context, follow");
        bean(hints, "INVALID_KEY_RESOLVER",
                "KeyResolver",
                "name() returns a lower-case name such as crm-to-billing, with from() and to() different");
        bean(hints, "DUPLICATE_KEY_RESOLVER",
                "KeyResolver",
                "keep one bean per (from, to) pair, each with its own name()");
        property(hints, "INVALID_KEY_RESOLVER_SETTING",
                "dataprism.key-resolvers.max-targets, .timeout or .budget-cost",
                "dataprism.key-resolvers.max-targets: 4");
    }

    // Audit and metrics.
    private static void audit(Map<String, Hint> hints) {
        property(hints, "MISSING_AUDIT_SINK", "dataprism.audit.sink", "dataprism.audit.sink: slf4j");
        property(hints, "UNKNOWN_AUDIT_SINK", "dataprism.audit.sink", "dataprism.audit.sink: slf4j");
        bean(hints, "AUDIT_SINK_BEAN_REQUIRED", "AuditSink, or dataprism.audit.sink", "dataprism.audit.sink: slf4j");
        property(hints, "MISSING_AUDIT_WRITER",
                "dataprism.audit.writer-id or spring.application.name",
                "dataprism.audit.writer-id: data-prism-1");
        property(hints, "INVALID_AUDIT_WRITER", "dataprism.audit.writer-id", "dataprism.audit.writer-id: data-prism-1");
        property(hints, "INVALID_AUDIT_REFERENCE",
                "dataprism.audit.credential-reference",
                "remove dataprism.audit.credential-reference");
        property(hints, "MISSING_AUDIT_FILE_PATH",
                "dataprism.audit.file-path or dataprism.audit.directory",
                "dataprism.audit.file-path: /var/log/dataprism/audit.log");
        property(hints, "AMBIGUOUS_AUDIT_LOCATION",
                "dataprism.audit.directory and dataprism.audit.file-path: keep one",
                "remove dataprism.audit.file-path");
        property(hints, "AUDIT_SINK_FILE_UNUSABLE",
                "dataprism.audit.file-path or dataprism.audit.directory",
                "dataprism.audit.file-path: /var/log/dataprism/audit.log");
        property(hints, "RETENTION_REQUIRES_CHECKPOINT",
                "dataprism.audit.checkpoint.file-path",
                "dataprism.audit.checkpoint.file-path: /var/lib/dataprism/checkpoints.log");
        property(hints, "AUDIT_CHECKPOINT_SAME_AS_AUDIT_FILE",
                "dataprism.audit.checkpoint.file-path",
                "dataprism.audit.checkpoint.file-path: /var/lib/dataprism/checkpoints.log");
        property(hints, "AUDIT_CHECKPOINT_FILE_UNUSABLE",
                "dataprism.audit.checkpoint.file-path",
                "dataprism.audit.checkpoint.file-path: /var/lib/dataprism/checkpoints.log");
        property(hints, "INVALID_AUDIT_CHECKPOINT_INTERVAL",
                "dataprism.audit.checkpoint.interval",
                "dataprism.audit.checkpoint.interval: PT5M");
        property(hints, "AUDIT_RETENTION_BELOW_MINIMUM",
                "dataprism.audit.retention, at least P6M. dataprism.audit.retention-override: true accepts a shorter "
                    + "period, which EU AI Act Art. 19 allows only under Union or national law",
                "dataprism.audit.retention: P6M");
        property(hints, "AUDIT_SEGMENT_SIZE_REQUIRES_DIRECTORY",
                "dataprism.audit.directory",
                "dataprism.audit.directory: /var/log/dataprism/audit");
        property(hints, "INVALID_AUDIT_SEGMENT_SIZE",
                "dataprism.audit.segment-max-size",
                "dataprism.audit.segment-max-size: 64MB");
        property(hints, "INVALID_AUDIT_LISTENER_QUEUE_CAPACITY",
                "dataprism.audit.listeners.queue-capacity",
                "dataprism.audit.listeners.queue-capacity: 1024");
        bean(hints, "AUDIT_RECORDER_REPLACED_WITH_HMAC_KEY",
                "AuditRecorder, or dataprism.audit.hmac-key: keep one",
                "remove your AuditRecorder bean");
        bean(hints, "AUDIT_EVENT_LISTENERS_NOT_REPLACEABLE",
                "AuditEventListeners",
                "declare AuditEventListener beans and remove your AuditEventListeners bean");
        property(hints, "INVALID_AUDIT_ENTITY_TYPE",
                "dataprism.audit.entity-types",
                "dataprism.audit.entity-types: Customer, Order");
        property(hints, "UNKNOWN_AUDIT_FIELD",
                "dataprism.audit.output.field-names.<field>",
                "dataprism.audit.output.field-names.tool: custom.action");
        property(hints, "INVALID_AUDIT_FIELD_PATH",
                "dataprism.audit.output.field-names.<field>",
                "dataprism.audit.output.field-names.tool: custom.action");
        property(hints, "AUDIT_FIELD_MAPPING_CONFLICT",
                "dataprism.audit.output.field-names.<field> and dataprism.audit.output.routing",
                "dataprism.audit.output.field-names.tool: custom.action");
        property(hints, "INVALID_AUDIT_FIELD_PRESET",
                "dataprism.audit.output.field-preset",
                "dataprism.audit.output.field-preset: ecs");
        property(hints, "INVALID_AUDIT_ROUTING_VALUE",
                "dataprism.audit.output.routing.event-dataset, .data-stream-type, .data-stream-dataset or "
                    + ".data-stream-namespace",
                "dataprism.audit.output.routing.data-stream-type: logs");
        property(hints, "AUDIT_JSON_REQUIRES_SEGMENTED_SINK",
                "dataprism.audit.sink and dataprism.audit.directory, for dataprism.audit.output.json-directory",
                "dataprism.audit.sink: hash-chained");
        property(hints, "AUDIT_JSON_DIRECTORY_SAME_AS_AUDIT",
                "dataprism.audit.output.json-directory",
                "dataprism.audit.output.json-directory: /var/log/dataprism/audit-json");
        property(hints, "AUDIT_JSON_DIRECTORY_UNUSABLE",
                "dataprism.audit.output.json-directory",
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
                "dataprism.audit.hmac-key.key-id and dataprism.audit.hmac-key.environment-variable or "
                    + ".provider-reference",
                "dataprism.audit.hmac-key.key-id: audit2");
        property(hints, "MISSING_AUDIT_HMAC_KEY_REFERENCE",
                "dataprism.audit.hmac-key.key-id, and exactly one of .environment-variable and "
                    + ".provider-reference, there and in every dataprism.audit.retired-hmac-keys.<key-id>",
                "dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY");
        property(hints, "DUPLICATE_AUDIT_KEY_ID",
                "dataprism.audit.retired-hmac-keys.<key-id>",
                "dataprism.audit.retired-hmac-keys.audit1.environment-variable: DATAPRISM_AUDIT_KEY_OLD");
        property(hints, "AUDIT_HMAC_KEY_UNRESOLVED",
                "dataprism.audit.hmac-key or dataprism.audit.retired-hmac-keys.<key-id>: its environment-variable "
                    + "or provider-reference",
                "dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY");
        property(hints, "AUDIT_HMAC_KEY_TOO_SHORT",
                "the key named under dataprism.audit.hmac-key or dataprism.audit.retired-hmac-keys.<key-id>",
                "dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # holding at least 32 random "
                    + "bytes");
        property(hints, "AUDIT_KEY_REUSES_PSEUDONYMISATION_KEY",
                "dataprism.audit.hmac-key or dataprism.audit.retired-hmac-keys.<key-id>",
                "dataprism.audit.hmac-key.environment-variable: DATAPRISM_AUDIT_KEY # a key of its own");
        property(hints, "MISSING_METRICS_SINK", "dataprism.metrics.sink", "dataprism.metrics.sink: micrometer");
        property(hints, "UNKNOWN_METRICS_SINK", "dataprism.metrics.sink", "dataprism.metrics.sink: micrometer");
        property(hints, "INVALID_METRICS_REFERENCE",
                "dataprism.metrics.registry-reference",
                "remove dataprism.metrics.registry-reference");
        bean(hints, "MISSING_METRICS_BINDING",
                "MeterRegistry, or PrivacyMetrics",
                "add spring-boot-starter-actuator, or declare a PrivacyMetrics bean");
    }

    // Clustering.
    private static void clustering(Map<String, Hint> hints) {
        property(hints, "UNSUPPORTED_HAZELCAST_TOPOLOGY",
                "dataprism.hazelcast.topology",
                "dataprism.hazelcast.topology: embedded");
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
                "dataprism.hazelcast.join.members, used only with dataprism.hazelcast.join.mode: tcp-ip. With any "
                    + "other mode, remove it",
                "dataprism.hazelcast.join.members: 10.0.0.1:5701 # for join.mode tcp-ip; with another mode, remove "
                    + "the setting");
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
                "dataprism.hazelcast.member.port",
                "dataprism.hazelcast.member.port: 5701");
        property(hints, "CLUSTER_PORT_SHARED",
                "dataprism.hazelcast.member.port",
                "dataprism.hazelcast.member.port: 5701");
        property(hints, "MISSING_TRUSTED_NETWORK",
                "dataprism.hazelcast.trusted-network. true asserts that only Data Prism members can reach the member "
                    + "port (dataprism.hazelcast.member.port, 5701 by default), which the server cannot check: approvals "
                    + "and counters on that port are unsealed, so anyone else who can reach it can read and forge them. "
                    + "Restrict the port first; see docs/multiple-instances.md for Kubernetes",
                "dataprism.hazelcast.trusted-network: true # only if nothing but Data Prism members can reach the "
                    + "member port");
        property(hints, "INVALID_TRUSTED_RANGE",
                "dataprism.hazelcast.member.trusted-ranges",
                "dataprism.hazelcast.member.trusted-ranges: 10.20.0.0/16");
        property(hints, "PUBLIC_MEMBER_INTERFACE",
                "dataprism.hazelcast.member.interface, dataprism.hazelcast.member.trusted-ranges with "
                    + "dataprism.hazelcast.trusted-network, or the hazelcast.local address and bind-any system "
                    + "properties",
                "dataprism.hazelcast.member.interface: 10.0.0.*");
        property(hints, "CLUSTER_SETTINGS_IGNORED",
                "dataprism.hazelcast.topology, or remove the cluster setting or PrivacyCluster bean that has no "
                    + "effect",
                "dataprism.hazelcast.topology: embedded");
        property(hints, "MISSING_CLUSTER_KEY",
                "dataprism.hazelcast.security.cluster-key and dataprism.hazelcast.security.name-key: each a key-id "
                    + "with exactly one of environment-variable and provider-reference",
                "dataprism.hazelcast.security.cluster-key.environment-variable: DATAPRISM_CLUSTER_KEY");
        property(hints, "CLUSTER_KEY_UNRESOLVED",
                "dataprism.hazelcast.security.cluster-key (also .next and .previous)",
                "dataprism.hazelcast.security.cluster-key.environment-variable: DATAPRISM_CLUSTER_KEY");
        property(hints, "CLUSTER_KEY_WEAK",
                "the key named under dataprism.hazelcast.security.cluster-key (also .next and .previous)",
                "dataprism.hazelcast.security.cluster-key.environment-variable: DATAPRISM_CLUSTER_KEY # holding at "
                    + "least 32 random bytes");
        property(hints, "CLUSTER_KEY_SHARED",
                "dataprism.hazelcast.security.cluster-key (also .next and .previous)",
                "dataprism.hazelcast.security.cluster-key: {key-id: cluster2, environment-variable: "
                    + "DATAPRISM_CLUSTER_KEY} # a key of its own");
        property(hints, "NAME_KEY_UNRESOLVED",
                "dataprism.hazelcast.security.name-key",
                "dataprism.hazelcast.security.name-key.environment-variable: DATAPRISM_NAME_KEY");
        property(hints, "NAME_KEY_WEAK",
                "the key named under dataprism.hazelcast.security.name-key",
                "dataprism.hazelcast.security.name-key.environment-variable: DATAPRISM_NAME_KEY # holding at least "
                    + "32 random bytes");
        property(hints, "NAME_KEY_SHARED",
                "dataprism.hazelcast.security.name-key",
                "dataprism.hazelcast.security.name-key: {key-id: name2, environment-variable: DATAPRISM_NAME_KEY} # "
                    + "a key of its own");
        property(hints, "DUPLICATE_CLUSTER_KEY_ID",
                "dataprism.hazelcast.security.cluster-key, .cluster-key.next, .cluster-key.previous and .name-key: "
                    + "their key-id",
                "dataprism.hazelcast.security.cluster-key.next.key-id: cluster2");
        cluster(hints, "CLUSTER_KEY_MISMATCH",
                "give this member a key the running cluster already holds, in "
                    + "dataprism.hazelcast.security.cluster-key or its .next or .previous",
                "dataprism.hazelcast.security.cluster-key.previous.environment-variable: DATAPRISM_CLUSTER_KEY_OLD");
        sourceCode(hints, "CLUSTER_SETTINGS_MISMATCH",
                "every PrivacyCluster your application wraps over one Hazelcast instance",
                "wrap one instance with the same pause lease, clock skew tolerance and cluster keys");
        cluster(hints, "UNSEALED_CLUSTER_STATE",
                "stop every 0.7 member, then start the 0.8 members",
                "a full restart of every member");
        cluster(hints, "LEGACY_OVERSIGHT_STATE",
                "restart every member of the cluster, which clears its state",
                "a full restart of every member; a rolling upgrade is not supported");
        property(hints, "INVALID_HAZELCAST_TTL",
                "dataprism.hazelcast.identity-cache-ttl",
                "dataprism.hazelcast.identity-cache-ttl: 10m");
        property(hints, "INVALID_LOCK_TIMEOUT",
                "dataprism.hazelcast.lock-timeout",
                "dataprism.hazelcast.lock-timeout: PT5S");
        property(hints, "INVALID_APPROVAL_SWEEP_INTERVAL",
                "dataprism.hazelcast.approval-sweep-interval",
                "dataprism.hazelcast.approval-sweep-interval: PT1M");
        property(hints, "MISSING_APPROVAL_QUORUM",
                "dataprism.hazelcast.approval-minimum-members",
                "dataprism.hazelcast.approval-minimum-members: 2");
        property(hints, "INVALID_APPROVAL_QUORUM",
                "dataprism.hazelcast.approval-minimum-members, from 1 to the number of distinct "
                    + "dataprism.hazelcast.join.members; with dataprism.hazelcast.join.mode: none, remove it. While "
                    + "approvals are in use each join.members entry must be countable: no wildcard, a range in the last "
                    + "octet only, a valid port",
                "dataprism.hazelcast.approval-minimum-members: 2 # a majority of the members, never more than their "
                    + "number; with join.mode none, remove the setting");
        property(hints, "UNSAFE_HAZELCAST_PERSISTENCE",
                "dataprism.hazelcast.persistence-enabled and dataprism.hazelcast.map-store-enabled",
                "dataprism.hazelcast.persistence-enabled: false");
        property(hints, "HAZELCAST_TLS_UNSUPPORTED",
                "dataprism.hazelcast.tls-key-reference and dataprism.hazelcast.tls-trust-reference, or SSL and "
                    + "security on your Hazelcast Config",
                "remove dataprism.hazelcast.tls-key-reference and dataprism.hazelcast.tls-trust-reference");
        sourceCode(hints, "UNSAFE_HAZELCAST_DISCOVERY",
                "the Hazelcast Config of the instance your application supplies",
                "disable auto-detection, multicast and the advanced network config");
        sourceCode(hints, "UNSAFE_HAZELCAST_SERIALIZATION",
                "the Hazelcast Config of the instance your application supplies, which needs the "
                    + "java-serialization-filter of PrivacyCluster.requiredSerializationFilter(). A missing filter is "
                    + "refused, as is one that allows more",
                "config.getSerializationConfig().setJavaSerializationFilterConfig(PrivacyCluster.requiredSerializationFilter()); "
                    + "disable Jet, user code deployment, memcache, phone-home and every REST group but HEALTH_CHECK; no "
                    + "global serializer override; a non-empty Management Center trusted-interfaces list");
    }

    // Oversight, re-identification and the operator surface.
    private static void oversight(Map<String, Hint> hints) {
        property(hints, "UNKNOWN_OVERSIGHT_TOOL",
                "dataprism.oversight.approval-required-tools",
                "dataprism.oversight.approval-required-tools: get_entity_context");
        property(hints, "INVALID_OVERSIGHT_LIMIT",
                "dataprism.oversight.approval-ttl, dataprism.oversight.caller-rate-limit, "
                    + "dataprism.oversight.max-pending-per-requester, dataprism.reidentification.approval-ttl or "
                    + "dataprism.reidentification.max-pending-per-requester",
                "dataprism.oversight.approval-ttl: PT15M");
        property(hints, "OVERSIGHT_REQUIRES_OPERATOR_SURFACE",
                "dataprism.operator.enabled",
                "dataprism.operator.enabled: true");
        property(hints, "MISSING_OPERATOR_SECURITY",
                "dataprism.operator.port, dataprism.operator.required-audience and "
                    + "dataprism.operator.required-scope",
                "dataprism.operator.required-audience: data-prism-operator");
        property(hints, "OPERATOR_AUDIENCE_SHARED",
                "dataprism.operator.required-audience",
                "dataprism.operator.required-audience: data-prism-operator");
        property(hints, "OPERATOR_PORT_SHARED", "dataprism.operator.port", "dataprism.operator.port: 9443");
        property(hints, "INVALID_OPERATOR_ADDRESS",
                "dataprism.operator.address",
                "dataprism.operator.address: 127.0.0.1");
        dependency(hints, "REIDENTIFICATION_MODULE_MISSING",
                "data-prism-reidentification",
                "io.github.aindriub:data-prism-reidentification");
        property(hints, "REIDENTIFICATION_INDEX_DISABLED",
                "dataprism.hazelcast.reidentification-enabled",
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
                "dataprism.hazelcast.reidentification-controls-reference",
                "dataprism.hazelcast.reidentification-controls-reference: controls-review-2026");
    }

    // JSON source files.
    private static void jsonSources(Map<String, Hint> hints) {
        dependency(hints, "JSON_SOURCES_NOT_SERVED",
                "data-prism-connectors-rest, with dataprism.json-sources.config-location set where Spring Boot "
                    + "reads it before the context starts",
                "io.github.aindriub:data-prism-connectors-rest");
        property(hints, "JSON_SOURCE_FILE_UNREADABLE",
                "dataprism.json-sources.config-location",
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
        jsonKey(hints, "JSON_SOURCE_PATH_INVALID", "path of the entry", "path: /customers/{subject}");
        jsonKey(hints, "JSON_SOURCE_TIMEOUT_INVALID", "timeout of the entry", "timeout: PT2S");
        jsonKey(hints, "JSON_SOURCE_SUBJECT_INVALID",
                "subject-json-path, and the one field marked identifier: true",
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
                "the tls block: key-store, key-store-password-env, trust-store, trust-store-password-env and "
                    + "store-type",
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
        jsonKey(hints, "INVALID_CONFIG_SHAPE",
                "the block that the refusal names",
                "description: {alias-description: Customer records}");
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
