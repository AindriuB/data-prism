package io.github.aindriub.dataprism.example.embedded;

import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.example.StubCustomerAdapter;
import io.github.aindriub.dataprism.example.http.MicrometerPrivacyMetrics;
import io.github.aindriub.dataprism.spring.boot.DataPrismProperties;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtCallerContextExtractor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;

/**
 * An application that embeds the starter with its own {@code @SpringBootApplication} and its own beans, in a
 * package of its own so that nothing from the example server is scanned.
 */
@SpringBootApplication
class EmbeddedApplication {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/health").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(jwtDecoder)))
                .build();
    }

    @Bean
    McpTransportContextExtractor<HttpServletRequest> jwtCallerContextExtractor(DataPrismProperties properties) {
        return new JwtCallerContextExtractor(properties);
    }

    @Bean
    HmacKeyReferenceResolver hmacKeyReferenceResolver() {
        return (keyId, reference) ->
                "embedded-test-only-key-material-longer-than-thirty-two-bytes".getBytes(StandardCharsets.UTF_8);
    }

    @Bean
    PrivacyMetrics privacyMetrics() {
        return new MicrometerPrivacyMetrics(new SimpleMeterRegistry());
    }

    /** A Java-first adapter, present only when the test asks for the mixed case. */
    @Bean
    @ConditionalOnProperty("embedded.java-adapter")
    DataSourceAdapter<?> customerAdapter() {
        return new StubCustomerAdapter();
    }

    /** The application's own engine, which exposes no model: it refuses every Java-first record. */
    @Bean
    @ConditionalOnProperty("embedded.refusing-engine")
    io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine ownEngine(
            io.github.aindriub.dataprism.core.policy.PrivacyPolicyResolver policy,
            io.github.aindriub.dataprism.core.spi.SyntheticValueSource synthetics,
            io.github.aindriub.dataprism.core.spi.ValueTokenSource tokens) {
        io.github.aindriub.dataprism.core.spi.FieldMetadataResolver none =
                new io.github.aindriub.dataprism.core.spi.FieldMetadataResolver() {
                    @Override
                    public java.util.List<io.github.aindriub.dataprism.core.model.FieldMetadata> resolve(Class<?> type) {
                        return java.util.List.of();
                    }

                    @Override
                    public boolean exposed(Class<?> type) {
                        return false;
                    }
                };
        return new io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine(none, policy, synthetics, tokens);
    }

    /** The application's own fingerprinter, over a key of its own that the framework's key provider does not hold. */
    @Bean
    @ConditionalOnProperty("embedded.own-fingerprinter")
    io.github.aindriub.dataprism.orchestration.ParameterFingerprinter ownFingerprinter() {
        return new io.github.aindriub.dataprism.orchestration.ParameterFingerprinter(
                keyId -> "embedded-own-audit-key-material-longer-than-thirty-two-bytes"
                        .getBytes(StandardCharsets.UTF_8));
    }

    /** The application's own HTTP client, injected by type below; the connector's must not compete with it. */
    @Bean
    @ConditionalOnProperty("embedded.own-rest-client")
    RestClient crmClient() {
        return RestClient.create();
    }

    @Bean
    @ConditionalOnProperty("embedded.own-rest-client")
    OwnClientUser ownClientUser(RestClient client) {
        return new OwnClientUser(client);
    }

    /** The application's own {@code Set<String>}, injected by type below; the connector's must not compete. */
    @Bean
    @ConditionalOnProperty("embedded.own-string-set")
    java.util.Set<String> regions() {
        return java.util.Set.of("eu");
    }

    @Bean
    @ConditionalOnProperty("embedded.own-string-set")
    OwnSetUser ownSetUser(java.util.Set<String> allowed) {
        return new OwnSetUser(allowed);
    }

    /** The application's own {@code List<String>}, injected by type below; the connector's list must not compete. */
    @Bean
    @ConditionalOnProperty("embedded.own-string-list")
    java.util.List<String> channels() {
        return java.util.List.of("web");
    }

    @Bean
    @ConditionalOnProperty("embedded.own-string-list")
    OwnListUser ownListUser(java.util.List<String> allowed) {
        return new OwnListUser(allowed);
    }

    record OwnListUser(java.util.List<String> allowed) {
    }

    record OwnSetUser(java.util.Set<String> allowed) {
    }

    /** A bean of the application's that takes a {@code RestClient} by type. */
    record OwnClientUser(RestClient client) {
    }
}
