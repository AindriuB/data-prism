package io.github.aindriub.dataprism.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Every `startup` code of the frozen code list has a hint and one row in docs/configuration.md. */
class RefusalGuideCoverageTest {

    private static final Pattern CODE = Pattern.compile("\\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\\b");
    private static final Pattern PROPERTY = Pattern.compile(
            "\\bdataprism(?:\\.(?:[a-z][a-z0-9-]*|<[a-z-]+>))+");
    private static final Pattern ANCHOR = Pattern.compile("<a id=\"([a-z0-9_]+)\"></a>");

    private static final Map<String, String> FROZEN = frozen();

    static List<String> startupCodes() {
        return FROZEN.entrySet().stream().filter(e -> e.getValue().contains("startup"))
                .map(Map.Entry::getKey).sorted().toList();
    }

    @ParameterizedTest
    @MethodSource("startupCodes")
    void everyStartupCodeHasAHintAndOneDocumentedRow(String code) throws IOException {
        RefusalGuide.Hint hint = RefusalGuide.hint(code).orElseThrow(() -> new AssertionError("no hint: " + code));
        assertThat(hint.place()).isNotBlank();
        assertThat(hint.example()).isNotBlank();

        String text = hint.place() + " | " + hint.example();
        for (Matcher m = CODE.matcher(text); m.find();) {
            // Capability names are frozen too, on other surfaces: only another startup code would mislead.
            if (!m.group().equals(code)) {
                assertThat(startupCodes()).as("hint of %s names another code", code).doesNotContain(m.group());
            }
        }
        Set<String> known = metadataAndGaps();
        for (Matcher m = PROPERTY.matcher(text); m.find();) {
            assertThat(isProperty(m.group(), known)).as("%s names unknown property %s", code, m.group()).isTrue();
        }

        String anchor = "<a id=\"" + code.toLowerCase(java.util.Locale.ROOT) + "\"></a>";
        List<String> rows = docs().stream().filter(line -> line.contains(anchor)).toList();
        assertThat(rows).as("rows anchored %s", anchor).hasSize(1);
        assertThat(rows.getFirst()).contains("`" + code + "`", "`" + hint.example() + "`");
        assertThat(rows.getFirst().replace("`", "")).contains(hint.place());
    }

    @Test
    void neitherTheGuideNorTheIndexHasAnEntryForAnyOtherCode() throws IOException {
        assertThat(new TreeSet<>(RefusalGuide.codes())).containsExactlyElementsOf(startupCodes());
        List<String> anchors = docs().stream().flatMap(line -> ANCHOR.matcher(line).results())
                .map(r -> r.group(1).toUpperCase(java.util.Locale.ROOT)).sorted().toList();
        assertThat(anchors).containsExactlyElementsOf(startupCodes());
    }

    /** Loaded as application.yaml would be, so that a pasted line is what Spring reads. */
    @Test
    void everyPropertyAndSpringKeyExampleParsesAsPrintedWithAKeyThePlaceNames() {
        SoftAssertions softly = new SoftAssertions();
        for (String code : startupCodes()) {
            RefusalGuide.Hint hint = RefusalGuide.hint(code).orElseThrow();
            boolean pasted = hint.place().startsWith("property ") || hint.place().startsWith("spring key ");
            if (pasted && !hint.example().startsWith("remove ")) {
                softly.check(() -> assertParses(code, hint));
            }
        }
        softly.assertAll();
    }

    private static void assertParses(String code, RefusalGuide.Hint hint) {
        List<PropertySource<?>> loaded;
        try {
            loaded = new YamlPropertySourceLoader().load(code,
                    new ByteArrayResource(hint.example().getBytes(StandardCharsets.UTF_8)));
        } catch (IOException | RuntimeException notYaml) {
            throw new AssertionError(code + ": not YAML: " + hint.example(), notYaml);
        }
        assertThat(loaded).as("%s sets nothing", code).hasSize(1);
        EnumerablePropertySource<?> source = (EnumerablePropertySource<?>) loaded.getFirst();
        for (String name : source.getPropertyNames()) {
            String key = name.replaceAll("\\[\\d+]", "");
            assertThat(names(hint.place(), key)).as("%s: the place does not name %s", code, key).isTrue();
            // A value with a space in it, or in an entry of a comma list, is prose that would be pasted.
            assertThat(String.valueOf(source.getProperty(name)).split(",\\s*"))
                    .as("%s: the value of %s holds prose", code, key).allMatch(v -> v.matches("\\S+"));
        }
    }

    /**
     * A full name in the place, a key below one, or a {@code .last} shorthand beside one. A key of a file the
     * operator writes is named by its first word.
     */
    private static boolean names(String place, String key) {
        if (!key.startsWith("dataprism.") && !key.startsWith("spring.")) {
            return place.matches(".*\\b" + Pattern.quote(key.split("\\.")[0]) + "\\b.*");
        }
        List<String> full = Pattern.compile("\\b(?:dataprism|spring)(?:\\.(?:[a-zA-Z][a-zA-Z0-9-]*|<[a-z-]+>))+")
                .matcher(place).results().map(MatchResult::group).toList();
        List<String> shortened = Pattern.compile("(?<![a-z0-9>-])\\.([a-z][a-z0-9-]*)").matcher(place).results()
                .map(r -> r.group(1)).toList();
        return full.stream().anyMatch(p -> key.matches(
                p.replace(".", "\\.").replaceAll("<[a-z-]+>", "[^.]+") + "(\\..+)?")
                || shortened.stream().anyMatch(s -> key.equals(p.substring(0, p.lastIndexOf('.') + 1) + s)));
    }

    private static List<String> docs() throws IOException {
        return Files.readAllLines(Path.of("..", "docs", "configuration.md"), StandardCharsets.UTF_8);
    }

    private static Map<String, String> frozen() {
        try {
            Map<String, String> out = new HashMap<>();
            for (String line : Files.readAllLines(Path.of("..", "data-prism-architecture", "src", "test",
                    "resources", "freeze", "codes.txt"))) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    String[] f = line.split(" ");
                    out.merge(f[1], f[0], (a, b) -> a + " " + b);
                }
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A metadata key or group, a declared metadata gap, or one entry of a map of plain values. */
    private static boolean isProperty(String raw, Set<String> known) {
        String key = raw.replaceAll("\\.<[a-z-]+>$", "").replaceAll("<[a-z-]+>", "*");
        String parent = key.substring(0, key.lastIndexOf('.'));
        return known.stream().anyMatch(k -> k.startsWith(key + ".")
                || key.matches(k.replace(".", "\\.").replace("*", "[^.]+")))
                || known.contains("map:" + parent);
    }

    private static Set<String> metadataAndGaps() throws IOException {
        Set<String> out = new TreeSet<>();
        JsonMapper mapper = JsonMapper.builder().build();
        for (String name : List.of("META-INF/spring-configuration-metadata.json",
                "META-INF/additional-spring-configuration-metadata.json")) {
            Enumeration<java.net.URL> urls = RefusalGuideCoverageTest.class.getClassLoader().getResources(name);
            while (urls.hasMoreElements()) {
                try (InputStream in = urls.nextElement().openStream()) {
                    for (JsonNode p : mapper.readTree(in).path("properties")) {
                        String key = p.path("name").asString();
                        String type = p.path("type").asString("");
                        out.add(key);
                        if (type.startsWith("java.util.Map<java.lang.String,java.")) {
                            out.add("map:" + key);
                        }
                    }
                }
            }
        }
        try (InputStream in = RefusalGuideCoverageTest.class.getResourceAsStream("/configuration-metadata-gaps.txt")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.startsWith("outside-binding|")) {
                    out.add(line.split("\\|")[1]);
                }
            }
        }
        return out;
    }
}
