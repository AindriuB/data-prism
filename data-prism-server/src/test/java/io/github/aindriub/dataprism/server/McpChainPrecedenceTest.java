package io.github.aindriub.dataprism.server;

import io.github.aindriub.dataprism.server.operator.OperatorHarness;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The starter's MCP chain (order 10) sits ahead of the server's own MCP chain and behind its operator chain
 * (order 1). Because it matches only the exact MCP path, with the same authentication the server's chain applies
 * there, the server's behaviour is unchanged: the sub-paths stay refused, the exact path still works, and the
 * operator port is still decided by the operator chain.
 */
class McpChainPrecedenceTest {

    @TempDir
    static Path tempDir;

    private static OperatorHarness app;

    @BeforeAll
    static void start() throws Exception {
        app = OperatorHarness.startMember(tempDir, List.of(
                "--dataprism.hazelcast.cluster-name=mcp-chain-precedence-" + System.nanoTime(),
                "--dataprism.hazelcast.join.mode=none",
                "--dataprism.hazelcast.member.port=" + OperatorHarness.freePort()));
    }

    @AfterAll
    static void stop() {
        if (app != null) {
            app.close();
        }
    }

    private static int status(int port, String method, String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        request.method(method, HttpRequest.BodyPublishers.ofString("{}"));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void the_starter_chain_is_registered_beside_the_servers_own() {
        assertThat(app.context.getBeansOfType(SecurityFilterChain.class)).containsKey("dataPrismMcpSecurityChain");
        assertThat(app.context.containsBean("dataPrismCatchAllSecurityChain")).isFalse();
    }

    @Test
    void sub_paths_of_the_mcp_path_are_refused_with_and_without_a_token() throws Exception {
        String token = app.mcpToken("synthetic-principal", "CASE-1");
        for (String path : List.of("/mcp/x", "/mcp/")) {
            assertThat(status(app.mcpPort, "POST", path, null)).as(path + " without a token").isIn(401, 403);
            assertThat(status(app.mcpPort, "POST", path, token)).as(path + " with a token").isEqualTo(403);
        }
    }

    @Test
    void the_exact_mcp_path_with_a_valid_token_reaches_the_transport() throws Exception {
        String token = app.mcpToken("synthetic-principal", "CASE-1");

        assertThat(status(app.mcpPort, "POST", "/mcp", null)).isEqualTo(401);
        // The transport answers a malformed body itself, so any status below 401 and 403 shows it was reached.
        assertThat(status(app.mcpPort, "POST", "/mcp", token)).isNotIn(401, 403);
    }

    /**
     * Only the starter's chain matches the decoded path: the server's own chain matches the raw URI, so for
     * /%6Dcp it would fall to its deny-all (403). Reaching the transport past 401/403 proves our chain decided.
     */
    @Test
    void an_encoded_mcp_path_is_decided_by_the_starter_chain_in_a_real_container() throws Exception {
        String token = app.mcpToken("synthetic-principal", "CASE-1");

        int noToken = status(app.mcpPort, "POST", "/%6Dcp", null);
        int withToken = status(app.mcpPort, "POST", "/%6Dcp", token);

        assertThat(noToken).isEqualTo(401);
        // Observed 404: the transport's own answer, as it checks the raw URI ends with the path. With a raw-URI
        // matcher in our chain this is 403.
        assertThat(withToken).isNotIn(401, 403);
    }

    /**
     * The operator port does not serve the MCP path at all (404, as before this task, whatever the token), so a
     * request there never reaches the transport through our chain. Our matcher also excludes that port itself.
     */
    @Test
    void a_request_to_the_operator_port_at_the_mcp_path_is_never_served_by_the_mcp_chain() throws Exception {
        assertThat(app.operator("POST", "/mcp", app.mcpToken("synthetic-principal", "CASE-1"), "{}").statusCode())
                .isEqualTo(404);
        assertThat(app.operator("POST", "/mcp", null, "{}").statusCode()).isEqualTo(404);
    }

    /** HTTP status cannot show the port exclusion (404 either way), so ask the chain's own matcher. */
    @Test
    void the_mcp_chain_matches_the_mcp_path_on_the_mcp_port_and_not_on_the_operator_port() {
        SecurityFilterChain mcp = app.context.getBean("dataPrismMcpSecurityChain", SecurityFilterChain.class);
        MockHttpServletRequest onMcpPort = new MockHttpServletRequest("POST", "/mcp");
        onMcpPort.setServletPath("/mcp");
        onMcpPort.setLocalPort(app.mcpPort);
        MockHttpServletRequest onOperatorPort = new MockHttpServletRequest("POST", "/mcp");
        onOperatorPort.setServletPath("/mcp");
        onOperatorPort.setLocalPort(app.operatorPort);

        assertThat(mcp.matches(onMcpPort)).isTrue();
        assertThat(mcp.matches(onOperatorPort)).isFalse();
    }

    /** HTTP status cannot show an order ahead of the operator chain, so read the proxy's own list. */
    @Test
    void the_filter_chain_proxy_lists_the_operator_chain_before_the_mcp_chain() {
        List<SecurityFilterChain> chains = app.context.getBean(FilterChainProxy.class).getFilterChains();
        SecurityFilterChain operator = app.context.getBean("operatorFilterChain", SecurityFilterChain.class);
        SecurityFilterChain mcp = app.context.getBean("dataPrismMcpSecurityChain", SecurityFilterChain.class);

        assertThat(chains).contains(operator, mcp);
        assertThat(chains.indexOf(operator)).isLessThan(chains.indexOf(mcp));
    }

    /** The matcher only lets the exact path in; the chain's own rules must still deny anything else. */
    @Test
    void the_mcp_chains_own_rules_deny_an_authenticated_request_that_is_not_the_exact_path() {
        SecurityFilterChain mcp = app.context.getBean("dataPrismMcpSecurityChain", SecurityFilterChain.class);
        AuthorizationManager<HttpServletRequest> rules = mcp.getFilters().stream()
                .filter(AuthorizationFilter.class::isInstance)
                .map(f -> ((AuthorizationFilter) f).getAuthorizationManager())
                .findFirst().orElseThrow();
        var caller = UsernamePasswordAuthenticationToken.authenticated("synthetic-principal", "n/a", List.of());

        for (String path : List.of("/mcp/x", "/mcp/", "/other")) {
            var request = new MockHttpServletRequest("POST", path);
            request.setServletPath(path);
            assertThat(rules.authorize(() -> caller, request).isGranted()).as(path).isFalse();
        }
        var exactRequest = new MockHttpServletRequest("POST", "/mcp");
        exactRequest.setServletPath("/mcp");
        assertThat(rules.authorize(() -> caller, exactRequest).isGranted()).isTrue();
    }
}
