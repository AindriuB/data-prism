package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.spring.boot.jwt.JwtCallerContextExtractor;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureOrder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.ClassUtils;

/**
 * The HTTP transport's security chains and caller-context extractor, for an application that writes none of
 * them. This is the one class of the starter, with {@code jwt.JwtDecoderSupport} and
 * {@code jwt.JwtCallerContextExtractor}, that builds Spring Security objects. The extractor itself is
 * {@link McpCallerContextWiring}, which {@link DataPrismAutoConfiguration} imports.
 *
 * <p>Registered when all of these hold: {@code dataprism.transport.mode} is {@code http} (the default), the
 * application is a servlet web application, and both
 * {@value #HTTP_SECURITY} and {@value #JWT_PROVIDER} are on the classpath. When the first two hold and the MCP
 * chain is still absent, {@link McpSecurityPreflight} refuses startup with {@code MISSING_MCP_SECURITY}.
 *
 * <ul>
 *   <li>{@code dataPrismMcpSecurityChain} matches exactly {@code dataprism.transport.http.path} and nothing
 *       else, compared with the decoded servlet path the container routes on (so {@code /%6Dcp} is {@code /mcp}),
 *       at order {@value #MCP_CHAIN_ORDER}. It never backs off: a chain the application adds can sit beside
 *       it but cannot remove it. The operator chain of the standalone server is {@code @Order(1)} and matches by
 *       its port, so it runs first; this chain also excludes that port itself.
 *   <li>{@code dataPrismCatchAllSecurityChain} protects every other path (a bearer JWT, except the health probe)
 *       and backs off when the application defines any {@link SecurityFilterChain}.
 * </ul>
 *
 * <p>Residual risk: an application chain registered at a precedence above {@value #MCP_CHAIN_ORDER} whose request
 * matcher matches the MCP path decides that path instead. An application chain that matches every request must be
 * ordered after {@value #MCP_CHAIN_ORDER}, or startup fails with {@code UnreachableFilterChainException}. The MCP
 * tools still refuse a call with no authenticated caller.
 *
 * <p>Loads at {@code LOWEST_PRECEDENCE}, so an extension's own chain is registered first and our catch-all
 * backs off to it. It names, in {@code beforeName}, every Boot configuration that registers a default chain,
 * so those still see ours. It does not declare {@code after = DataPrismAutoConfiguration}, which would pull the
 * whole starter ahead of extensions.
 *
 * <p>Residual risks. (1) "Application chain" includes one from an extension auto-configuration: one matching only
 * its own paths removes our catch-all and leaves the other paths with no chain from us, while the MCP path stays
 * protected. (2) An extension chain that sorts after Boot's security classes still meets ours first; the
 * extension declares {@code beforeName} this class. (3) Boot's OAuth2 login, SAML and authorization-server default
 * chains back off to ours, so such an application defines its own chain.
 *
 * <p>Excluding the starter takes three classes: {@link DataPrismAutoConfiguration}, {@code
 * jwt.JwtDecoderSupport$Configuration} and this one. The wiring does not step aside by itself.
 */
@AutoConfiguration(beforeName = {
        "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
        "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration",
        "org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration",
        "org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration",
        "org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet."
                + "OAuth2AuthorizationServerAutoConfiguration",
        "org.springframework.boot.security.saml2.autoconfigure.Saml2RelyingPartyAutoConfiguration"})
@AutoConfigureOrder(Ordered.LOWEST_PRECEDENCE)
@ConditionalOnClass(name = {McpSecurityWiring.HTTP_SECURITY, McpSecurityWiring.JWT_PROVIDER})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "dataprism.transport", name = "mode", havingValue = "HTTP", matchIfMissing = true)
@EnableWebSecurity
class McpSecurityWiring {

    static final String HTTP_SECURITY = "org.springframework.security.config.annotation.web.builders.HttpSecurity";
    static final String JWT_PROVIDER =
            "org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider";
    static final String MCP_CHAIN_BEAN = "dataPrismMcpSecurityChain";

    /** The MCP chain's order; the standalone server's operator chain is 1. */
    static final int MCP_CHAIN_ORDER = 10;

    private static final String HEALTH_ENDPOINT = "org.springframework.boot.health.actuate.endpoint.HealthEndpoint";

    /**
     * Declared before the MCP chain on purpose: its {@code @ConditionalOnMissingBean} is evaluated in declaration
     * order, so it must see only the application's chains and not ours.
     */
    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    SecurityFilterChain dataPrismCatchAllSecurityChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        boolean actuator = ClassUtils.isPresent(HEALTH_ENDPOINT, McpSecurityWiring.class.getClassLoader());
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> {
                    authorize.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    authorize.requestMatchers(exactPath("/health", "GET")).permitAll();
                    if (actuator) {
                        for (String probe : new String[] {"/actuator/health", "/actuator/health/liveness",
                                "/actuator/health/readiness"}) {
                            authorize.requestMatchers(exactPath(probe, "GET")).permitAll();
                        }
                    }
                    authorize.anyRequest().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(jwtDecoder)));
        return http.build();
    }

    @Bean
    @Order(MCP_CHAIN_ORDER)
    SecurityFilterChain dataPrismMcpSecurityChain(HttpSecurity http, JwtDecoder jwtDecoder,
            DataPrismProperties properties) throws Exception {
        String mcpPath = properties.getTransport().getHttp().getPath();
        OperatorProperties operator = properties.getOperator();
        Integer operatorPort = operator.isEnabled() ? operator.getPort() : null;
        RequestMatcher mcp = decodedPath(mcpPath);
        http.securityMatcher(request -> mcp.matches(request)
                        && (operatorPort == null || request.getLocalPort() != operatorPort))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(mcp).authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(jwtDecoder)));
        return http.build();
    }

    /** Matches the decoded servlet path plus path info, which is what the container routes on, not the raw URI. */
    private static RequestMatcher decodedPath(String path) {
        return request -> path.equals(request.getServletPath()
                + (request.getPathInfo() == null ? "" : request.getPathInfo()));
    }

    private static RequestMatcher exactPath(String path, String method) {
        return request -> (method == null || method.equals(request.getMethod()))
                && path.equals(request.getRequestURI().substring(request.getContextPath().length()));
    }
}

/**
 * The JWT caller-context extractor, split from {@link McpSecurityWiring} so that {@link DataPrismAutoConfiguration}
 * imports it ahead of {@link McpTransportWiring}: it registers with the starter, after extensions, and backs off
 * to an application's {@code McpTransportContextExtractor<HttpServletRequest>}. It names no Spring Security type.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = {McpSecurityWiring.HTTP_SECURITY, McpSecurityWiring.JWT_PROVIDER})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "dataprism.transport", name = "mode", havingValue = "HTTP", matchIfMissing = true)
class McpCallerContextWiring {

    @Bean
    @ConditionalOnMissingBean
    McpTransportContextExtractor<HttpServletRequest> dataPrismJwtCallerContextExtractor(
            DataPrismProperties properties) {
        return new JwtCallerContextExtractor(properties);
    }
}

/**
 * Refuses {@code MISSING_MCP_SECURITY} when the HTTP transport is in use on a servlet application and
 * {@link McpSecurityWiring}'s MCP chain was not registered. It names classes as strings and the bean by name, so
 * it works when Spring Security is not on the classpath, and it never names a configured value.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "dataprism.transport", name = "mode", havingValue = "HTTP", matchIfMissing = true)
class McpSecurityPreflight {

    @Bean
    static BeanFactoryPostProcessor dataPrismMcpSecurityPreflight() {
        return factory -> {
            if (factory.containsBeanDefinition(McpSecurityWiring.MCP_CHAIN_BEAN)) {
                return;
            }
            ClassLoader loader = factory.getBeanClassLoader();
            for (String required : new String[] {McpSecurityWiring.HTTP_SECURITY, McpSecurityWiring.JWT_PROVIDER}) {
                if (!ClassUtils.isPresent(required, loader)) {
                    throw new DataPrismConfigurationException("MISSING_MCP_SECURITY",
                            "the MCP HTTP transport needs its security chain, and " + required
                                    + " is not on the classpath; add spring-boot-starter-oauth2-resource-server");
                }
            }
            throw new DataPrismConfigurationException("MISSING_MCP_SECURITY",
                    "the MCP HTTP transport needs its security chain, but " + McpSecurityWiring.MCP_CHAIN_BEAN
                            + " was not registered; do not exclude " + McpSecurityWiring.class.getName());
        };
    }
}
