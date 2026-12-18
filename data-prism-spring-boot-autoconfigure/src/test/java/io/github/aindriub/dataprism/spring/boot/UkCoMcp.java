package uk.co;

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
 * any-request chain. Declared under {@code uk.co} on purpose, for the sort order of its name (see {@code OrgAcme}).
 */
public class UkCoMcp {
    private UkCoMcp() {
    }

    @AutoConfiguration
    public static class ConditionalExtractor {
        @Bean
        @ConditionalOnMissingBean
        McpTransportContextExtractor<HttpServletRequest> ukcoConditionalExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }

    @AutoConfiguration
    public static class UnconditionalExtractor {
        @Bean
        McpTransportContextExtractor<HttpServletRequest> ukcoUnconditionalExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }

    @AutoConfiguration
    public static class ConditionalChain {
        @Bean
        @ConditionalOnMissingBean(SecurityFilterChain.class)
        SecurityFilterChain ukcoConditionalChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }

    @AutoConfiguration
    public static class UnconditionalChain {
        @Bean
        SecurityFilterChain ukcoUnconditionalChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
            return http.build();
        }
    }
}
