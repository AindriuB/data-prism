package org.acme;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Extension auto-configurations with no ordering that supply their own MCP caller-context extractor or an
 * any-request chain. Declared under {@code org.acme} on purpose, for the sort order of its name (see {@code OrgAcme}).
 */
public class OrgAcmeMcp {
    private OrgAcmeMcp() {
    }

    @AutoConfiguration
    public static class ConditionalExtractor {
        @Bean
        @ConditionalOnMissingBean
        McpTransportContextExtractor<HttpServletRequest> acmeConditionalExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }

    @AutoConfiguration
    public static class UnconditionalExtractor {
        @Bean
        McpTransportContextExtractor<HttpServletRequest> acmeUnconditionalExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }

    @AutoConfiguration
    public static class ConditionalChain {
        @Bean
        @ConditionalOnMissingBean(SecurityFilterChain.class)
        SecurityFilterChain acmeConditionalChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }

    @AutoConfiguration
    public static class UnconditionalChain {
        @Bean
        SecurityFilterChain acmeUnconditionalChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }
}
