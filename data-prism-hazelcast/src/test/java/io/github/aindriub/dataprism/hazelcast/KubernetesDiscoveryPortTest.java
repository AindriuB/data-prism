package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.cluster.Address;
import com.hazelcast.config.Config;
import com.hazelcast.config.JoinConfig;
import com.hazelcast.internal.config.AliasedDiscoveryConfigUtils;
import com.hazelcast.logging.Logger;
import com.hazelcast.spi.discovery.DiscoveryNode;
import com.hazelcast.spi.discovery.SimpleDiscoveryNode;
import com.hazelcast.spi.discovery.impl.DefaultDiscoveryServiceProvider;
import com.hazelcast.spi.discovery.integration.DiscoveryMode;
import com.hazelcast.spi.discovery.integration.DiscoveryService;
import com.hazelcast.spi.discovery.integration.DiscoveryServiceSettings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Asks the discovery service that Hazelcast builds from {@code toConfig()} where it looks for the other members. */
class KubernetesDiscoveryPortTest {

    @ParameterizedTest
    @ValueSource(ints = {5702, ClusterMembership.DEFAULT_PORT})
    void dnsModeLooksOnTheMemberPort(int port) throws Exception {
        Config config = ClusterMembership.kubernetes("c1", "ns", null, "127.0.0.1")
                .withPort(port).withInterface("10.0.*.*").toConfig();

        assertThat(discover(config)).containsExactly("127.0.0.1:" + port);
    }

    @ParameterizedTest
    @CsvSource({"5702", "5701", "8080", "8080 5702"})
    void apiModeLooksOnTheMemberPortWhateverPortTheServiceNames(String servicePorts) throws Exception {
        HttpServer api = kubernetesApi(servicePorts);
        try {
            Config config = ClusterMembership.kubernetes("c1", "ns", "svc", null)
                    .withPort(5702).withInterface("10.0.*.*").toConfig();
            config.getNetworkConfig().getJoin().getKubernetesConfig()
                    .setProperty("kubernetes-master", "http://127.0.0.1:" + api.getAddress().getPort())
                    .setProperty("api-token", "invented-token")
                    .setProperty("ca-certificate", "")
                    .setProperty("expose-externally", "false");

            assertThat(discover(config)).containsExactlyInAnyOrder("10.0.0.11:5702", "10.0.0.12:5702");
        } finally {
            api.stop(0);
        }
    }

    /** A loopback stand-in for the Kubernetes API: one Service with two ready pods. */
    private static HttpServer kubernetesApi(String servicePorts) throws IOException {
        String ports = Arrays.stream(servicePorts.split(" "))
                .map(p -> "{\"name\":\"p" + p + "\",\"port\":" + p + "}")
                .collect(Collectors.joining(","));
        String slices = "{\"kind\":\"EndpointSliceList\",\"items\":[{\"addressType\":\"IPv4\",\"ports\":[" + ports
                + "],\"endpoints\":[{\"addresses\":[\"10.0.0.11\"],\"conditions\":{\"ready\":true}},"
                + "{\"addresses\":[\"10.0.0.12\"],\"conditions\":{\"ready\":true}}]}]}";
        HttpServer server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            boolean known = exchange.getRequestURI().getPath()
                    .equals("/apis/discovery.k8s.io/v1/namespaces/ns/endpointslices");
            byte[] body = (known ? slices : "{\"reason\":\"NotFound\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(known ? 200 : 404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    /** Built as {@code Node.createDiscoveryService} builds it; no member is started. */
    private static List<String> discover(Config config) throws Exception {
        JoinConfig join = config.getNetworkConfig().getJoin();
        DiscoveryService service = new DefaultDiscoveryServiceProvider().newDiscoveryService(
                new DiscoveryServiceSettings()
                        .setConfigClassLoader(config.getClassLoader() != null ? config.getClassLoader()
                                : KubernetesDiscoveryPortTest.class.getClassLoader())
                        .setLogger(Logger.getLogger(KubernetesDiscoveryPortTest.class))
                        .setDiscoveryMode(DiscoveryMode.Member)
                        .setAliasedDiscoveryConfigs(AliasedDiscoveryConfigUtils.createDiscoveryStrategyConfigs(join))
                        .setDiscoveryConfig(join.getDiscoveryConfig())
                        .setDiscoveryNode(new SimpleDiscoveryNode(new Address("127.0.0.1", 1))));
        service.start();
        try {
            List<String> found = new ArrayList<>();
            for (DiscoveryNode node : service.discoverNodes()) {
                found.add(node.getPrivateAddress().getHost() + ":" + node.getPrivateAddress().getPort());
            }
            return found;
        } finally {
            service.destroy();
        }
    }
}
