package io.github.aindriub.dataprism.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Repository rule 1 for generated adapters: {@code connectors.rest.declared} has no dependency on the MCP layer,
 * so a generated adapter reaches it only through the orchestrator and the privacy engine.
 */
class DeclaredSourcesArchitectureTest {

    private static final String DECLARED = "io.github.aindriub.dataprism.connectors.rest.declared..";
    private static JavaClasses CLASSES;

    @BeforeAll
    static void importWholeGraph() throws IOException {
        CLASSES = ModuleGraph.importedMainClasses();
    }

    @Test
    @DisplayName("connectors.rest.declared does not depend on data-prism-mcp")
    void declaredSourcesDoNotReachTheMcpLayer() {
        assertThat(CLASSES.stream().filter(c -> c.getPackageName().startsWith(DECLARED.replace("..", ""))).count())
                .as("the package is imported, so the rule is not vacuous").isPositive();
        noClasses().that().resideInAPackage(DECLARED)
                .should().dependOnClassesThat().resideInAPackage("io.github.aindriub.dataprism.mcp..")
                .check(CLASSES);
    }
}
