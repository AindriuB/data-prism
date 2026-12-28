package io.github.aindriub.dataprism.spring.boot;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * Three keys that no production code reads refuse startup. The source credential references, which a
 * deployment's own adapter may read, are only shape-checked.
 */
class UnreadSettingsRefusalTest {

    private static final String TTL = "dataprism.hazelcast.identity-cache-ttl";
    private static final String AUDIT = "dataprism.audit.credential-reference";
    private static final String METRICS = "dataprism.metrics.registry-reference";

    @ParameterizedTest
    @CsvSource({
            "HTTP,  " + TTL + ",     PT7M13S,         INVALID_HAZELCAST_TTL",
            "STDIO, " + TTL + ",     PT7M13S,         INVALID_HAZELCAST_TTL",
            "HTTP,  " + AUDIT + ",   AUDIT_REF_71,    INVALID_AUDIT_REFERENCE",
            "STDIO, " + AUDIT + ",   AUDIT_REF_71,    INVALID_AUDIT_REFERENCE",
            "HTTP,  " + METRICS + ", REGISTRY_REF_71, INVALID_METRICS_REFERENCE",
            "STDIO, " + METRICS + ", REGISTRY_REF_71, INVALID_METRICS_REFERENCE"})
    void aValueRefusesStartupAndIsNotQuoted(TransportProperties.Mode mode, String key, String value, String code) {
        DataPrismProperties properties = bound(mode, key, value);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(DataPrismConfigurationException.class)
                .hasMessageStartingWith(code + ":")
                .hasMessageContaining(key)
                .hasMessageContaining("remove it")
                .hasMessageNotContaining(value);
    }

    @ParameterizedTest
    @CsvSource({
            "HTTP,  " + TTL + ",     PT0S,  INVALID_HAZELCAST_TTL",
            "STDIO, " + TTL + ",     -PT1S, INVALID_HAZELCAST_TTL",
            "HTTP,  " + AUDIT + ",   '  ',  INVALID_AUDIT_REFERENCE",
            "STDIO, " + AUDIT + ",   '',    INVALID_AUDIT_REFERENCE",
            "HTTP,  " + METRICS + ", '  ',  INVALID_METRICS_REFERENCE",
            "STDIO, " + METRICS + ", '',    INVALID_METRICS_REFERENCE"})
    void theValuesRefusedBeforeKeepTheirCode(TransportProperties.Mode mode, String key, String value, String code) {
        DataPrismProperties properties = bound(mode, key, value);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(DataPrismConfigurationException.class)
                .hasMessageStartingWith(code + ":");
    }

    @Test
    void aProtectedDeploymentWithNoneOfThemStarts() {
        assertThatCode(protectedDeployment()::validate).doesNotThrowAnyException();
    }

    @Test
    void bothMtlsReferencesStillStart() {
        DataPrismProperties properties = protectedDeployment();
        SourceProperties.Mtls mtls = properties.getSources().get("customer").getMtls();
        mtls.setKeyReference("CUSTOMER_MTLS_KEY_REF");
        mtls.setTrustReference("CUSTOMER_MTLS_TRUST_REF");

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void aServiceCredentialReferenceStillStarts() {
        DataPrismProperties properties = protectedDeployment();
        properties.getSources().get("customer").setServiceCredentialReference("CUSTOMER_CREDENTIAL_REF");

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({"CUSTOMER_MTLS_KEY_REF,", ",CUSTOMER_MTLS_TRUST_REF"})
    void oneMtlsReferenceWithoutTheOtherIsStillRefused(String keyReference, String trustReference) {
        DataPrismProperties properties = protectedDeployment();
        SourceProperties.Mtls mtls = properties.getSources().get("customer").getMtls();
        mtls.setKeyReference(keyReference);
        mtls.setTrustReference(trustReference);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(DataPrismConfigurationException.class)
                .hasMessageStartingWith("INVALID_SOURCE_MTLS:");
    }

    /** The key goes through the binder, as it would from application.yaml. */
    private static DataPrismProperties bound(TransportProperties.Mode mode, String key, String value) {
        DataPrismProperties properties;
        if (mode == TransportProperties.Mode.STDIO) {
            properties = new DataPrismProperties();
            properties.getTransport().setMode(mode);
            properties.getTransport().setFixtureDevelopment(true);
        } else {
            properties = protectedDeployment();
        }
        new Binder(new MapConfigurationPropertySource(Map.of(key, value)))
                .bind("dataprism", Bindable.ofInstance(properties));
        return properties;
    }

    private static DataPrismProperties protectedDeployment() {
        DataPrismProperties properties = new DataPrismProperties();
        properties.getSecurity().effectiveJwt().setIssuer("https://issuer.example");
        properties.getSecurity().effectiveJwt().setAudiences(List.of("mcp"));
        properties.getSecurity().effectiveJwt().setJwkSetUri("https://issuer.example/jwks");
        properties.getSecurity().getCallerClaims().setPrincipal("sub");
        properties.getSecurity().getCallerClaims().setRoles("roles");
        properties.getSecurity().getCallerClaims().setInvestigation("case_id");
        properties.getSecurityPolicy().setPurposes(List.of("investigation"));
        properties.getSecurityPolicy().setRoles(Map.of("investigator", List.of("GET_ENTITY_CONTEXT")));
        properties.getSecurityPolicy().setRoleSources(Map.of("investigator", List.of("*")));
        properties.getPrivacy().setProfile("DEFAULT");
        properties.getPrivacy().setScopeLifetime(Duration.ofHours(8));
        properties.getPrivacy().getHmacKey().setKeyId("v1");
        properties.getPrivacy().getHmacKey().setEnvironmentVariable("DATAPRISM_HMAC_KEY_REF");
        properties.getAudit().setSink("approved-sink");
        properties.getAudit().setWriterId("test");
        properties.getMetrics().setSink("micrometer");
        properties.getHazelcast().setTopology("single-node");
        SourceProperties source = new SourceProperties();
        source.setBaseUrl("https://customer.example");
        source.setTimeout(Duration.ofSeconds(2));
        properties.getSources().put("customer", source);
        return properties;
    }
}
