package io.github.aindriub.dataprism.example.embedded;

import io.github.aindriub.dataprism.connectors.rest.ConfiguredJsonSourcesConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With the connector on the classpath and {@code config-location} unset, the embedded application has the same
 * beans as without the connector, and none of a {@code connectors.rest} type apart from auto-configuration classes.
 */
class EmbeddedConnectorInertTest {

    private static final String CONNECTOR_PACKAGE = "io.github.aindriub.dataprism.connectors.rest.";

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("an unset config-location leaves no connector bean behind")
    void unsetLocationLeavesTheContextUnchanged() throws Exception {
        Set<String> with = beanNames(null);
        Set<String> without = beanNames(new WithoutConnector());

        assertThat(with.stream().filter(name -> !name.startsWith(CONNECTOR_PACKAGE)).toList())
                .containsExactlyInAnyOrderElementsOf(without);
    }

    /** Bean names, plus any connector-typed bean named by its type for the check below. */
    private Set<String> beanNames(ClassLoader loader) throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(
                Files.createDirectory(tempDir.resolve(loader == null ? "with" : "without")))) {
            harness.start(true, null, loader);
            ConfigurableListableBeanFactory factory = harness.context().getBeanFactory();
            Set<String> names = new TreeSet<>();
            // The initializer registers singletons, which carry no bean definition.
            Set<String> all = new TreeSet<>(List.of(factory.getBeanDefinitionNames()));
            all.addAll(List.of(factory.getSingletonNames()));
            for (String name : all) {
                Class<?> type = factory.getType(name, false);
                if (type != null && type.getName().startsWith(CONNECTOR_PACKAGE)) {
                    assertThat(type.getSimpleName()).as("bean %s", name).endsWith("AutoConfiguration");
                    names.add(CONNECTOR_PACKAGE + name);
                } else {
                    names.add(name);
                }
            }
            return names;
        }
    }

    /** The application class loader with the connector's classes and its {@code META-INF} entries hidden. */
    private static final class WithoutConnector extends ClassLoader {
        private final String connectorLocation;

        WithoutConnector() {
            super(EmbeddedConnectorInertTest.class.getClassLoader());
            this.connectorLocation = ConfiguredJsonSourcesConfig.class.getProtectionDomain().getCodeSource()
                    .getLocation().toString();
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith(CONNECTOR_PACKAGE)) {
                throw new ClassNotFoundException(name);
            }
            return super.loadClass(name, resolve);
        }

        @Override
        public Enumeration<URL> getResources(String name) throws IOException {
            ArrayList<URL> kept = new ArrayList<>();
            for (URL url : Collections.list(super.getResources(name))) {
                if (!url.toString().contains(connectorLocation)) {
                    kept.add(url);
                }
            }
            return Collections.enumeration(kept);
        }
    }
}
