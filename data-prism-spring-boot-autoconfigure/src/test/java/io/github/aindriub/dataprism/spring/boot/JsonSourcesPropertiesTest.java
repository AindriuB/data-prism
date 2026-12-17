package io.github.aindriub.dataprism.spring.boot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@code dataprism.json-sources.config-location} binds as a list, is never split at commas, and its siblings refuse. */
class JsonSourcesPropertiesTest {

    /** Binds as {@code @ConfigurationProperties(ignoreUnknownFields = false)} does for a non-system source. */
    private static DataPrismProperties bind(Map<String, Object> source) {
        return new Binder(new MapConfigurationPropertySource(source))
                .bind("dataprism", Bindable.of(DataPrismProperties.class),
                        new NoUnboundElementsBindHandler(BindHandler.DEFAULT))
                .get();
    }

    @Test
    @DisplayName("a single value binds as one entry, even when it holds a comma")
    void singleValueIsNotSplitAtCommas() {
        DataPrismProperties bound = bind(Map.of("dataprism.json-sources.config-location", "file:/etc/a,b.yaml"));

        assertThat(bound.getJsonSources().getConfigLocation()).containsExactly("file:/etc/a,b.yaml");
    }

    @Test
    @DisplayName("an indexed list binds in order")
    void listBindsInOrder() {
        DataPrismProperties bound = bind(Map.of(
                "dataprism.json-sources.config-location[0]", "file:/one.yaml",
                "dataprism.json-sources.config-location[1]", "file:/two.yaml"));

        assertThat(bound.getJsonSources().getConfigLocation()).containsExactly("file:/one.yaml", "file:/two.yaml");
    }

    @Test
    @DisplayName("unset is empty")
    void unsetIsEmpty() {
        assertThat(new DataPrismProperties().getJsonSources().getConfigLocation()).isEmpty();
    }

    @Test
    @DisplayName("an unknown key under json-sources refuses and names the key")
    void unknownSiblingRefuses() {
        assertThatThrownBy(() -> bind(Map.of(
                "dataprism.json-sources.config-location", "file:/one.yaml",
                "dataprism.json-sources.confg-location", "file:/typo.yaml")))
                .isInstanceOf(BindException.class)
                .hasStackTraceContaining("dataprism.json-sources.confg-location");
    }
}
