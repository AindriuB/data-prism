package io.github.aindriub.dataprism.architecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Only the fan-out calls a source. A caller that holds the {@link DataSourceAdapter} interface can otherwise read a
 * source record without it passing through the privacy engine.
 */
class SourceCallArchitectureTest {

    /** Top-level names; their nested classes are allowed too. The JSON adapter passes its delegate's answer on. */
    private static final Set<String> ALLOWED_CALLERS = Set.of(
            "io.github.aindriub.dataprism.orchestration.SourceFanOut",
            "io.github.aindriub.dataprism.connectors.rest.ConfiguredJsonDataSourceAdapter");

    /**
     * A call or method reference; through a subtype the target owner is the subtype. A generic adapter's
     * compiler-written bridge method calls its own {@code fetch}, so bridge origins do not count.
     */
    private static final DescribedPredicate<JavaAccess<?>> FETCHES_A_SOURCE =
            new DescribedPredicate<>("is DataSourceAdapter.fetch (call or method reference)") {
                @Override
                public boolean test(JavaAccess<?> access) {
                    return !access.getOrigin().getModifiers().contains(JavaModifier.BRIDGE)
                            && access.getTarget() instanceof CodeUnitAccessTarget
                            && access.getTarget().getName().equals("fetch")
                            && access.getTarget().getOwner().isAssignableTo(DataSourceAdapter.class);
                }
            };

    private static final ArchRule ONLY_THE_FAN_OUT_CALLS_A_SOURCE = noClasses()
            .that(new DescribedPredicate<JavaClass>("are not an allowed source caller") {
                @Override
                public boolean test(JavaClass origin) {
                    return !ALLOWED_CALLERS.contains(topLevelName(origin));
                }
            })
            .should().accessTargetWhere(FETCHES_A_SOURCE)
            .because("a source record reaches the model only through the privacy engine");

    private static JavaClasses classes;

    @BeforeAll
    static void importWholeGraph() throws IOException {
        Path repositoryRoot = ModuleGraph.repositoryRoot();
        List<String> modules = ModuleGraph.declaredModules(repositoryRoot.resolve("pom.xml"));
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPaths(ModuleGraph.mainClassesDirectories(repositoryRoot, modules));
    }

    private static String topLevelName(JavaClass type) {
        return type.getName().split("\\$")[0];
    }

    @Test
    void onlyTheFanOutCallsASource() {
        ONLY_THE_FAN_OUT_CALLS_A_SOURCE.check(classes);
    }

    /** Without this the rule would still pass if its predicate matched nothing. */
    @Test
    void bothAllowedCallersAreSeenCallingFetch() {
        Set<String> callers = classes.stream()
                .flatMap(type -> type.getAccessesFromSelf().stream())
                .filter(FETCHES_A_SOURCE)
                .map(access -> topLevelName(access.getOriginOwner()))
                .collect(Collectors.toSet());

        assertThat(callers).containsExactlyInAnyOrderElementsOf(ALLOWED_CALLERS);
    }

    @Test
    void ruleCatchesACallOnTheInterface() {
        assertViolation(InterfaceCallerFixture.class);
    }

    @Test
    void ruleCatchesACallOnAnImplementingClass() {
        assertViolation(ImplementationCallerFixture.class);
    }

    @Test
    void ruleCatchesAMethodReference() {
        assertViolation(MethodReferenceFixture.class);
    }

    private static void assertViolation(Class<?> fixture) {
        JavaClasses imported = new ClassFileImporter().importClasses(fixture);
        assertThatThrownBy(() -> ONLY_THE_FAN_OUT_CALLS_A_SOURCE.check(imported))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(fixture.getSimpleName());
    }

    static final class InterfaceCallerFixture {
        Object call(DataSourceAdapter<String> adapter, DataRequest request) {
            return adapter.fetch(request);
        }
    }

    static final class ImplementationCallerFixture {
        Object call(FixtureAdapter adapter, DataRequest request) {
            return adapter.fetch(request);
        }
    }

    static final class MethodReferenceFixture {
        Function<DataRequest, String> reference(DataSourceAdapter<String> adapter) {
            return adapter::fetch;
        }
    }

    abstract static class FixtureAdapter implements DataSourceAdapter<String> {
        @Override
        public String fetch(DataRequest request) {
            return "invented";
        }
    }
}
