package io.github.aindriub.dataprism.loadtest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SyntheticSourcesTest {

    @Test
    void everyReadASourceReceivesIsReported(@TempDir Path dir) throws Exception {
        List<SourceDefinition> definitions = SourceGenerator.generate(new Scenario("t", 1, new Scenario.Latency(0, 0),
                new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null));
        List<String> reads = new ArrayList<>();
        try (TokenIssuer issuer = new TokenIssuer(dir);
             SyntheticSources sources = new SyntheticSources(definitions, 1, issuer.tls(), reads::add);
             HttpClient client = HttpClient.newBuilder().sslContext(trusting(issuer)).build()) {
            client.send(HttpRequest.newBuilder(URI.create(sources.baseUrl() + "/" + definitions.get(0).name()
                    + "/parcels/s-1")).build(), HttpResponse.BodyHandlers.discarding());
        }

        assertThat(reads).containsExactly("s-1");
    }

    @Test
    void aResolverCallIsReportedApartFromTheReads(@TempDir Path dir) throws Exception {
        List<SourceDefinition> definitions = SourceGenerator.generate(new Scenario("t", 1, new Scenario.Latency(0, 0),
                new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null));
        List<String> reads = new ArrayList<>();
        List<String> resolved = new ArrayList<>();
        try (TokenIssuer issuer = new TokenIssuer(dir);
             SyntheticSources sources = new SyntheticSources(definitions, 1, issuer.tls(), reads::add, resolved::add);
             HttpClient client = HttpClient.newBuilder().sslContext(trusting(issuer)).build()) {
            client.send(HttpRequest.newBuilder(URI.create(sources.resolvedUrl() + "s-1")).build(),
                    HttpResponse.BodyHandlers.discarding());
        }

        assertThat(resolved).containsExactly("s-1");
        assertThat(reads).isEmpty();
    }

    private static SSLContext trusting(TokenIssuer issuer) throws Exception {
        KeyStore trust = KeyStore.getInstance(issuer.trustStore().toFile(), issuer.trustStorePassword().toCharArray());
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        return context;
    }
}
