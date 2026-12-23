package io.github.aindriub.dataprism.example.declared.mediatype;

import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.example.http.MicrometerPrivacyMetrics;
import io.github.aindriub.dataprism.spring.boot.DataPrismProperties;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtCallerContextExtractor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

import java.nio.charset.StandardCharsets;

/** An application whose {@code accept} is not a media type. */
@SpringBootApplication
public class MediaTypeApplication {

    @Bean
    McpTransportContextExtractor<HttpServletRequest> jwtCallerContextExtractor(DataPrismProperties properties) {
        return new JwtCallerContextExtractor(properties);
    }

    @Bean
    HmacKeyReferenceResolver hmacKeyReferenceResolver() {
        return (keyId, reference) ->
                "declared-test-only-key-material-longer-than-thirty-two-bytes".getBytes(StandardCharsets.UTF_8);
    }

    @Bean
    PrivacyMetrics privacyMetrics() {
        return new MicrometerPrivacyMetrics(new SimpleMeterRegistry());
    }

    @LlmExposedModel
    public record Loan(@InternalIdentifier String loanId,
            @NonSensitive(reason = "enumerated lifecycle state") String status) {
    }

    @DataPrismSource(name = "loans")
    public interface Loans {
        @GetExchange(url = "/loans/{id}", accept = "PLANTED-media-type")
        Loan find(@PathVariable("id") String id);
    }
}
