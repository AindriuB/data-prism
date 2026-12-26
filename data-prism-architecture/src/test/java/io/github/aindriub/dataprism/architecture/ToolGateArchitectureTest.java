package io.github.aindriub.dataprism.architecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.AuthorizationDecision;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.PrivacySession;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.ToolAdmission;
import io.github.aindriub.dataprism.security.ToolInvocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.stream.Collectors;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * In {@code data-prism-mcp} only {@code ToolGate} authorises, resolves a scope or admits, so a tool cannot reach a
 * session by a path of its own that leaves out a step. Built from predicates so a fixture can prove it fails.
 */
class ToolGateArchitectureTest {

    private static final String GATE = "io.github.aindriub.dataprism.mcp.ToolGate";

    private static JavaClasses MCP;

    @BeforeAll
    static void importMcp() throws IOException {
        Path root = ModuleGraph.repositoryRoot();
        MCP = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPaths(ModuleGraph.mainClassesDirectories(root, List.of("data-prism-mcp")));
    }

    private static boolean isGate(JavaClass c) {
        return c.getName().equals(GATE) || c.getName().startsWith(GATE + "$");
    }

    /** A call or a method reference to one of the three gated methods, on the type or a subtype. */
    private static DescribedPredicate<JavaAccess<?>> aGatedStep() {
        return DescribedPredicate.describe("authorize, resolve or admit",
                access -> gatedStep(access) != null);
    }

    private static String gatedStep(JavaAccess<?> access) {
        JavaClass owner = access.getTarget().getOwner();
        String method = access.getTarget().getName();
        if (method.equals("authorize") && owner.isAssignableTo(AuthorizationService.class)) {
            return method;
        }
        if (method.equals("resolve") && owner.isAssignableTo(ScopeResolver.class)) {
            return method;
        }
        return method.equals("admit") && owner.isAssignableTo(ToolAdmission.class) ? method : null;
    }

    private static ArchRule onlyTheGate(DescribedPredicate<JavaClass> origin) {
        return noClasses().that(origin)
                .should().accessTargetWhere(aGatedStep())
                .because("a tool takes every step through ToolGate, or it can leave one out");
    }

    @Test
    void onlyTheToolGateAuthorisesResolvesAndAdmits() {
        onlyTheGate(DescribedPredicate.describe("are not ToolGate or nested in it", c -> !isGate(c))).check(MCP);
    }

    @Test
    void theToolGateIsFoundCallingAllThree() {
        assertThat(MCP.stream().filter(ToolGateArchitectureTest::isGate)
                .flatMap(c -> c.getAccessesFromSelf().stream())
                .map(ToolGateArchitectureTest::gatedStep)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet()))
                .containsExactlyInAnyOrder("authorize", "resolve", "admit");
    }

    // ---- fixtures: the rule must be able to fail ----

    static final class FixtureAuthorises {
        AuthorizationDecision go(AuthorizationService service, AuthenticatedCaller caller, ToolInvocation tool) {
            return service.authorize(caller, tool);
        }
    }

    static final class FixtureRefersToResolve {
        Resolve go(ScopeResolver resolver) {
            return resolver::resolve;
        }
    }

    interface Resolve {
        PrivacySession apply(AuthenticatedCaller caller, AuthorizationDecision decision, Clock clock);
    }

    static final class FixtureRefersToAdmit {
        Admit go(ToolAdmission admission) {
            return admission::admit;
        }
    }

    interface Admit {
        Object apply(AuthenticatedCaller caller, String tool, String scopeId, String binding);
    }

    private static boolean fails(Class<?> fixture) {
        return onlyTheGate(DescribedPredicate.describe(fixture.getSimpleName(),
                c -> c.getName().equals(fixture.getName())))
                .evaluate(new ClassFileImporter().importClasses(fixture, AuthorizationService.class,
                        ScopeResolver.class, ToolAdmission.class))
                .hasViolation();
    }

    @Test
    void theRuleFailsForAClassThatAuthorises() {
        assertThat(fails(FixtureAuthorises.class)).isTrue();
    }

    @Test
    void theRuleFailsForAMethodReference() {
        assertThat(fails(FixtureRefersToAdmit.class)).isTrue();
        assertThat(fails(FixtureRefersToResolve.class)).isTrue();
    }
}
