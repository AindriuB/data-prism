package io.github.aindriub.dataprism.spring.boot;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static io.github.aindriub.dataprism.spring.boot.DefaultedSettingsConfigurationTest.required;
import static io.github.aindriub.dataprism.spring.boot.DefaultedSettingsConfigurationTest.root;
import static io.github.aindriub.dataprism.spring.boot.DefaultedSettingsConfigurationTest.runner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The JWT settings and the audit writer id come from the Spring properties the developer already has. */
class SpringDerivedSettingsTest {
    private static final String ISSUER = "https://issuer.example";

    /** The decoder the starter's edges build, from the derived settings: the one JwtDecoder bean. */
    @Configuration(proxyBeanMethods = false)
    static class DecoderConfiguration {
        @Bean
        JwtDecoder jwtDecoder(DataPrismProperties properties) {
            return JwtDecoderSupport.buildJwtDecoder(properties);
        }
    }

    private static Map<String, String> derived() {
        Map<String, String> properties = required();
        properties.put("spring.security.oauth2.resourceserver.jwt.audiences", "mcp,mcp-alt");
        return properties;
    }

    @Test
    void the_jwt_settings_are_read_from_spring_s_keys_and_one_decoder_exists() {
        runner(derived()).withUserConfiguration(DecoderConfiguration.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result).hasSingleBean(JwtDecoder.class);
            SecurityProperties.Jwt jwt = result.getBean(DataPrismProperties.class).getSecurity().effectiveJwt();
            assertThat(jwt.getIssuer()).isEqualTo(ISSUER);
            assertThat(jwt.getAudiences()).containsExactly("mcp", "mcp-alt");
            assertThat(jwt.getJwkSetUri()).isEqualTo("https://issuer.example/jwks");
            assertThat(jwt.getIssuerDiscoveryUri()).isNull();
        });
    }

    @Test
    void with_no_jwk_set_uri_keys_come_from_issuer_discovery() {
        Map<String, String> properties = derived();
        properties.remove("spring.security.oauth2.resourceserver.jwt.jwk-set-uri");
        runner(properties).run(result -> {
            assertThat(result).hasNotFailed();
            SecurityProperties.Jwt jwt = result.getBean(DataPrismProperties.class).getSecurity().effectiveJwt();
            assertThat(jwt.getJwkSetUri()).isNull();
            assertThat(jwt.getIssuerDiscoveryUri()).isEqualTo(ISSUER + "/.well-known/openid-configuration");
        });
    }

    @Test
    void a_plain_http_non_local_issuer_is_refused_with_the_location_code() {
        Map<String, String> properties = derived();
        properties.remove("spring.security.oauth2.resourceserver.jwt.jwk-set-uri");
        properties.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", "http://issuer.example");
        runner(properties).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith("INVALID_JWT_LOCATION");
        });
    }

    /**
     * The decoder checks what was derived: the listed audiences and the issuer. Keys are served from a local
     * server so a signed token can be verified; startup validation is not run against that http location.
     */
    @Test
    void the_derived_decoder_accepts_a_listed_audience_and_rejects_an_unlisted_audience_and_another_issuer()
            throws Exception {
        RSAKey key = new RSAKeyGenerator(2048).keyID("fixture").generate();
        byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (var body = exchange.getResponseBody()) {
                body.write(jwks);
            }
        });
        server.start();
        try {
            DataPrismProperties properties = new DataPrismProperties();
            SecurityProperties.Jwt jwt = properties.getSecurity().effectiveJwt();
            jwt.setIssuer(ISSUER);
            jwt.setAudiences(List.of("mcp", "mcp-alt"));
            jwt.setJwkSetUri("http://127.0.0.1:" + server.getAddress().getPort() + "/jwks");
            JwtDecoder decoder = JwtDecoderSupport.buildJwtDecoder(properties);

            assertThat(decoder.decode(token(key, ISSUER, "mcp-alt")).getSubject()).isEqualTo("someone");
            assertThatThrownBy(() -> decoder.decode(token(key, ISSUER, "other-audience")))
                    .isInstanceOf(BadJwtException.class);
            assertThatThrownBy(() -> decoder.decode(token(key, "https://another-issuer.example", "mcp")))
                    .isInstanceOf(BadJwtException.class);
        } finally {
            server.stop(0);
        }
    }

    private static String token(RSAKey key, String issuer, String audience) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject("someone")
                        .expirationTime(new Date(System.currentTimeMillis() + 60_000)).build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    // ---- the audit writer id ---------------------------------------------------------------------------------

    @Test
    void the_writer_id_defaults_to_the_application_name_and_an_explicit_value_wins() {
        Map<String, String> properties = required();
        properties.remove("dataprism.audit.writer-id");
        runner(properties).withPropertyValues("spring.application.name=library-loans").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(DataPrismProperties.class).getAudit().getWriterId()).isEqualTo("library-loans");
        });
        runner(properties).withPropertyValues("spring.application.name=library-loans",
                "dataprism.audit.writer-id=explicit").run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(result.getBean(DataPrismProperties.class).getAudit().getWriterId())
                            .isEqualTo("explicit");
                });
    }

    @Test
    void neither_set_refuses_and_a_derived_value_with_a_slash_is_refused() {
        Map<String, String> properties = required();
        properties.remove("dataprism.audit.writer-id");
        runner(properties).run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_AUDIT_WRITER"));
        runner(properties).withPropertyValues("spring.application.name=a/b").run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("INVALID_AUDIT_WRITER"));
    }

    // ---- the retired dataprism.security.jwt keys -------------------------------------------------------------

    @Test
    void any_dataprism_security_jwt_key_is_refused_naming_the_spring_key_and_no_value() {
        for (String key : List.of("issuer", "audience", "jwk-set-uri", "issuer-discovery-uri")) {
            runner(derived()).withPropertyValues("dataprism.security.jwt." + key + "=https://leaky-value.example")
                    .run(result -> {
                        assertThat(result).hasFailed();
                        String message = root(result.getStartupFailure()).getMessage();
                        assertThat(message).startsWith("JWT_SETTINGS_MOVED")
                                .contains("spring.security.oauth2.resourceserver.jwt.issuer-uri")
                                .doesNotContain("leaky-value");
                    });
        }
    }
}
