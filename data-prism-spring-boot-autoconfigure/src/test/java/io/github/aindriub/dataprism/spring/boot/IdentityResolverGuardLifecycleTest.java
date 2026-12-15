package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard decides before anything that serves requests starts. No embedded web server is on this module's test
 * classpath, so a lifecycle bean at the phase a web server starts at (one below it for the earlier probe) stands
 * for it: a check moved to a lifecycle or to {@code ApplicationReadyEvent} would be recorded after it, or not
 * stop it from starting.
 */
class IdentityResolverGuardLifecycleTest {
    /** WebServerStartStopLifecycle's phase. */
    private static final int WEB_SERVER_PHASE = Integer.MAX_VALUE - 1;

    static final List<String> EVENTS = Collections.synchronizedList(new ArrayList<>());

    static final class RecordingLifecycle implements SmartLifecycle {
        private final String name;
        private final int phase;
        private boolean running;

        RecordingLifecycle(String name, int phase) {
            this.name = name;
            this.phase = phase;
        }

        @Override public void start() { EVENTS.add(name + " start"); running = true; }
        @Override public void stop() { running = false; }
        @Override public boolean isRunning() { return running; }
        @Override public int getPhase() { return phase; }
    }

    @Configuration(proxyBeanMethods = false)
    static class Recorders {
        @Bean static RecordingLifecycle beforeServer() { return new RecordingLifecycle("probe", WEB_SERVER_PHASE - 1); }
        @Bean static RecordingLifecycle server() { return new RecordingLifecycle("server", WEB_SERVER_PHASE); }

        /** Records the moment the guard's own check runs: registered right after it, in the same callback phase. */
        @Bean
        static SmartInitializingSingleton afterTheGuard(org.springframework.beans.factory.BeanFactory factory) {
            return () -> EVENTS.add("singletons instantiated");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TwoSources {
        @Bean IdentityResolverGuardTest.Adapter alpha() { return new IdentityResolverGuardTest.Adapter("zz-alpha"); }
        @Bean IdentityResolverGuardTest.Adapter beta() { return new IdentityResolverGuardTest.Adapter("zz-beta"); }
    }

    @Configuration(proxyBeanMethods = false)
    static class OneSource {
        @Bean DataSourceAdapter<TestPayload> alpha() { return new IdentityResolverGuardTest.Adapter("zz-alpha"); }
    }

    private ApplicationContextRunner runner(Class<?> sources) {
        EVENTS.clear();
        return new ApplicationContextRunner().withUserConfiguration(sources, Recorders.class,
                IdentityResolverSelection.class, IdentityResolverGuardTest.FrameworkOrchestrator.class);
    }

    @Test
    void in_a_starting_context_the_guard_has_decided_before_any_lifecycle_starts() {
        runner(OneSource.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(EVENTS).containsExactly("singletons instantiated", "probe start", "server start");
        });
    }

    @Test
    void in_a_refusing_context_nothing_starts() {
        runner(TwoSources.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(EVENTS).doesNotContain("probe start", "server start");
        });
    }
}
