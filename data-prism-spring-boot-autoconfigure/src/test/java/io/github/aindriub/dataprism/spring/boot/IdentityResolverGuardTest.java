package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.LazyInitializationBeanFactoryPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.context.support.SimpleThreadScope;
import org.springframework.core.ResolvableType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The defaulted pass-through identity resolver is accepted only while the framework's orchestrator serves one
 * source. The count is what the orchestrator serves, however each source was registered; these tests register
 * sources in every style the injected adapter list has to cope with.
 */
@ExtendWith(OutputCaptureExtension.class)
class IdentityResolverGuardTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-273-test-key-not-for-any-real-data-32b");
    private static final String ALPHA = "zz-alpha";
    private static final String BETA = "zz-beta";

    // ---- helpers ---------------------------------------------------------------------------------------------

    static class Adapter implements DataSourceAdapter<TestPayload> {
        private final String name;

        Adapter(String name) {
            this.name = name;
        }

        @Override
        public String sourceName() {
            return name;
        }

        @Override
        public Class<TestPayload> responseType() {
            return TestPayload.class;
        }

        @Override
        public TestPayload fetch(DataRequest request) {
            return null;
        }
    }

    /** Proxyable (no-arg constructor) for a scoped proxy. */
    static class ScopedAdapter extends Adapter {
        ScopedAdapter() {
            super("zz-scoped");
        }
    }

    static DefaultContextOrchestrator orchestratorOver(List<DataSourceAdapter<?>> adapters) {
        var resolver = new DefaultFieldMetadataResolver();
        LlmResponseValidator ok = (response, prohibited, emitted, ctx) -> ValidationResult.ok();
        ScrubbingEngine engine = new ScrubbingEngine() {
            @Override
            public ScrubResult scrub(Object source, PrivacyContext context) {
                throw new AssertionError();
            }
        };
        return new DefaultContextOrchestrator(adapters, engine, resolver, ok, (s, n, c) -> "SUBJ",
                new ParameterFingerprinter(KEYS), new AuditRecorder(e -> { }, CLOCK, "test-273"),
                new SourceAliasing(new HmacValueTokenSource(KEYS)));
    }

    /** What the framework's orchestrator bean methods do: build one from the injected adapter list. */
    @Configuration(proxyBeanMethods = false)
    static class FrameworkOrchestrator {
        @Bean
        ContextOrchestrator frameworkOrchestrator(List<DataSourceAdapter<?>> adapters) {
            return orchestratorOver(adapters);
        }
    }

    private static BeanDefinitionRegistryPostProcessor registering(Consumer<BeanDefinitionRegistry> action) {
        return new BeanDefinitionRegistryPostProcessor() {
            @Override
            public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
                action.accept(registry);
            }

            @Override
            public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
            }
        };
    }

    /** The orchestrator is created after the late definitions, so it can see types only known once created. */
    private static void orchestratorAfter(BeanDefinitionRegistry registry, String... names) {
        registry.getBeanDefinition("frameworkOrchestrator").setDependsOn(names);
    }

    /** Two sources, each registered in a different style. */
    @Configuration(proxyBeanMethods = false)
    static class TwoBeans {
        @Bean Adapter alpha() { return new Adapter(ALPHA); }
        @Bean Adapter beta() { return new Adapter(BETA); }
    }

    /** Stands in for two configured JSON sources, which are registered as singletons by an initializer. */
    @Configuration(proxyBeanMethods = false)
    static class TwoRegisteredSingletons {
        @Bean
        static org.springframework.beans.factory.config.BeanFactoryPostProcessor late() {
            return factory -> {
                factory.registerSingleton("jsonAlpha", new Adapter(ALPHA));
                factory.registerSingleton("jsonBeta", new Adapter(BETA));
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class RegisteredSingletonPlusBean {
        @Bean Adapter beta() { return new Adapter(BETA); }
        @Bean
        static org.springframework.beans.factory.config.BeanFactoryPostProcessor late() {
            return factory -> factory.registerSingleton("lateAlpha", new Adapter(ALPHA));
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ObjectReturningBeanPlusBean {
        @Bean Object alpha() { return new Adapter(ALPHA); }
        @Bean Adapter beta() { return new Adapter(BETA); }
    }

    static class EagerObjectFactory implements FactoryBean<Object> {
        private final Adapter product = new Adapter(ALPHA);

        @Override public Object getObject() { return product; }
        @Override public Class<?> getObjectType() { return product.getClass(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ObjectFactoryPlusBean {
        @Bean EagerObjectFactory alpha() { return new EagerObjectFactory(); }
        @Bean Adapter beta() { return new Adapter(BETA); }
    }

    @Configuration(proxyBeanMethods = false)
    static class SupplierWithTargetTypePlusBean {
        @Bean Adapter beta() { return new Adapter(BETA); }
        @Bean
        static BeanDefinitionRegistryPostProcessor register() {
            return registering(registry -> {
                RootBeanDefinition definition = new RootBeanDefinition();
                definition.setTargetType(ResolvableType.forClassWithGenerics(DataSourceAdapter.class,
                        TestPayload.class));
                definition.setInstanceSupplier(() -> new Adapter(ALPHA));
                registry.registerBeanDefinition("supplied", definition);
                orchestratorAfter(registry, "supplied");
            });
        }
    }

    static class PlainFactory implements FactoryBean<Object> {
        @Override public Object getObject() { return new Adapter(ALPHA); }
        @Override public Class<?> getObjectType() { return Adapter.class; }
    }

    @Configuration(proxyBeanMethods = false)
    static class FactoryWithObjectTypeAttributePlusBean {
        @Bean Adapter beta() { return new Adapter(BETA); }
        @Bean
        static BeanDefinitionRegistryPostProcessor register() {
            return registering(registry -> {
                RootBeanDefinition definition = new RootBeanDefinition(PlainFactory.class);
                definition.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, Adapter.class);
                registry.registerBeanDefinition("factoryAlpha", definition);
                orchestratorAfter(registry, "factoryAlpha");
            });
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class SupplierWithoutTargetTypePlusBean {
        @Bean Adapter beta() { return new Adapter(BETA); }
        @Bean
        static BeanDefinitionRegistryPostProcessor register() {
            return registering(registry -> {
                RootBeanDefinition definition = new RootBeanDefinition();
                definition.setInstanceSupplier(() -> new Adapter(ALPHA));
                registry.registerBeanDefinition("untyped", definition);
                orchestratorAfter(registry, "untyped");
            });
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class OneBean {
        @Bean Adapter alpha() { return new Adapter(ALPHA); }
    }

    @Configuration(proxyBeanMethods = false)
    static class OneSingleton {
        @Bean
        static org.springframework.beans.factory.config.BeanFactoryPostProcessor late() {
            return factory -> factory.registerSingleton("jsonAlpha", new Adapter(ALPHA));
        }
    }

    static class TypedFactory implements FactoryBean<String> {
        @Override public String getObject() { return "x"; }
        @Override public Class<?> getObjectType() { return String.class; }
    }

    @Configuration(proxyBeanMethods = false)
    static class OneAdapterAndUnrelatedFactories {
        @Bean Adapter alpha() { return new Adapter(ALPHA); }
        @Bean TypedFactory repositoryOne() { return new TypedFactory(); }
        @Bean TypedFactory repositoryTwo() { return new TypedFactory(); }
        @Bean TypedFactory repositoryThree() { return new TypedFactory(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ScopedPlusBean {
        @Bean
        static org.springframework.beans.factory.config.BeanFactoryPostProcessor scope() {
            return factory -> factory.registerScope("thread", new SimpleThreadScope());
        }
        @Bean @Scope(value = "thread", proxyMode = ScopedProxyMode.TARGET_CLASS)
        ScopedAdapter scoped() { return new ScopedAdapter(); }
        @Bean Adapter beta() { return new Adapter(BETA); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ScopedAlone {
        @Bean
        static org.springframework.beans.factory.config.BeanFactoryPostProcessor scope() {
            return factory -> factory.registerScope("thread", new SimpleThreadScope());
        }
        @Bean @Scope(value = "thread", proxyMode = ScopedProxyMode.TARGET_CLASS)
        ScopedAdapter scoped() { return new ScopedAdapter(); }
    }

    private ApplicationContextRunner runner(Class<?>... sources) {
        return new ApplicationContextRunner()
                .withUserConfiguration(sources)
                .withUserConfiguration(IdentityResolverSelection.class, FrameworkOrchestrator.class);
    }

    private static Throwable root(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static void assertRefusedWithCount(AssertableApplicationContext result, int sources) {
        assertThat(result).hasFailed();
        Throwable cause = root(result.getStartupFailure());
        assertThat(cause).isInstanceOf(DataPrismConfigurationException.class);
        assertThat(cause.getMessage()).startsWith("MISSING_IDENTITY_RESOLVER")
                .contains(sources + " sources")
                .doesNotContain(ALPHA).doesNotContain(BETA).doesNotContain("zz-scoped");
    }

    // ---- two sources, one row per registration style ---------------------------------------------------------

    @ParameterizedTest
    @ValueSource(classes = {TwoBeans.class, TwoRegisteredSingletons.class, RegisteredSingletonPlusBean.class,
            ObjectReturningBeanPlusBean.class, ObjectFactoryPlusBean.class, SupplierWithTargetTypePlusBean.class,
            FactoryWithObjectTypeAttributePlusBean.class, SupplierWithoutTargetTypePlusBean.class,
            ScopedPlusBean.class})
    void two_sources_with_a_defaulted_resolver_refuse_and_the_count_is_what_the_orchestrator_serves(Class<?> style) {
        runner(style).run(result -> assertRefusedWithCount(result, 2));
        // Agreement: with the resolver stated, the same context starts and its orchestrator serves exactly 2.
        runner(style).withPropertyValues("dataprism.identity.resolver=pass-through").run(result -> {
            assertThat(result).hasNotFailed();
            Map<String, ContextOrchestrator> all = result.getBeansOfType(ContextOrchestrator.class);
            assertThat(all.values()).allSatisfy(o -> assertThat(((DefaultContextOrchestrator) o).sourceCount())
                    .isEqualTo(2));
        });
    }

    @Test
    void one_source_with_no_resolver_starts_with_the_defaulted_pass_through() {
        for (Class<?> style : List.of(OneBean.class, OneSingleton.class, ScopedAlone.class)) {
            runner(style).run(result -> {
                assertThat(result).hasNotFailed();
                assertThat(result.getBean(IdentityResolver.class)).isInstanceOf(DefaultedPassThroughIdentityResolver.class);
            });
        }
    }

    @Test
    void unrelated_factory_beans_are_not_sources() {
        runner(OneAdapterAndUnrelatedFactories.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(DefaultContextOrchestrator.class).sourceCount()).isEqualTo(1);
        });
    }

    @Test
    void an_explicit_pass_through_is_accepted_with_two_sources_and_is_not_the_marked_type() {
        runner(TwoBeans.class).withPropertyValues("dataprism.identity.resolver=pass-through").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(IdentityResolver.class).getClass()).isEqualTo(PassThroughIdentityResolver.class);
        });
    }

    @Test
    void lazy_initialisation_does_not_hide_the_refusal() {
        runner(TwoBeans.class)
                .withInitializer(context -> context.addBeanFactoryPostProcessor(
                        new LazyInitializationBeanFactoryPostProcessor()))
                .run(result -> assertRefusedWithCount(result, 2));
    }

    /** Boot's post-processor exempts SmartInitializingSingleton beans; this one marks every unset definition lazy. */
    @Test
    void marking_every_unset_definition_lazy_does_not_hide_the_refusal() {
        runner(TwoBeans.class)
                .withInitializer(context -> context.addBeanFactoryPostProcessor(factory -> {
                    for (String name : factory.getBeanDefinitionNames()) {
                        if (factory.getBeanDefinition(name)
                                instanceof org.springframework.beans.factory.support.AbstractBeanDefinition definition
                                && definition.getLazyInit() == null) {
                            definition.setLazyInit(true);
                        }
                    }
                }))
                .run(result -> assertRefusedWithCount(result, 2));
    }

    // ---- application resolver, proxies -----------------------------------------------------------------------

    @Configuration(proxyBeanMethods = false)
    static class ApplicationResolver {
        @Bean IdentityResolver applicationResolver() { return new PassThroughIdentityResolver(); }
    }

    static class ProxyingPostProcessor implements BeanPostProcessor {
        private final Class<?> type;

        ProxyingPostProcessor(Class<?> type) {
            this.type = type;
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (!type.isInstance(bean) || bean instanceof org.springframework.aop.framework.Advised) {
                return bean;
            }
            ProxyFactory factory = new ProxyFactory(bean);
            factory.setProxyTargetClass(false);
            factory.setInterfaces(type);
            return factory.getProxy();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ProxyResolvers {
        @Bean static BeanPostProcessor proxyResolvers() { return new ProxyingPostProcessor(IdentityResolver.class); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ProxyOrchestrators {
        @Bean static BeanPostProcessor proxyOrchestrators() {
            return new ProxyingPostProcessor(ContextOrchestrator.class);
        }
    }

    @Test
    void an_application_resolver_wins_and_is_the_only_resolver_even_when_proxied() {
        runner(TwoBeans.class, ApplicationResolver.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(IdentityResolver.class)).hasSize(1).containsKey("applicationResolver");
        });
        runner(TwoBeans.class, ApplicationResolver.class, ProxyResolvers.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(IdentityResolver.class)).hasSize(1).containsKey("applicationResolver");
        });
    }

    @Test
    void a_proxied_defaulted_resolver_is_still_refused() {
        runner(TwoBeans.class, ProxyResolvers.class).run(result -> assertRefusedWithCount(result, 2));
    }

    // ---- decorated default (amendment 3): the guard decides by the bean's origin, not its instance type ------

    /** A plain decorator, not a Spring proxy, such as a timing or tracing wrapper. */
    static final class DecoratedResolver implements IdentityResolver {
        private final IdentityResolver delegate;

        DecoratedResolver(IdentityResolver delegate) {
            this.delegate = delegate;
        }

        @Override public CanonicalId resolve(SourceRef ref) { return delegate.resolve(ref); }

        @Override public List<SourceRef> expand(CanonicalId id, List<String> sourceNames) {
            return delegate.expand(id, sourceNames);
        }
    }

    static class DecoratingPostProcessor implements BeanPostProcessor {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            return bean instanceof IdentityResolver resolver && !(bean instanceof DecoratedResolver)
                    ? new DecoratedResolver(resolver) : bean;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class DecorateResolvers {
        @Bean static BeanPostProcessor decorateResolvers() { return new DecoratingPostProcessor(); }
    }

    /** An application resolver under the starter's own bean name. */
    @Configuration(proxyBeanMethods = false)
    static class SameNameApplicationResolver {
        @Bean IdentityResolver dataPrismPassThroughIdentityResolver() { return new PassThroughIdentityResolver(); }
    }

    /** An application resolver the starter cannot see: the declared type names nothing. */
    @Configuration(proxyBeanMethods = false)
    static class InvisibleResolver {
        @Bean Object hiddenResolver() { return new PassThroughIdentityResolver(); }
    }

    @Test
    void a_resolver_the_starter_cannot_see_beside_the_default_is_refused() {
        runner(OneBean.class, InvisibleResolver.class).run(result -> {
            assertThat(result).hasFailed();
            Throwable cause = root(result.getStartupFailure());
            assertThat(cause).isInstanceOf(DataPrismConfigurationException.class);
            assertThat(cause.getMessage()).startsWith("MISSING_IDENTITY_RESOLVER")
                    .contains("another IdentityResolver bean exists beside the default")
                    .contains("dataprism.identity.resolver").doesNotContain("hiddenResolver");
        });
    }

    /** The same, marked primary: once created it is what injection would select, which the guard must not ask. */
    @Configuration(proxyBeanMethods = false)
    static class HiddenPrimaryResolver {
        @Bean @Primary Object hiddenResolver() { return new PassThroughIdentityResolver(); }
    }

    @Test
    void a_hidden_primary_resolver_beside_the_default_is_refused_with_one_source_and_with_two() {
        runner(OneBean.class, HiddenPrimaryResolver.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_IDENTITY_RESOLVER")
                    .contains("another IdentityResolver bean exists beside the default");
        });
        runner(TwoBeans.class, HiddenPrimaryResolver.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_IDENTITY_RESOLVER");
        });
    }

    static final List<String> CREATED = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** An orchestrator that takes the resolver, declared before a hidden primary one: it is built on the default. */
    @Configuration(proxyBeanMethods = false)
    static class ResolverTakingOrchestratorThenHiddenPrimary {
        @Bean
        ContextOrchestrator resolverTakingOrchestrator(List<DataSourceAdapter<?>> adapters, IdentityResolver resolver) {
            CREATED.add("orchestrator:" + resolver.getClass().getSimpleName());
            return orchestratorOver(adapters);
        }

        @Bean @Primary Object hiddenResolver() {
            CREATED.add("hidden");
            return new PassThroughIdentityResolver();
        }
    }

    @Test
    void a_hidden_primary_resolver_created_after_the_orchestrator_is_refused_with_one_source_and_with_two() {
        for (Class<?> sources : List.of(OneBean.class, TwoBeans.class)) {
            CREATED.clear();
            runner(sources, ResolverTakingOrchestratorThenHiddenPrimary.class).run(result -> {
                assertThat(CREATED).containsExactly("orchestrator:" + DefaultedPassThroughIdentityResolver.class
                        .getSimpleName(), "hidden");
                assertThat(result).hasFailed();
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_IDENTITY_RESOLVER")
                        .contains("another IdentityResolver bean exists beside the default");
            });
        }
    }

    @Test
    void a_hidden_primary_resolver_is_accepted_when_pass_through_is_explicit() {
        runner(TwoBeans.class, HiddenPrimaryResolver.class)
                .withPropertyValues("dataprism.identity.resolver=pass-through")
                .run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void a_second_resolver_does_not_refuse_when_the_application_resolver_is_the_only_one_or_pass_through_is_explicit() {
        runner(OneBean.class, InvisibleResolver.class).withPropertyValues("dataprism.identity.resolver=pass-through")
                .run(result -> assertThat(result).hasNotFailed());
        runner(OneBean.class, ApplicationResolver.class).run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void a_decorated_defaulted_resolver_is_still_refused_with_two_sources() {
        runner(TwoBeans.class, DecorateResolvers.class).run(result -> assertRefusedWithCount(result, 2));
    }

    /** The properties and the startup report, which the guard's own runner leaves out. */
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DataPrismProperties.class)
    @Import(EffectiveSettingsReport.Wiring.class)
    static class ReportAndProperties {
    }

    @Test
    void a_decorated_defaulted_resolver_starts_with_one_source_and_the_report_still_lists_it(CapturedOutput output) {
        runner(OneBean.class, DecorateResolvers.class, ReportAndProperties.class)
                .withPropertyValues(DefaultedSettingsConfigurationTest.asArray(DefaultedSettingsConfigurationTest.required()))
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(result.getBean(IdentityResolver.class))
                            .isNotInstanceOf(DefaultedPassThroughIdentityResolver.class);
                    assertThat(output.getAll())
                            .contains("dataprism.identity.resolver=pass-through (default: one source served)");
                });
    }

    @Test
    void a_decorated_resolver_starts_with_two_sources_when_pass_through_is_explicit_or_the_application_supplies_one() {
        runner(TwoBeans.class, DecorateResolvers.class).withPropertyValues("dataprism.identity.resolver=pass-through")
                .run(result -> assertThat(result).hasNotFailed());
        runner(TwoBeans.class, DecorateResolvers.class, ApplicationResolver.class)
                .run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void an_application_resolver_under_the_starters_bean_name_is_accepted_with_two_sources() {
        runner(TwoBeans.class, SameNameApplicationResolver.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(IdentityResolver.class)).hasSize(1)
                    .containsKey("dataPrismPassThroughIdentityResolver");
            assertThat(result.getBean(DefaultContextOrchestrator.class).sourceCount()).isEqualTo(2);
        });
    }

    @Test
    void an_application_resolver_registered_as_a_singleton_is_accepted_with_two_sources() {
        runner(TwoBeans.class)
                .withInitializer(context -> context.getBeanFactory()
                        .registerSingleton("applicationResolver", new PassThroughIdentityResolver()))
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(result.getBeansOfType(IdentityResolver.class)).containsOnlyKeys("applicationResolver");
                });
    }

    /** A bean factory that cannot read the default resolver's definition, so its origin is unknown. */
    @Test
    void a_resolver_whose_origin_cannot_be_read_counts_as_the_default_and_is_refused() {
        new ApplicationContextRunner(() -> new AnnotationConfigApplicationContext(
                new org.springframework.beans.factory.support.DefaultListableBeanFactory() {
                    @Override
                    public org.springframework.beans.factory.config.BeanDefinition getMergedBeanDefinition(String name) {
                        if ("dataPrismPassThroughIdentityResolver".equals(name)) {
                            throw new IllegalStateException("unreadable");
                        }
                        return super.getMergedBeanDefinition(name);
                    }
                }))
                .withUserConfiguration(TwoBeans.class, IdentityResolverSelection.class, FrameworkOrchestrator.class)
                .run(result -> assertRefusedWithCount(result, 2));
    }

    @Test
    void a_proxied_framework_orchestrator_is_still_counted() {
        runner(TwoBeans.class, ProxyOrchestrators.class).run(result -> assertRefusedWithCount(result, 2));
    }

    // ---- parent and child ------------------------------------------------------------------------------------

    @Test
    void a_child_orchestrator_counts_the_adapters_of_its_ancestors() {
        try (AnnotationConfigApplicationContext parent = new AnnotationConfigApplicationContext(OneBean.class)) {
            new ApplicationContextRunner().withParent(parent)
                    .withUserConfiguration(ChildAdapter.class, IdentityResolverSelection.class,
                            FrameworkOrchestrator.class)
                    .run(result -> assertRefusedWithCount(result, 2));
            new ApplicationContextRunner().withParent(parent)
                    .withUserConfiguration(IdentityResolverSelection.class, FrameworkOrchestrator.class)
                    .run(result -> assertThat(result).hasNotFailed());
        }
        runner(ChildAdapter.class).run(result -> assertThat(result).hasNotFailed());
    }

    @Configuration(proxyBeanMethods = false)
    static class ChildAdapter {
        @Bean Adapter beta() { return new Adapter(BETA); }
    }

    // ---- custom orchestrators, orchestrator counts -----------------------------------------------------------

    @Configuration(proxyBeanMethods = false)
    static class CustomOrchestrator {
        @Bean ContextOrchestrator custom() {
            return (request, privacy, caller) -> {
                throw new AssertionError();
            };
        }
        @Bean Adapter alpha() { return new Adapter(ALPHA); }
    }

    private ApplicationContextRunner withoutFramework(Class<?>... sources) {
        return new ApplicationContextRunner().withUserConfiguration(sources)
                .withUserConfiguration(IdentityResolverSelection.class);
    }

    @Test
    void a_custom_orchestrator_with_a_defaulted_resolver_is_refused_without_a_count() {
        withoutFramework(CustomOrchestrator.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_IDENTITY_RESOLVER")
                    .contains("custom ContextOrchestrator").doesNotContain("1 sources");
        });
        withoutFramework(CustomOrchestrator.class, ProxyOrchestrators.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).contains("custom ContextOrchestrator");
        });
    }

    @Test
    void a_custom_orchestrator_starts_with_an_explicit_pass_through_or_an_application_resolver() {
        withoutFramework(CustomOrchestrator.class).withPropertyValues("dataprism.identity.resolver=pass-through")
                .run(result -> assertThat(result).hasNotFailed());
        withoutFramework(CustomOrchestrator.class, ApplicationResolver.class)
                .run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void no_orchestrator_at_all_is_refused_and_says_how_to_configure_a_source() {
        withoutFramework().run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_IDENTITY_RESOLVER")
                    .contains("no ContextOrchestrator found").contains("dataprism.sources")
                    .contains("dataprism.json-sources.config-location").contains("@DataPrismSource")
                    .contains("dataprism.identity.resolver");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class OneAdapterTwoOrchestrators {
        @Bean Adapter alpha() { return new Adapter(ALPHA); }
        @Bean ContextOrchestrator first(List<DataSourceAdapter<?>> adapters) { return orchestratorOver(adapters); }
        @Bean ContextOrchestrator second() {
            return orchestratorOver(List.of(new Adapter("zz-a"), new Adapter("zz-b"), new Adapter("zz-c")));
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class PrimaryOneAndAnotherOne {
        @Bean @Primary ContextOrchestrator primary() { return orchestratorOver(List.of(new Adapter(ALPHA))); }
        @Bean ContextOrchestrator another() { return orchestratorOver(List.of(new Adapter(BETA))); }
    }

    @Configuration(proxyBeanMethods = false)
    static class PrimaryOneAndCustom {
        @Bean @Primary ContextOrchestrator primary() { return orchestratorOver(List.of(new Adapter(ALPHA))); }
        @Bean ContextOrchestrator custom() {
            return (request, privacy, caller) -> {
                throw new AssertionError();
            };
        }
    }

    @Test
    void the_largest_framework_orchestrator_decides_not_the_first_or_the_primary() {
        withoutFramework(OneAdapterTwoOrchestrators.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).contains("3 sources");
        });
        withoutFramework(PrimaryOneAndAnotherOne.class).run(result -> assertThat(result).hasNotFailed());
        withoutFramework(PrimaryOneAndCustom.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).contains("custom ContextOrchestrator");
        });
    }
}
