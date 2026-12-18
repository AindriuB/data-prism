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
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureOrder;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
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
    private static final String BOOT_CONFIGURATION =
            "org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration";

    private static Path directory;
    private static HttpsServer server;
    private static SSLSocketFactory previousFactory;
    private static RSAKey key;
    private static String discoveredJwksUri;
    private static String issuer;

    /** An application decoder: ours and Boot's must both back off. */
    @Configuration(proxyBeanMethods = false)
    static class ApplicationDecoder {
        @Bean
        JwtDecoder applicationDecoder() {
            return token -> {
                throw new BadJwtException("test");
            };
        }
    }

    /** A local HTTPS issuer. Its certificate is generated now and trusted only while this class runs. */
    @BeforeAll
    static void startFixtureIssuer() throws Exception {
        directory = Files.createTempDirectory("fixture-issuer");
        Path keystore = directory.resolve("fixture.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048", "-validity", "1",
                "-dname", "CN=localhost", "-ext", "san=dns:localhost,ip:127.0.0.1", "-storetype", "PKCS12",
                "-keystore", keystore.toString(), "-storepass", "fixture-pass")
                .redirectErrorStream(true).start();
        keytool.getInputStream().readAllBytes();
        assertThat(keytool.waitFor()).isZero();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(keystore)) {
            store.load(in, "fixture-pass".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, "fixture-pass".toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);

        key = new RSAKeyGenerator(2048).keyID("fixture").generate();
        byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        String base = "https://localhost:" + server.getAddress().getPort();
        issuer = base;
        discoveredJwksUri = base + "/jwks";
        respond("/jwks", jwks);
        respond("/.well-known/openid-configuration",
                ("{\"issuer\":\"" + base + "\",\"jwks_uri\":\"" + discoveredJwksUri + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        respond("/plain/.well-known/openid-configuration",
                ("{\"issuer\":\"" + base + "/plain\",\"jwks_uri\":\"http://localhost/jwks\"}")
                        .getBytes(StandardCharsets.UTF_8));
        respond("/mismatch/.well-known/openid-configuration",
                ("{\"issuer\":\"" + base + "/other\",\"jwks_uri\":\"" + discoveredJwksUri + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        server.start();
        previousFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
        HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
    }

    @AfterAll
    static void stopFixtureIssuer() throws Exception {
        if (previousFactory != null) {
            HttpsURLConnection.setDefaultSSLSocketFactory(previousFactory);
        }
        if (server != null) {
            server.stop(0);
        }
        if (directory != null) {
            try (var files = Files.walk(directory)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    private static void respond(String path, byte[] body) {
        server.createContext(path, exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
    }

    private static Map<String, String> derived() {
        Map<String, String> properties = required();
        properties.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", issuer);
        properties.put("spring.security.oauth2.resourceserver.jwt.audiences", "mcp,mcp-alt");
        properties.put("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", discoveredJwksUri);
        return properties;
    }

    /** The application, with Boot's own resource-server auto-configuration loaded beside ours. */
    private static WebApplicationContextRunner withBoot(Map<String, String> properties) {
        return runner(properties).withConfiguration(AutoConfigurations.of(OAuth2ResourceServerAutoConfiguration.class));
    }

    @Test
    void the_decoder_is_ordered_before_boot_s_by_name_and_the_main_class_is_last_and_unordered_against_it() {
        AutoConfiguration decoder = JwtDecoderSupport.Configuration.class.getAnnotation(AutoConfiguration.class);
        assertThat(decoder.beforeName()).containsExactly(OAuth2ResourceServerAutoConfiguration.class.getName())
                .containsExactly(BOOT_CONFIGURATION);
        assertThat(JwtDecoderSupport.Configuration.class.getAnnotation(AutoConfigureOrder.class).value())
                .isEqualTo(Ordered.LOWEST_PRECEDENCE);
        assertThat(DataPrismAutoConfiguration.class.getAnnotation(AutoConfiguration.class).beforeName()).isEmpty();
        assertThat(DataPrismAutoConfiguration.class.getAnnotation(AutoConfigureOrder.class).value())
                .isEqualTo(Ordered.LOWEST_PRECEDENCE);
    }

    @Test
    void an_unordered_extension_decoder_is_the_only_decoder() {
        withBoot(derived()).withConfiguration(AutoConfigurations.of(org.acme.OrgAcme.Decoder.class)).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("acmeJwtDecoder");
        });
    }

    @Test
    void with_a_jwk_set_uri_our_decoder_is_the_only_one_and_checks_audience_and_issuer() throws Exception {
        withBoot(derived()).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("dataPrismJwtDecoder");
            SecurityProperties.Jwt jwt = result.getBean(DataPrismProperties.class).getSecurity().effectiveJwt();
            assertThat(jwt.getIssuer()).isEqualTo(issuer);
            assertThat(jwt.getAudiences()).containsExactly("mcp", "mcp-alt");
            assertThat(jwt.getIssuerDiscoveryUri()).isNull();
            assertDecoderChecks(result.getBean(JwtDecoder.class));
        });
    }

    @Test
    void with_no_jwk_set_uri_keys_come_from_issuer_discovery_through_our_decoder() {
        Map<String, String> properties = derived();
        properties.remove("spring.security.oauth2.resourceserver.jwt.jwk-set-uri");
        withBoot(properties).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("dataPrismJwtDecoder");
            SecurityProperties.Jwt jwt = result.getBean(DataPrismProperties.class).getSecurity().effectiveJwt();
            assertThat(jwt.getJwkSetUri()).isNull();
            assertThat(jwt.getIssuerDiscoveryUri()).isEqualTo(issuer + "/.well-known/openid-configuration");
            assertDecoderChecks(result.getBean(JwtDecoder.class));
        });
    }

    /** Boot's decoder would not look at the discovered location; ours refuses it at startup. */
    @Test
    void a_discovered_plain_http_jwks_location_is_refused_at_startup() {
        Map<String, String> properties = derived();
        properties.remove("spring.security.oauth2.resourceserver.jwt.jwk-set-uri");
        properties.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", issuer + "/plain");
        withBoot(properties).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith("JWT_DISCOVERY_FAILED");
        });
    }

    @Test
    void discovery_metadata_naming_another_issuer_is_refused_at_startup() {
        Map<String, String> properties = derived();
        properties.remove("spring.security.oauth2.resourceserver.jwt.jwk-set-uri");
        properties.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", issuer + "/mismatch");
        withBoot(properties).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith("JWT_DISCOVERY_FAILED")
                    .contains("metadata issuer does not match");
        });
    }

    @Test
    void an_application_decoder_is_the_only_decoder() {
        withBoot(derived()).withUserConfiguration(ApplicationDecoder.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("applicationDecoder");
        });
    }

    @Test
    void without_the_decoder_class_the_http_transport_does_not_start_open() {
        runner(derived()).withClassLoader(new FilteredClassLoader(JwtDecoder.class)).run(result -> {
            assertThat(result).hasFailed();
            // The chain needs a JwtDecoder; with none it cannot be built, so the context does not start open.
            assertThat(root(result.getStartupFailure()).getMessage()).contains("JwtDecoder");
        });
    }

    /** Stands in for the validation bean the decoder bean waits for, and supplies the properties. */
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DataPrismProperties.class)
    static class PropertiesOnly {
        @Bean
        Object dataPrismPropertiesValidated() {
            return new Object();
        }
    }

    @Test
    void the_decoder_configuration_creates_no_decoder_outside_a_servlet_web_application() {
        Map<String, String> properties = derived();
        new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class, EffectiveSettingsReport.Wiring.class,
                        JwtDecoderSupport.Configuration.class)
                .withPropertyValues(properties.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                        .toArray(String[]::new))
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(result).doesNotHaveBean("dataPrismJwtDecoder");
                });
        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class, EffectiveSettingsReport.Wiring.class,
                        JwtDecoderSupport.Configuration.class)
                .withPropertyValues(properties.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                        .toArray(String[]::new))
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(result).hasBean("dataPrismJwtDecoder");
                });
    }

    @Test
    void a_missing_issuer_or_audiences_refuse_with_their_codes_and_a_plain_http_issuer_with_the_location_code() {
        Map<String, String> noIssuer = derived();
        noIssuer.remove("spring.security.oauth2.resourceserver.jwt.issuer-uri");
        withBoot(noIssuer).run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_JWT_ISSUER"));
        Map<String, String> noAudience = derived();
        noAudience.remove("spring.security.oauth2.resourceserver.jwt.audiences");
        withBoot(noAudience).run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_JWT_AUDIENCE"));
        Map<String, String> plain = derived();
        plain.remove("spring.security.oauth2.resourceserver.jwt.jwk-set-uri");
        plain.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", "http://issuer.example");
        withBoot(plain).run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("INVALID_JWT_LOCATION"));
    }

    /** Our decoder reads neither key, so a set one refuses at startup, before any discovery request. */
    @Test
    void spring_jwt_keys_our_decoder_does_not_read_refuse_naming_the_key_and_no_value() {
        String prefix = "spring.security.oauth2.resourceserver.jwt.";
        for (String key : List.of("jws-algorithms", "jws-algorithms[0]", "public-key-location")) {
            for (boolean discovery : List.of(false, true)) {
                Map<String, String> properties = derived();
                if (discovery) {
                    properties.remove(prefix + "jwk-set-uri");
                    properties.put(prefix + "issuer-uri", "https://unreachable.invalid");
                }
                properties.put(prefix + key, "leaky-value");
                withBoot(properties).run(result -> {
                    assertThat(result).hasFailed();
                    String message = root(result.getStartupFailure()).getMessage();
                    assertThat(message).startsWith("JWT_SETTINGS_UNSUPPORTED")
                            .contains(prefix + key.replaceAll("\\[0\\]", ""))
                            .doesNotContain("leaky-value");
                });
            }
        }
    }

    @Test
    void an_application_decoder_is_unaffected_by_the_unsupported_keys() {
        Map<String, String> properties = derived();
        properties.put("spring.security.oauth2.resourceserver.jwt.jws-algorithms", "RS512");
        withBoot(properties).withUserConfiguration(ApplicationDecoder.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("applicationDecoder");
        });
    }

    private static void assertDecoderChecks(JwtDecoder decoder) throws Exception {
        assertThat(decoder.decode(token(issuer, "mcp-alt")).getSubject()).isEqualTo("someone");
        assertThatThrownBy(() -> decoder.decode(token(issuer, "other-audience")))
                .isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> decoder.decode(token("https://another-issuer.example", "mcp")))
                .isInstanceOf(BadJwtException.class);
    }

    private static String token(String tokenIssuer, String audience) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer(tokenIssuer).audience(audience).subject("someone")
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
