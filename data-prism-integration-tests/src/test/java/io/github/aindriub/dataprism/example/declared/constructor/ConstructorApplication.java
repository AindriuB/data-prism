package io.github.aindriub.dataprism.example.declared.constructor;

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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

import java.nio.charset.StandardCharsets;

/** An application whose request body record refuses the sample subject of the startup probe. */
@SpringBootApplication
public class ConstructorApplication {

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

    public record LoanQuery(String loanId) {
        public LoanQuery {
            if (!loanId.startsWith("L-")) {
                throw new IllegalArgumentException("loan ids start with L-");
            }
        }
    }

    @DataPrismSource(name = "loans")
    public interface Loans {
        @PostExchange(url = "/loans/find", contentType = "application/vnd.PLANTED+json")
        Loan find(@RequestBody LoanQuery query);
    }
}
