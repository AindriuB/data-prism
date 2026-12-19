package io.github.aindriub.dataprism.spring.boot;

import org.springframework.boot.convert.Delimiter;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code dataprism.json-sources.*}. Only declared here so that the key binds from {@code application.yaml}; the
 * {@code data-prism-connectors-rest} initializer reads it earlier, from the environment, and loads the files.
 */
public class JsonSourcesProperties {
    /**
     * Location of a {@code json-sources:} YAML file, or a list of locations. A single value is never split at
     * commas. Read only when the connector is on the classpath; set without it, or only through
     * {@code @PropertySource}, startup refuses with {@code JSON_SOURCES_NOT_SERVED}.
     */
    @Delimiter(Delimiter.NONE)
    private List<String> configLocation = new ArrayList<>();

    public List<String> getConfigLocation() {
        return configLocation;
    }

    public void setConfigLocation(List<String> v) {
        configLocation = v == null ? new ArrayList<>() : new ArrayList<>(v);
    }
}
