package io.github.aindriub.dataprism.example.starteryaml;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No key material under the examples: no key or keystore file, no PEM block, no private JWK member. The root is
 * the system property {@code keymaterial.scan.root}, by default the {@code examples/} directory.
 *
 * <p>Skipped: a {@code target} directory beside a {@code pom.xml}. It is Maven's build output, which git ignores
 * and every build replaces. Everything else is read, this file included, so its patterns are built from parts.
 */
class KeyMaterialNotCommittedTest {

    private static final List<String> KEY_EXTENSIONS = List.of(".pem", ".key", ".p12", ".jks", ".jwk");
    private static final Pattern KEY_CONTENT =
            Pattern.compile("-----" + "BEGIN" + "|\"" + "d" + "\"\\s*:");

    @Test
    void noKeyMaterialIsCommitted() throws IOException {
        Path root = scanRoot();
        List<Path> found = new ArrayList<>();
        int[] scanned = {0};
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                boolean buildOutput = directory.getFileName() != null
                        && directory.getFileName().toString().equals("target")
                        && Files.exists(directory.resolveSibling("pom.xml"));
                return buildOutput ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                scanned[0]++;
                String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (KEY_EXTENSIONS.stream().anyMatch(name::endsWith)
                        || KEY_CONTENT.matcher(Files.readString(file, StandardCharsets.ISO_8859_1)).find()) {
                    found.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });

        assertThat(scanned[0]).as("files scanned under %s", root).isPositive();
        assertThat(found).as("files holding key material").isEmpty();
    }

    /** Maven runs a module's tests in its own directory, so {@code examples/} is the parent of this one. */
    private static Path scanRoot() {
        String configured = System.getProperty("keymaterial.scan.root");
        if (configured != null) {
            return Path.of(configured).toAbsolutePath();
        }
        Path module = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path parent = module.getParent();
        return parent.getFileName().toString().equals("examples") ? parent : module;
    }
}
