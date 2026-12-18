package io.github.aindriub.dataprism.connectors.rest.declared;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

class ProbeTransportTest {

    @Test
    @DisplayName("the probe transport answers 204 without a network")
    void answersNoContent() throws Exception {
        ClientHttpRequest request = new ProbeTransport().createRequest(URI.create("http://127.0.0.1:1/x"),
                HttpMethod.GET);
        try (var response = request.execute()) {
            assertThat(response.getStatusCode().value()).isEqualTo(204);
        }
    }
}
