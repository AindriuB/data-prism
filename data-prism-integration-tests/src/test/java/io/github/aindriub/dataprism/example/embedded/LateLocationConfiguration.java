package io.github.aindriub.dataprism.example.embedded;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/** Supplies {@code config-location} through {@code @PropertySource}, which enters the environment too late. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("embedded.late-location-file")
@PropertySource("file:${embedded.late-location-file}")
class LateLocationConfiguration {
}
