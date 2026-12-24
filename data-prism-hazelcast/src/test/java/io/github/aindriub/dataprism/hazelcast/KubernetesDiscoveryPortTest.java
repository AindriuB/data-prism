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
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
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

    /**
     * Each row runs in a JVM of its own, because a JVM cannot change its own environment. The child also asks
     * Hazelcast, with a Config built without {@code toConfig()}, where it looks. {@code -} is not set.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // join | -D    | same name | capitals | Hazelcast looks on | toConfig()
            "dns    | -     | -         | 5999     | 5999               | INVALID_CLUSTER_PORT",
            "dns    | -     | 5999      | 5702     | 5999               | INVALID_CLUSTER_PORT",
            "dns    | 5999  | 5702      | 5702     | 5999               | INVALID_CLUSTER_PORT",
            "dns    | ''    | ''        | 5999     | 5999               | INVALID_CLUSTER_PORT",
            "dns    | -     | -         | abc      | fails              | INVALID_CLUSTER_PORT",
            "name   | -     | -         | 5999     | not asked          | INVALID_CLUSTER_PORT",
            "dns    | -     | -         | 5702     | 5702               | starts",
            "dns    | -     | 5702      | 5999     | 5702               | starts",
            "dns    | 5702  | 5999      | 5999     | 5702               | starts",
            "dns    | ''    | ''        | ''       | 5702               | starts",
            "tcp    | 5999  | 5999      | 5999     | not asked          | starts"})
    void anOverrideOfTheDiscoveryPortRefusesUnlessItIsTheMemberPort(String join, String property, String sameName,
            String capitals, String hazelcastLooksOn, String outcome, @TempDir Path dir) throws Exception {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx128m"));
        if (!property.equals("-")) {
            command.add("-Dhazelcast.kubernetes.service-port=" + property);
        }
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), Child.class.getName(), join));
        Path output = dir.resolve("child.log");
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(output.toFile());
        // Nothing of this machine's environment reaches the child, JAVA_TOOL_OPTIONS included.
        builder.environment().clear();
        if (!sameName.equals("-")) {
            builder.environment().put("hazelcast.kubernetes.service-port", sameName);
        }
        if (!capitals.equals("-")) {
            builder.environment().put("HAZELCAST_KUBERNETES_SERVICE_PORT", capitals);
        }

        Process child = builder.start();
        try {
            assertThat(child.waitFor(60, TimeUnit.SECONDS)).as("child JVM ended").isTrue();
        } finally {
            child.destroyForcibly().waitFor();
        }

        List<String> lines = Files.readAllLines(output);
        assertThat(lines).contains("RESULT " + hazelcastLooksOn + " " + outcome);
        if (!outcome.equals("starts")) {
            assertThat(lines).filteredOn(line -> line.startsWith("MESSAGE ")).singleElement().asString()
                    .contains("hazelcast.kubernetes.service-port", "HAZELCAST_KUBERNETES_SERVICE_PORT")
                    .doesNotContain("5999", "abc");
        }
    }

    /** Prints where Hazelcast looks on its own, and what {@code toConfig()} does, for the member port 5702. */
    static final class Child {
        public static void main(String[] args) {
            ClusterMembership membership = switch (args[0]) {
                case "dns" -> ClusterMembership.kubernetes("c1", "ns", null, "127.0.0.1");
                case "name" -> ClusterMembership.kubernetes("c1", "ns", "svc", null);
                default -> ClusterMembership.tcpIp("c1", List.of("10.0.0.1"));
            };
            String looksOn = "not asked";
            if (args[0].equals("dns")) {
                Config config = new Config();
                config.getNetworkConfig().getJoin().getAutoDetectionConfig().setEnabled(false);
                config.getNetworkConfig().getJoin().getKubernetesConfig().setEnabled(true)
                        .setProperty("service-dns", "127.0.0.1").setProperty("service-port", "5702");
                try {
                    looksOn = discover(config).getFirst().replace("127.0.0.1:", "");
                } catch (Exception refusedByHazelcast) {
                    looksOn = "fails";
                }
            }
            String outcome = "starts";
            try {
                membership.withPort(5702).withInterface("10.0.*.*").toConfig();
            } catch (PrivacyClusterRefusal refusal) {
                outcome = refusal.code().name();
                System.out.println("MESSAGE " + refusal.getMessage());
            }
            System.out.println("RESULT " + looksOn + " " + outcome);
            System.exit(0);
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
