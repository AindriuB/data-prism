package io.github.aindriub.dataprism.spring.boot;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.mcp.DataPrismMcpServer;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The auto-configured MCP chain, catch-all chain and caller-context extractor, driven through the
 * {@code springSecurityFilterChain} filter with a signed token, so a 401 comes from the real chain and decoder.
 * The application supplies only the decoder's key, so the audience check is a test validator; the starter's own
 * decoder is covered by the server's boundary test.
 */
class McpSecurityAutoConfigurationTest {

    private static final String ISSUER = "https://issuer.example";
    private static final String MCP = "/mcp";
    private static final RSAKey KEY = key();
    private static final List<AuditEvent> AUDITED = new CopyOnWriteArrayList<>();
    private static final AtomicInteger SOURCE_CALLS = new AtomicInteger();

    private record Outcome(int status, boolean reached) { }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String token(String audience) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), new JWTClaimsSet.Builder()
                .issuer(ISSUER).subject("synthetic-principal").audience(audience)
                .expirationTime(new Date(System.currentTimeMillis() + 600_000)).build());
        jwt.sign(new RSASSASigner(KEY));
        return jwt.serialize();
    }

    /** A decoder that checks the signature, expiry, issuer and the {@code mcp} audience. */
    @Configuration(proxyBeanMethods = false)
    static class Decoder {
        @Bean
        JwtDecoder testDecoder() throws Exception {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(),
                    new JwtIssuerValidator(ISSUER),
                    new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains("mcp"))));
            return decoder;
        }
    }

    /** The reviewed integrations with no extractor of the application's own, so ours is the one in use. */
    @Configuration(proxyBeanMethods = false)
    static class Served {
        @Bean DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                @Override public String sourceName() { return "customer"; }
                @Override public Class<TestPayload> responseType() { return TestPayload.class; }
                @Override public TestPayload fetch(DataRequest request) {
                    SOURCE_CALLS.incrementAndGet();
                    return new TestPayload("SOURCE-VALUE-MUST-NOT-LEAK");
                }
            };
        }
        @Bean IdentityResolver identities() { return new PassThroughIdentityResolver(); }
        @Bean HmacKeyReferenceResolver keys() {
            return (id, reference) -> (reference + ":" + id + ":resolved-key-material").getBytes(StandardCharsets.UTF_8);
        }
        @Bean AuditSink audit() { return AUDITED::add; }
        @Bean PrivacyMetrics metrics() { return PrivacyMetrics.none(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class AdminOnlyChain {
        @Bean SecurityFilterChain adminChain(HttpSecurity http) throws Exception {
            http.securityMatcher(request -> request.getRequestURI().startsWith("/admin/"))
                    .csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }

    /** An application catch-all that permits everything, at the default (lowest) precedence. */
    @Configuration(proxyBeanMethods = false)
    static class PermitAllCatchAll {
        @Bean SecurityFilterChain permitAll(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }

    /** Test-only: bypasses our MCP chain for its path, as a misconfigured application would. Never copy this. */
    static final int BYPASS_ORDER = 5;

    @Configuration(proxyBeanMethods = false)
    static class BypassChain {
        @Bean @Order(BYPASS_ORDER) SecurityFilterChain bypass(HttpSecurity http) throws Exception {
            http.securityMatcher(request -> MCP.equals(request.getRequestURI()))
                    .csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ApplicationExtractor {
        @Bean McpTransportContextExtractor<HttpServletRequest> applicationExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }

    private static WebApplicationContextRunner runner(Class<?>... applicationConfiguration) {
        AUDITED.clear();
        SOURCE_CALLS.set(0);
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(Decoder.class, Served.class)
                .withUserConfiguration(applicationConfiguration)
                .withPropertyValues(
                        "spring.security.oauth2.resourceserver.jwt.issuer-uri=" + ISSUER,
                        "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                        "dataprism.security.caller-claims.principal=sub", "dataprism.security.caller-claims.roles=roles",
                        "dataprism.security.caller-claims.investigation=case_id",
                        "dataprism.security-policy.case-authorisation=token-trusted",
                        "dataprism.security-policy.client-allowlist=unrestricted",
                        "dataprism.security-policy.purposes[0]=investigation",
                        "dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                        "dataprism.security-policy.role-sources.investigator[0]=*",
                        "dataprism.privacy.profile=DEFAULT", "dataprism.privacy.scope-lifetime=8h",
                        "dataprism.privacy.hmac-key.key-id=v1",
                        "dataprism.privacy.hmac-key.environment-variable=DATAPRISM_HMAC_KEY_REF",
                        "dataprism.audit.sink=approved-sink", "dataprism.audit.writer-id=test",
                        "dataprism.metrics.sink=micrometer", "dataprism.hazelcast.topology=single-node",
                        "dataprism.sources.customer.base-url=https://customer.example",
                        "dataprism.sources.customer.timeout=2s");
    }

    private static Outcome call(ApplicationContext context, String method, String path, String bearer)
            throws Exception {
        Filter proxy = context.getBean("springSecurityFilterChain", Filter.class);
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        if (bearer != null) {
            request.addHeader("Authorization", "Bearer " + bearer);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        proxy.doFilter(request, response, chain);
        return new Outcome(response.getStatus(), chain.getRequest() != null);
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "GET,/mcp,401", "POST,/mcp,401", "GET,/some/application/path,401", "POST,/some/application/path,401",
            "GET,/health,200", "GET,/actuator/health,200", "GET,/actuator/health/liveness,200",
            "GET,/actuator/health/readiness,200",
            "POST,/health,401", "GET,/actuator/health/db,401", "GET,/actuator/health/other,401",
            "GET,/actuator/info,401", "GET,/actuator/env,401", "GET,/mcp/x,401", "GET,/mcp/,401",
            "GET,/health/,401", "GET,/actuator/health/,401", "GET,/actuator/health/liveness/,401",
            "GET,/actuator/health/readiness/,401"})
    void with_no_application_security_a_request_with_no_token_is_decided_by_the_default_chains(
            String method, String path, int expected) {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            Outcome outcome = call(context, method, path, null);
            assertThat(outcome.status()).isEqualTo(expected);
            assertThat(outcome.reached()).isEqualTo(expected == 200);
        });
    }

    /** The ERROR permit is in both chains: /mcp is decided by the MCP chain, the other path by the catch-all. */
    @ParameterizedTest
    @ValueSource(strings = {"/mcp", "/some/application/path"})
    void an_error_dispatch_with_no_token_passes_the_default_chains_and_keeps_its_status(String path) {
        runner().run(context -> {
            Filter proxy = context.getBean("springSecurityFilterChain", Filter.class);
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.setServletPath(path);
            request.setDispatcherType(DispatcherType.ERROR);
            MockHttpServletResponse response = new MockHttpServletResponse();
            response.setStatus(404);
            MockFilterChain chain = new MockFilterChain();
            proxy.doFilter(request, response, chain);
            assertThat(chain.getRequest()).isNotNull();
            assertThat(response.getStatus()).isEqualTo(404);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/*", "/mcp/*", "/mcp/**", "/mcp*", "/m*cp", "mcp", "//mcp", "/mcp?x"})
    void an_http_path_that_is_not_one_exact_path_is_refused_without_echoing_it(String path) {
        runner().withPropertyValues("dataprism.transport.http.path=" + path).run(context -> {
            assertThat(context).hasFailed();
            Throwable failure = context.getStartupFailure();
            while (failure.getCause() != null && !(failure instanceof DataPrismConfigurationException)) {
                failure = failure.getCause();
            }
            assertThat(failure).isInstanceOf(DataPrismConfigurationException.class);
            assertThat(((DataPrismConfigurationException) failure).code()).isEqualTo("INVALID_HTTP_PATH");
            assertThat(String.valueOf(failure.getMessage())).doesNotContain(path);
        });
    }

    /** The positive side of the refusal above: a valid path is accepted, and the chain then follows it. */
    @ParameterizedTest
    @ValueSource(strings = {"/mcp", "/api/mcp"})
    void a_valid_http_path_starts_and_the_chain_protects_it(String path) {
        runner().withPropertyValues("dataprism.transport.http.path=" + path).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(call(context, "POST", path, null)).isEqualTo(new Outcome(401, false));
            assertThat(call(context, "POST", path, token("mcp")).reached()).isTrue();
        });
    }

    /**
     * The chain matches the decoded servlet path. The mock chain answers any request that gets past the filter,
     * as a stand-in servlet would, so a raw-URI matcher shows as {@code reached} with no chain deciding.
     */
    @ParameterizedTest
    @ValueSource(strings = {"/%6Dcp", "/%6dcp", "/m%63p"})
    void a_percent_encoded_mcp_path_with_no_token_is_decided_by_our_chain(String raw) {
        runner(AdminOnlyChain.class).run(context -> {
            Filter proxy = context.getBean("springSecurityFilterChain", Filter.class);
            MockHttpServletRequest request = new MockHttpServletRequest("POST", raw);
            request.setServletPath(MCP);
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            proxy.doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(chain.getRequest()).isNull();
        });
    }

    @Test
    void a_path_parameter_form_of_the_mcp_path_with_no_token_is_refused() {
        runner(AdminOnlyChain.class).run(context -> {
            Filter proxy = context.getBean("springSecurityFilterChain", Filter.class);
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/;/mcp");
            request.setServletPath("/;/mcp");
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            try {
                proxy.doFilter(request, response, chain);
            } catch (org.springframework.security.web.firewall.RequestRejectedException refused) {
                return;
            }
            assertThat(response.getStatus()).isIn(400, 401);
            assertThat(chain.getRequest()).isNull();
        });
    }

    @Test
    void a_valid_token_reaches_the_transport_and_a_wrong_audience_token_is_refused() {
        runner().run(context -> {
            assertThat(call(context, "POST", MCP, token("mcp"))).isEqualTo(new Outcome(200, true));
            assertThat(call(context, "POST", MCP, token("other-audience"))).isEqualTo(new Outcome(401, false));
            assertThat(call(context, "GET", "/some/application/path", token("mcp")).reached()).isTrue();
            assertThat(call(context, "GET", "/some/application/path", token("other-audience")).status())
                    .isEqualTo(401);
        });
    }

    @Test
    void an_application_chain_removes_our_catch_all_and_never_our_mcp_chain() {
        runner(AdminOnlyChain.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasBean("dataPrismMcpSecurityChain").doesNotHaveBean("dataPrismCatchAllSecurityChain");
        });
    }

    @Test
    void an_application_chain_for_admin_decides_admin_alone_and_the_mcp_path_stays_protected() {
        runner(AdminOnlyChain.class).run(context -> {
            assertThat(call(context, "GET", "/admin/x", null)).isEqualTo(new Outcome(200, true));
            assertThat(call(context, "POST", MCP, null)).isEqualTo(new Outcome(401, false));
            assertThat(call(context, "POST", MCP, token("other-audience"))).isEqualTo(new Outcome(401, false));
            assertThat(call(context, "POST", MCP, token("mcp")).reached()).isTrue();
        });
    }

    @Test
    void an_application_catch_all_that_permits_everything_does_not_open_the_mcp_path() {
        runner(PermitAllCatchAll.class).run(context -> {
            assertThat(call(context, "POST", MCP, null)).isEqualTo(new Outcome(401, false));
            assertThat(call(context, "GET", "/elsewhere", null).reached()).isTrue();
        });
    }

    @Test
    void an_application_extractor_replaces_ours() {
        runner(ApplicationExtractor.class).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean("dataPrismJwtCallerContextExtractor");
            assertThat(context).hasBean("applicationExtractor");
        });
    }

    @Test
    void the_extractor_is_ours_when_the_application_supplies_none() {
        runner().run(context -> assertThat(context).hasBean("dataPrismJwtCallerContextExtractor"));
    }

    @Test
    void without_spring_security_web_classes_startup_refuses_missing_mcp_security() {
        runner().withClassLoader(new org.springframework.boot.test.context.FilteredClassLoader(HttpSecurity.class))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure())).startsWith("MISSING_MCP_SECURITY:")
                            .contains("HttpSecurity");
                });
    }

    @Test
    void with_the_auto_configuration_left_out_startup_refuses_missing_mcp_security() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class,
                        JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(Decoder.class, Served.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure())).startsWith("MISSING_MCP_SECURITY:");
                });
    }

    @Test
    void a_non_web_application_does_not_raise_missing_mcp_security() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class))
                .withUserConfiguration(Served.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure())).doesNotContain("MISSING_MCP_SECURITY");
                });
    }

    // --- Load order -----------------------------------------------------------------------------------------

    private static final Class<?>[] BOOT_WEB_SECURITY = {ServletWebSecurityAutoConfiguration.class,
            ManagementWebSecurityAutoConfiguration.class, OAuth2ResourceServerWebSecurityAutoConfiguration.class};

    /** The starter, an extension unordered by name, and optionally Boot's web security, sorted by Boot's sorter. */
    private static WebApplicationContextRunner withExtension(Class<?> extension, Class<?>... boot) {
        return runner().withConfiguration(AutoConfigurations.of(boot))
                .withConfiguration(AutoConfigurations.of(extension));
    }

    @ParameterizedTest
    @ValueSource(classes = {org.acme.OrgAcmeMcp.ConditionalExtractor.class, org.acme.OrgAcmeMcp.UnconditionalExtractor.class,
            uk.co.UkCoMcp.ConditionalExtractor.class, uk.co.UkCoMcp.UnconditionalExtractor.class})
    void an_extensions_extractor_is_the_only_one_and_the_transport_exists(Class<?> extension) {
        withExtension(extension).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(McpTransportContextExtractor.class)).hasSize(1)
                    .doesNotContainKey("dataPrismJwtCallerContextExtractor");
            assertThat(context).hasSingleBean(DataPrismMcpServer.HttpTransport.class);
        });
    }

    @ParameterizedTest
    @ValueSource(classes = {org.acme.OrgAcmeMcp.ConditionalChain.class, org.acme.OrgAcmeMcp.UnconditionalChain.class})
    void an_extensions_any_request_chain_removes_our_catch_all_and_the_mcp_path_stays_protected(Class<?> extension) {
        withExtension(extension, BOOT_WEB_SECURITY).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean("dataPrismCatchAllSecurityChain").hasBean("dataPrismMcpSecurityChain");
            assertThat(call(context, "POST", MCP, null)).isEqualTo(new Outcome(401, false));
        });
    }

    @Test
    void with_boots_web_security_loaded_and_no_application_chain_only_our_two_chains_exist() {
        runner().withConfiguration(AutoConfigurations.of(BOOT_WEB_SECURITY)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(SecurityFilterChain.class).keySet())
                    .containsExactlyInAnyOrder("dataPrismCatchAllSecurityChain", "dataPrismMcpSecurityChain");
            assertThat(call(context, "GET", "/health", null)).isEqualTo(new Outcome(200, true));
            assertThat(call(context, "GET", "/some/application/path", null)).isEqualTo(new Outcome(401, false));
        });
    }

    @Test
    void with_boots_security_not_loaded_the_transport_exists() {
        runner().run(context -> assertThat(context).hasNotFailed().hasSingleBean(DataPrismMcpServer.HttpTransport.class));
    }

    /** Boot's sorter, given a stand-in for the OAuth2 client class that is not on this classpath. */
    @Test
    void boots_sorter_places_the_wiring_before_the_oauth2_client_web_security_class() throws Exception {
        String oauth2Client = "org.springframework.boot.security.oauth2.client.autoconfigure.servlet."
                + "OAuth2ClientWebSecurityAutoConfiguration";
        AutoConfigurationMetadata standIn = (AutoConfigurationMetadata) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {AutoConfigurationMetadata.class}, (proxy, method, args) ->
                        switch (method.getName()) {
                            case "wasProcessed" -> oauth2Client.equals(args[0]);
                            case "getSet" -> args.length == 3 ? args[2] : java.util.Set.of();
                            case "getInteger" -> args[2];
                            default -> null;
                        });
        Class<?> sorterType = Class.forName("org.springframework.boot.autoconfigure.AutoConfigurationSorter");
        var constructor = sorterType.getDeclaredConstructor(
                org.springframework.core.type.classreading.MetadataReaderFactory.class, AutoConfigurationMetadata.class,
                java.util.function.UnaryOperator.class);
        constructor.setAccessible(true);
        var sorter = constructor.newInstance(
                new org.springframework.core.type.classreading.SimpleMetadataReaderFactory(), standIn,
                (java.util.function.UnaryOperator<String>) name -> name);
        var method = sorterType.getDeclaredMethod("getInPriorityOrder", java.util.Collection.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> order = (List<String>) method.invoke(sorter,
                List.of(oauth2Client, McpSecurityWiring.class.getName()));

        assertThat(order).containsExactly(McpSecurityWiring.class.getName(), oauth2Client);
    }

    @ImportAutoConfiguration({DataPrismAutoConfiguration.class, MetricsWiring.class, McpSecurityWiring.class,
            JwtDecoderSupport.Configuration.class})
    @Configuration(proxyBeanMethods = false)
    static class ImportsTheStarter {
    }

    private static final String EXCLUDE = "spring.autoconfigure.exclude=";
    private static final String STARTER = DataPrismAutoConfiguration.class.getName();
    private static final String DECODER = JwtDecoderSupport.Configuration.class.getName();
    private static final String WIRING = McpSecurityWiring.class.getName();
    private static final String METRICS = MetricsWiring.class.getName();

    @Test
    void the_fixture_lists_exactly_the_classes_the_starter_registers() throws Exception {
        java.util.Set<String> registered;
        try (var in = getClass().getResourceAsStream(
                "/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")) {
            registered = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines()
                    .map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(java.util.stream.Collectors.toSet());
        }
        java.util.Set<String> fixture = java.util.Arrays
                .stream(ImportsTheStarter.class.getAnnotation(ImportAutoConfiguration.class).value())
                .map(Class::getName).collect(java.util.stream.Collectors.toSet());
        assertThat(fixture).isEqualTo(registered);
    }

    @Test
    void with_all_four_classes_excluded_the_context_starts_with_no_bean_of_ours() {
        new WebApplicationContextRunner().withUserConfiguration(ImportsTheStarter.class)
                .withBean(io.micrometer.core.instrument.MeterRegistry.class,
                        io.micrometer.core.instrument.simple.SimpleMeterRegistry::new)
                .withPropertyValues(EXCLUDE + STARTER + "," + METRICS + "," + DECODER + "," + WIRING).run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeanDefinitionNames()).noneMatch(name -> name.startsWith("dataPrism"));
                    assertThat(context).doesNotHaveBean("dataPrismPrivacyMetrics");
                });
    }

    @Test
    void with_only_some_of_the_classes_excluded_startup_fails() {
        runner().withConfiguration(AutoConfigurations.of()).run(context -> assertThat(context).hasNotFailed());
        new WebApplicationContextRunner().withUserConfiguration(ImportsTheStarter.class, Decoder.class)
                .withPropertyValues(EXCLUDE + STARTER + "," + DECODER).run(context -> assertThat(context).hasFailed());
    }

    /**
     * Rule 2 backstop. A permit-all chain at order {@value #BYPASS_ORDER} (above our MCP chain's 10) bypasses
     * the chain for the MCP path; the tool still refuses a call with no authenticated caller.
     */
    @Test
    void with_the_chain_bypassed_the_tool_refuses_a_call_with_no_authenticated_caller() {
        runner(BypassChain.class).run(context -> {
            assertThat(context).hasNotFailed();
            var servlet = context.getBean(DataPrismMcpServer.HttpTransport.class).transportProvider();

            MockHttpServletResponse init = post(context, servlet, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                    + "\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},"
                    + "\"clientInfo\":{\"name\":\"synthetic-client\",\"version\":\"1\"}}}", null);
            // The bypass works: no chain refused the request and the transport answered it.
            assertThat(init.getStatus()).isEqualTo(200);
            String session = init.getHeader("Mcp-Session-Id");
            assertThat(session).isNotNull();
            post(context, servlet, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", session);

            MockHttpServletResponse response = post(context, servlet, "{\"jsonrpc\":\"2.0\",\"id\":2,"
                    + "\"method\":\"tools/call\",\"params\":{\"name\":\"get_entity_context\","
                    + "\"arguments\":{\"entityType\":\"CUSTOMER\",\"subjectId\":\"1\"}}}", session);
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(20))
                    .until(() -> response.getContentAsString().contains("\"id\":2") && !AUDITED.isEmpty());

            assertThat(response.getContentAsString()).contains("NO_AUTHENTICATED_CALLER")
                    .doesNotContain("SOURCE-VALUE-MUST-NOT-LEAK");
            assertThat(AUDITED).singleElement().satisfies(event -> {
                assertThat(event.principalId()).isEqualTo("unauthenticated");
                assertThat(event.clientId()).isEqualTo("unauthenticated");
                assertThat(event.policyDecision()).isEqualTo("DENY:NO_AUTHENTICATED_CALLER");
            });
            assertThat(SOURCE_CALLS).hasValue(0);
        });
    }

    private static MockHttpServletResponse post(ApplicationContext context, jakarta.servlet.Servlet servlet,
                                                String body, String session) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", MCP);
        request.setServletPath(MCP);
        request.setAsyncSupported(true);
        request.setContentType("application/json");
        request.addHeader("Accept", "application/json, text/event-stream");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        if (session != null) {
            request.addHeader("Mcp-Session-Id", session);
            request.addHeader("MCP-Protocol-Version", "2025-06-18");
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        context.getBean("springSecurityFilterChain", Filter.class)
                .doFilter(request, response, new MockFilterChain(servlet));
        return response;
    }

    private static String rootMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
    }
}
