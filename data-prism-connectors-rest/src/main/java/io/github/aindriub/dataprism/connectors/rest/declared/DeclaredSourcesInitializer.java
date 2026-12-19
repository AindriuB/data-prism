package io.github.aindriub.dataprism.connectors.rest.declared;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Adds {@link DeclaredSourcesRegistrar} to the context. A post-processor added here runs before configuration
 * class processing, which is what makes the generated adapters visible to {@code @ConditionalOnBean}.
 * Inert when no {@code @DataPrismSource} is found.
 */
public final class DeclaredSourcesInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        context.addBeanFactoryPostProcessor(new DeclaredSourcesRegistrar(context.getEnvironment(), context));
    }
}
