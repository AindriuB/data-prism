package io.github.aindriub.dataprism.loadtest;

import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.loadtest.resolver.HarnessKeyResolver;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** D2: the harness's resolver translates into the namespace the generated sources declare, and is registered. */
class HarnessKeyResolverTest {

    @Test
    void itTranslatesIntoTheNamespaceTheSyntheticSourcesDeclare() {
        HarnessKeyResolver resolver = new HarnessKeyResolver();

        assertThat(resolver.from().value()).isEqualTo(SourceGenerator.KEY_NAMESPACE);
        assertThat(resolver.to().value()).isEqualTo(SourceGenerator.REF_NAMESPACE);
        KeyResolver.Resolution resolution = resolver.resolve("m-00000001", null, 10);
        assertThat(resolution.keys()).containsExactly("ref-m-00000001");
        assertThat(resolution.more()).isFalse();
    }

    @Test
    void itTellsTheHarnessOfEachCallAndResolvesWhenTheHarnessDoesNotAnswer() throws Exception {
        List<String> paths = new CopyOnWriteArrayList<>();
        HttpServer harness = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        harness.createContext("/", exchange -> {
            try (exchange) {
                paths.add(exchange.getRequestURI().getPath());
                exchange.sendResponseHeaders(204, -1);
            }
        });
        harness.start();
        String address = "http://127.0.0.1:" + harness.getAddress().getPort() + "/_resolved/";
        try (HttpClient client = HttpClient.newHttpClient()) {
            HarnessKeyResolver resolver = new HarnessKeyResolver(address, client);
            resolver.resolve("m-00000001", null, 10);
            assertThat(paths).containsExactly("/_resolved/m-00000001");

            harness.stop(0);
            assertThat(resolver.resolve("m-00000002", null, 10).keys()).containsExactly("ref-m-00000002");
        }
    }

    @Test
    void theAutoConfigurationIsListedForTheServerToLoad() throws Exception {
        Path imports = Path.of("src/main/resources/META-INF/spring/"
                + "org.springframework.boot.autoconfigure.AutoConfiguration.imports");

        assertThat(Files.readString(imports)).contains(
                "io.github.aindriub.dataprism.loadtest.resolver.HarnessKeyResolverAutoConfiguration");
    }
}
