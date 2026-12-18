package io.github.aindriub.dataprism.connectors.rest.declared.discovery;

import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/** A stand-in for an application class: its package is the one scanned. */
@Configuration
@AutoConfigurationPackage
public class DiscoveryApp {

    @DataPrismSource(name = "found-record", path = "/found/{subject}")
    @LlmExposedModel
    public record FoundRecord(@InternalIdentifier String id, @NonSensitive(reason = "state") String status) {
    }

    @LlmExposedModel
    public record FoundModel(@InternalIdentifier String id, @NonSensitive(reason = "state") String status) {
    }

    @DataPrismSource(name = "found-interface")
    public interface FoundInterface {
        @GetExchange("/found")
        FoundModel lookup(@RequestParam("id") String id);
    }
}
