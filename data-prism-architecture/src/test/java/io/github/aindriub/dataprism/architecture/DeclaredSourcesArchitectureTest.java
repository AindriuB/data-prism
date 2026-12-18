package io.github.aindriub.dataprism.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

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
        Path root = ModuleGraph.repositoryRoot();
        CLASSES = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPaths(ModuleGraph.mainClassesDirectories(root, ModuleGraph.declaredModules(root.resolve("pom.xml"))));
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
