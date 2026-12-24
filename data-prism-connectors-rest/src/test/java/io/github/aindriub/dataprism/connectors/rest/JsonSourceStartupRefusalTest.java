package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every startup refusal a configured JSON source can raise: the core type, its code, no cause, a {@code where}
 * that names the source and key (or the file), and no configured value. Everything planted is invented.
 */
class JsonSourceStartupRefusalTest {

    private static final String PLANTED = "PLANTED";

    private static final String SOURCE = """
            json-sources:
              customers:
                base-url: https://api.example.invalid/PLANTED
                path: /c/{subject}
                timeout: PT2S
                model-version: PLANTED-v1
                subject-json-path: ref
                fields:
                  ref:
                    identifier: true
            """;

    private static final String TLS = """
            tls:
              key-store: /nowhere/PLANTED-key.p12
              key-store-password-env: PATH
              trust-store: /nowhere/PLANTED-trust.p12
              trust-store-password-env: PATH
              store-type: PKCS12
            """;

    /**
     * @param where expected {@code where}; {@code $0} is the first file's location as {@code describe()} shows it,
     *              {@code $1} the second's; {@code $end1} is the end of the second's, marked as cut;
     *              {@code @DIR@} in a file is the directory holding it, where {@code key.p12} is an empty store
     * @param files the json-sources files
     * @param properties further properties
     */
    record Row(String name, String code, String where, List<String> files, List<String> properties) {
        @Override
        public String toString() {
            return name;
        }

        Row with(String... extra) {
            return new Row(name, code, where, files, List.of(extra));
        }
    }

    private static Row row(String name, String code, String where, String... files) {
        return new Row(name, code, where, List.of(files), List.of());
    }

    private static String replaced(String yaml, String from, String to) {
        assertThat(yaml).contains(from);
        return yaml.replace(from, to);
    }

    private static String source(String from, String to) {
        return replaced(SOURCE, from, to);
    }

    /** The source with one more line at source level. */
    private static String extra(String line) {
        return source("    fields:\n", "    " + line + "\n    fields:\n");
    }

    /** The source with one more {@code fields:} entry. */
    private static String field(String key, String body) {
        return SOURCE + "      \"" + key + "\":\n        " + body + "\n";
    }

    private static String reason(String key) {
        return field(key, "nonSensitive: PLANTED-reason");
    }

    static Stream<Row> codes() {
        String tooMany = SOURCE + IntStream.range(0, 65)
                .mapToObj(i -> "      \"$.o" + i + ".v\":\n        nonSensitive: PLANTED-reason\n")
                .reduce("", String::concat);
        String deep = "$" + ".a".repeat(16);
        return Stream.of(
                row("JSON_PATH_MALFORMED", "JSON_PATH_MALFORMED", "customers $.a[", reason("$.a[")),
                row("JSON_PATH_RECURSIVE_DESCENT", "JSON_PATH_RECURSIVE_DESCENT", "customers $..a", reason("$..a")),
                row("JSON_PATH_FILTER", "JSON_PATH_FILTER", "customers $.a[?(@.b)]", reason("$.a[?(@.b)]")),
                row("JSON_PATH_UNION", "JSON_PATH_UNION", "customers $.a['b','c']", reason("$.a['b','c']")),
                row("JSON_PATH_INDEX", "JSON_PATH_INDEX", "customers $.a[0]", reason("$.a[0]")),
                row("JSON_PATH_SLICE", "JSON_PATH_SLICE", "customers $.a[0:1]", reason("$.a[0:1]")),
                row("JSON_PATH_UNSUPPORTED", "JSON_PATH_UNSUPPORTED", "customers $.a.length()",
                        reason("$.a.length()")),
                row("JSON_PATH_DUPLICATE", "JSON_PATH_DUPLICATE", "customers $.ref", reason("$.ref")),
                row("JSON_PATH_LEAF_CROSSED", "JSON_PATH_LEAF_CROSSED", "customers $.a",
                        reason("$.a") + "      \"$.a.b\":\n        nonSensitive: PLANTED-reason\n"),
                row("JSON_PATH_NOT_A_FIELD", "JSON_PATH_NOT_A_FIELD", "customers $", reason("$")),
                row("JSON_PATH_OBJECT_IN_NESTED_ARRAY", "JSON_PATH_OBJECT_IN_NESTED_ARRAY", "customers $.a[*][*].b",
                        reason("$.a[*][*].b")),
                row("JSON_PATH_MIXED_ARRAY_SHAPE", "JSON_PATH_MIXED_ARRAY_SHAPE", "customers a",
                        reason("$.a.b") + "      \"$.a[*]\":\n        nonSensitive: PLANTED-reason\n"),
                row("JSON_PATH_TOO_DEEP", "JSON_PATH_TOO_DEEP", "customers " + deep, reason(deep)),
                row("JSON_PATH_TOO_MANY_OBJECTS", "JSON_PATH_TOO_MANY_OBJECTS", "customers fields", tooMany),
                row("JSON_PATH_RESERVED_KEY", "JSON_PATH_RESERVED_KEY", "customers fields",
                        replaced(reason("$['$dataprism.subject']"), "subject-json-path: ref",
                                "subject-json-path: $.id.ref").replace("      ref:\n", "      $.id.ref:\n")),
                row("JSON_PATH_CHAINABLE_WILDCARD", "JSON_PATH_CHAINABLE_WILDCARD", "customers $.ids[*]",
                        field("$.ids[*]", "identifier: true\n        chainable: true\n        keyNamespace: a-ref")),
                row("JSON_SOURCE_NESTED_CATALOGUE_RETIRED", "JSON_SOURCE_NESTED_CATALOGUE_RETIRED",
                        "customers nested-catalogues", extra("nested-catalogues: PLANTED")),
                row("JSON_SOURCE_CONFIG_INVALID no fields", "JSON_SOURCE_CONFIG_INVALID", "customers fields",
                        source("    fields:\n      ref:\n        identifier: true\n", "")),
                row("JSON_SOURCE_FIELD_INVALID two forms", "JSON_SOURCE_FIELD_INVALID", "customers both",
                        field("both", "identifier: true\n        nonSensitive: PLANTED-reason")),
                row("JSON_SOURCE_SUBJECT_INVALID wildcard", "JSON_SOURCE_SUBJECT_INVALID",
                        "customers subject-json-path",
                        source("subject-json-path: ref", "subject-json-path: \"$.PLANTED[*]\"")),
                row("JSON_SOURCE_TIMEOUT_INVALID missing", "JSON_SOURCE_TIMEOUT_INVALID", "customers timeout",
                        source("    timeout: PT2S\n", "")),
                row("JSON_SOURCE_BASE_URL_INVALID user-info", "JSON_SOURCE_BASE_URL_INVALID", "customers base-url",
                        source("https://api", "https://user:PLANTED@api")),
                row("DUPLICATE_JSON_SOURCE", "DUPLICATE_JSON_SOURCE", "customers", SOURCE, SOURCE),
                row("INVALID_CORRELATION_HEADER", "INVALID_CORRELATION_HEADER", "customers correlation-header",
                        extra("correlation-header: \"PLANTED header\"")),
                row("INVALID_REQUEST_LIMITS", "INVALID_REQUEST_LIMITS", "dataprism.limits", SOURCE)
                        .with("dataprism.limits.max-sources=1"),
                row("MODEL_DESCRIPTOR_RESOLVER_REPLACED", "MODEL_DESCRIPTOR_RESOLVER_REPLACED",
                        "dataprism.privacy.descriptor-file", SOURCE)
                        .with("dataprism.privacy.descriptor-file=/nowhere/PLANTED.yaml"),
                row("INVALID_SOURCE_DESCRIPTION", "INVALID_SOURCE_DESCRIPTION", "customers description.cost",
                        extra("description:\n      cost: PLANTED")),
                row("INVALID_CHAINABLE_FIELD", "INVALID_CHAINABLE_FIELD", "customers other",
                        field("other", "nonSensitive: PLANTED-reason\n        chainable: true")));
    }

    static Stream<Row> strictYaml() {
        return Stream.of(
                row("DUPLICATE_CONFIG_KEY", "DUPLICATE_CONFIG_KEY", "$0, key json-sources.customers.model-version",
                        extra("model-version: PLANTED-v2")),
                row("UNKNOWN_CONFIG_KEY", "UNKNOWN_CONFIG_KEY", "customers colour", extra("colour: PLANTED")),
                row("TRAILING_CONFIG_CONTENT", "TRAILING_CONFIG_CONTENT", "$0", SOURCE + "---\nPLANTED: 1\n"),
                row("NON_STRING_CONFIG_SCALAR", "NON_STRING_CONFIG_SCALAR", "customers timeout",
                        source("timeout: PT2S", "timeout: 5")),
                row("INVALID_CONFIG_BOOLEAN", "INVALID_CONFIG_BOOLEAN", "customers ref",
                        source("identifier: true", "identifier: PLANTED")),
                row("UNSUPPORTED_CONFIG_YAML", "UNSUPPORTED_CONFIG_YAML", "$0, key json-sources.customers.fields.ref",
                        source("      ref:\n", "      ref: &PLANTED\n")),
                row("INVALID_CONFIG_SHAPE", "INVALID_CONFIG_SHAPE", "customers description",
                        extra("description: PLANTED")),
                row("NULL_LIKE_CONFIG_SCALAR", "NULL_LIKE_CONFIG_SCALAR", "customers model-version",
                        source("model-version: PLANTED-v1", "model-version: \"NULL\"")));
    }

    /** The refusals whose key only the message named, which is not printed: {@code where} names it. */
    static Stream<Row> keys() {
        String duplicate = "DUPLICATE_CONFIG_KEY";
        String unsupported = "UNSUPPORTED_CONFIG_YAML";
        String unknown = "UNKNOWN_CONFIG_KEY";
        String odd = "\"a\\nb" + "x".repeat(100) + "\": PLANTED";
        String oddShown = "a?b" + "x".repeat(61);
        return Stream.of(
                row("duplicate key in a nested block", duplicate, "$0, key json-sources.customers.description.cost",
                        extra("description:\n      cost: cheap\n      cost: PLANTED")),
                row("duplicate key at the root", duplicate, "$0, key json-sources", SOURCE + "json-sources: PLANTED\n"),
                row("duplicate key in the second file", duplicate, "$1, key json-sources.others.timeout", SOURCE,
                        replaced(SOURCE.replace("customers:", "others:"), "timeout: PT2S\n",
                                "timeout: PT2S\n    timeout: PLANTED\n")),
                row("alias", unsupported, "$0, key json-sources.customers.timeout",
                        source("timeout: PT2S", "timeout: *PLANTED")),
                row("alias in a list", unsupported, "$0, key json-sources.customers.fields.f.classifications[1]",
                        field("f", "classifications: [PII, *PLANTED]")),
                row("explicit tag", unsupported, "$0, key json-sources.customers.timeout",
                        source("timeout: PT2S", "timeout: !PLANTED PT2S")),
                row("anchor on a key", unsupported, "$0, key json-sources.customers.timeout",
                        source("timeout: PT2S", "&PLANTED timeout: PT2S")),
                row("anchor on a key at the root", unsupported, "$0, key json-sources",
                        source("json-sources:", "&PLANTED json-sources:")),
                row("anchor on a list", unsupported, "$0, key json-sources.customers.fields.f.classifications",
                        field("f", "classifications: &PLANTED [PII]")),
                row("anchor on the root mapping", unsupported, "$0", "&PLANTED\n" + SOURCE),
                row("unknown key at the root", unknown, "$0, key colour", SOURCE + "colour: PLANTED\n"),
                row("unknown key at the root, long and with a line break", unknown, "$0, key " + oddShown,
                        SOURCE + odd + "\n"),
                row("unknown key under tls", unknown, "$0 tls.colour", TLS + "  colour: PLANTED\n" + SOURCE),
                row("unknown key in a description", unknown, "customers description.colour",
                        extra("description:\n      colour: PLANTED")),
                row("unknown key in a description, long and with a line break", unknown,
                        "customers description." + oddShown, extra("description:\n      " + odd)),
                row("unknown key in an identifier entry", unknown, "customers f.colour",
                        field("f", "identifier: true\n        colour: PLANTED")),
                row("unknown key in a nonSensitive entry", unknown, "customers f.colour",
                        field("f", "nonSensitive: PLANTED-reason\n        colour: PLANTED")),
                row("unknown key in a classified entry", unknown, "customers f.colour",
                        field("f", "classifications: PII\n        colour: PLANTED")),
                row("unknown key in an entry, long and with a line break", unknown, "customers f." + oddShown,
                        field("f", "classifications: PII\n        " + odd)));
    }

    static Stream<Row> raw() {
        String url = "base-url: https://api.example.invalid/PLANTED";
        String urlCode = "JSON_SOURCE_BASE_URL_INVALID";
        String urlAt = "customers base-url";
        String plain = SOURCE.replace("customers:", "plain:").replace("https://", "http://");
        String path = "path: /c/{subject}";
        return Stream.of(
                row("base-url missing", urlCode, urlAt, source("    " + url + "\n", "")),
                row("base-url not http", urlCode, urlAt, source(url, "base-url: ftp://api.example.invalid/PLANTED")),
                row("base-url without host", urlCode, urlAt, source(url, "base-url: \"https:PLANTED\"")),
                row("base-url http where https is needed", urlCode, urlAt,
                        source(url, "base-url: http://api.example.invalid/PLANTED")),
                row("base-url http beside tls in another file", urlCode, "plain base-url", TLS + SOURCE, plain
                        .replace("api.example.invalid", "127.0.0.1"))
                        .with("dataprism.transport.fixture-development=true"),
                row("base-url differs from the property", "JSON_SOURCE_BASE_URL_MISMATCH", urlAt, SOURCE)
                        .with("dataprism.sources.customers.base-url=https://other.example.invalid/PLANTED"),
                row("path missing", "JSON_SOURCE_PATH_INVALID", "customers path", source("    " + path + "\n", "")),
                row("path without subject", "JSON_SOURCE_PATH_INVALID", "customers path",
                        source(path, "path: /c/PLANTED")),
                row("path with two subjects", "JSON_SOURCE_PATH_INVALID", "customers path",
                        source(path, "path: /PLANTED/{subject}/{subject}")),
                row("timeout zero", "JSON_SOURCE_TIMEOUT_INVALID", "customers timeout",
                        source("PT2S", "PT0S")),
                row("timeout negative", "JSON_SOURCE_TIMEOUT_INVALID", "customers timeout",
                        source("PT2S", "PT-2S")),
                row("model-version missing", "JSON_SOURCE_CONFIG_INVALID", "customers model-version",
                        source("    model-version: PLANTED-v1\n", "")),
                row("file is not YAML", "JSON_SOURCE_CONFIG_INVALID", "$0, at or after line 1", "json-sources: [PLANTED\n"),
                row("root is not a mapping", "JSON_SOURCE_CONFIG_INVALID", "$0", "- PLANTED\n"),
                row("subject-json-path missing", "JSON_SOURCE_SUBJECT_INVALID", "customers subject-json-path",
                        source("    subject-json-path: ref\n", "")),
                row("unknown classification", "JSON_SOURCE_FIELD_INVALID", "customers f",
                        field("f", "classifications: PLANTED")),
                row("unknown namespace", "JSON_SOURCE_FIELD_INVALID", "customers f",
                        field("f", "classifications: PII\n        namespace: PLANTED")),
                row("unknown action", "JSON_SOURCE_FIELD_INVALID", "customers f",
                        field("f", "classifications: PII\n        action: PLANTED")),
                row("tls key missing", "JSON_SOURCE_TLS_INVALID", "$0 tls.store-type",
                        TLS.replace("  store-type: PKCS12\n", "") + SOURCE),
                row("tls store path unparseable", "JSON_SOURCE_TLS_INVALID", "$0 tls.key-store",
                        replaced(TLS, "/nowhere/PLANTED-key.p12", "\"PLANTED\\0\"") + SOURCE),
                row("tls in two files", "JSON_SOURCE_TLS_INVALID", "$1 tls", TLS + SOURCE,
                        TLS + SOURCE.replace("customers:", "others:")),
                row("tls variable not set", "JSON_SOURCE_TLS_UNUSABLE", "$0 tls.key-store-password-env",
                        replaced(TLS, "key-store-password-env: PATH",
                                "key-store-password-env: PLANTED_NOT_SET_329") + SOURCE),
                row("tls store cannot be loaded", "JSON_SOURCE_TLS_UNUSABLE", "$0 tls.key-store", TLS + SOURCE));
    }

    /** Conditions found by the review of the first build. */
    static Stream<Row> review() {
        String location = "dataprism.json-sources.config-location=";
        return Stream.of(
                row("name with an underscore", "INVALID_SOURCE_NAME", "my_source", source("customers:", "my_source:")),
                row("name with an upper-case letter", "INVALID_SOURCE_NAME", "Customers",
                        source("customers:", "Customers:")),
                row("location port out of range", "JSON_SOURCE_FILE_UNREADABLE", "http://config.invalid:99999")
                        .with(location + "http://config.invalid:99999/PLANTED.yaml"),
                row("malformed subject-json-path", "JSON_PATH_MALFORMED", "customers subject-json-path",
                        source("subject-json-path: ref", "subject-json-path: \"$.PLANTED[\"")),
                row("trust store cannot be loaded", "JSON_SOURCE_TLS_UNUSABLE", "$0 tls.trust-store",
                        replaced(TLS, "/nowhere/PLANTED-key.p12", "@DIR@/key.p12") + SOURCE),
                row("long path keeps the file name", "JSON_SOURCE_CONFIG_INVALID", "$end1", SOURCE, "- PLANTED\n"),
                row("remote location in quotes", "JSON_SOURCE_FILE_UNREADABLE", "<location not shown>")
                        .with(location + "\"https://config.invalid/PLANTED\""));
    }

    @TempDir
    Path directory;

    @ParameterizedTest(name = "{0}")
    @MethodSource({"codes", "strictYaml", "keys", "raw", "review"})
    @DisplayName("startup fails with the core type, its code and where, no cause and no configured value")
    void startupRefuses(Row row) throws Exception {
        Path files = Files.createDirectory(directory.resolve("an-invented-directory-name-long-enough-to-force-the-cut-329"));
        emptyStore(files.resolve("key.p12"));
        List<String> locations = new ArrayList<>();
        List<String> properties = new ArrayList<>(row.properties());
        for (int i = 0; i < row.files().size(); i++) {
            Path file = files.resolve(i + ".yaml");
            Files.writeString(file, row.files().get(i).replace("@DIR@", files.toString()));
            locations.add(file.toUri().toString());
            properties.add("dataprism.json-sources.config-location[" + i + "]=" + locations.get(i));
        }
        String where = row.where();
        for (int i = 0; i < locations.size(); i++) {
            String whole = locations.get(i);
            where = where.replace("$end" + i, "..." + whole.substring(Math.max(0, whole.length() - 61)));
            where = where.replace("$" + i, ConfiguredJsonSourcesInitializer.describe(locations.get(i)));
        }
        assertRefused(properties, row.code(), where);
    }

    /** A PKCS12 store whose password is the value of PATH, which the {@code tls:} fixture names. */
    private static void emptyStore(Path file) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        try (OutputStream out = Files.newOutputStream(file)) {
            store.store(out, System.getenv("PATH").toCharArray());
        }
    }

    static Stream<String> namesOutsideTheGrammar() {
        return Stream.of("9customers", "a".repeat(65));
    }

    @ParameterizedTest
    @MethodSource("namesOutsideTheGrammar")
    @DisplayName("a source name outside the grammar is refused where the catalog is built")
    void nameOutsideTheGrammarIsRefused(String name) throws IOException {
        String file = written("name.yaml", source("customers:", name + ":"));
        assertRefused(List.of("dataprism.json-sources.config-location=" + file), "INVALID_SOURCE_NAME",
                name.substring(0, Math.min(name.length(), 64)));
    }

    @Test
    @DisplayName("JSON_PATH_NULL_KEY, which no YAML file can spell, is the same type")
    void nullKey() {
        assertThatThrownBy(() -> ConfiguredJsonPaths.parse("customers", null))
                .satisfies(e -> assertRefusal(e, "JSON_PATH_NULL_KEY", "customers fields"));
    }

    @Test
    @DisplayName("a file that cannot be read is refused without the credential in its location")
    void unreadableFile() {
        assertRefused(List.of("dataprism.json-sources.config-location=classpath:/missing-329.yaml?token=PLANTED"),
                "JSON_SOURCE_FILE_UNREADABLE", "classpath:/missing-329.yaml");
    }

    @Test
    @DisplayName("a direct caller of the public reader has no location, so where is empty")
    void publicReaderHasNoLocation() {
        assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(
                new ByteArrayInputStream("- PLANTED\n".getBytes(StandardCharsets.UTF_8))))
                .satisfies(e -> assertRefusal(e, "JSON_SOURCE_CONFIG_INVALID", ""));
        assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(new java.io.InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException(PLANTED);
            }
        })).isNotInstanceOf(UncheckedIOException.class)
                .satisfies(e -> assertRefusal(e, "JSON_SOURCE_FILE_UNREADABLE", ""));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "DUPLICATE_CONFIG_KEY|a: 1\\na: PLANTED\\n|key a",
            "UNSUPPORTED_CONFIG_YAML|a:\\n  b: *PLANTED\\n|key a.b",
            "UNKNOWN_CONFIG_KEY|a: PLANTED\\n|key a",
            "TRAILING_CONFIG_CONTENT|a: 1\\n---\\nPLANTED: 1\\n|''"})
    @DisplayName("a direct caller of the public reader is told the key alone")
    void publicReaderNamesTheKeyAlone(String code, String yaml, String where) {
        assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(
                new ByteArrayInputStream(yaml.replace("\\n", "\n").getBytes(StandardCharsets.UTF_8))))
                .satisfies(e -> assertRefusal(e, code, where));
    }

    // ---- task 330 ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "classpath:https://h.invalid/PLANTED|<location not shown>",
            "file:https://h.invalid/PLANTED|<location not shown>",
            "file://h.invalid/PLANTED|<location not shown>",
            "//h.invalid/PLANTED|<location not shown>",
            "\\\\h.invalid\\PLANTED|<location not shown>",
            "file:////h.invalid/PLANTED|<location not shown>",
            "file:\\\\h.invalid\\PLANTED|<location not shown>",
            "file:/\\h.invalid/PLANTED|<location not shown>",
            "/\\h.invalid/PLANTED|<location not shown>",
            "file:///etc/x.yaml|file:///etc/x.yaml",
            "file:https:\\\\h.invalid\\PLANTED|<location not shown>",
            "FILE://h.invalid/PLANTED|<location not shown>",
            "file://?PLANTED|file://",
            "file://#PLANTED|file://",
            "profile://h.invalid/PLANTED|profile://h.invalid"})
    void describeHidesARemoteForm(String location, String shown) {
        assertThat(ConfiguredJsonSourcesInitializer.describe(location)).isEqualTo(shown);
    }

    @Test
    @DisplayName("a store type this runtime does not know is what where names")
    void unknownStoreType() throws Exception {
        emptyStore(directory.resolve("key.p12"));
        emptyStore(directory.resolve("trust.p12"));
        String file = written("tls.yaml", TLS.replace("/nowhere/PLANTED-key.p12", directory + "/key.p12")
                .replace("/nowhere/PLANTED-trust.p12", directory + "/trust.p12")
                .replace("PKCS12", "BOGUS") + SOURCE);
        StartupRefusalException refusal = refusal(List.of("dataprism.json-sources.config-location=" + file));
        assertThat(refusal.code()).isEqualTo("JSON_SOURCE_TLS_UNUSABLE");
        assertThat(refusal.where()).endsWith(" tls.store-type");
        assertThat(refusal.getMessage()).isEqualTo("JSON_SOURCE_TLS_UNUSABLE: mTLS material could not be loaded"
                + " from the configured key store and trust store");
    }

    @Test
    @DisplayName("the refusal of an unusable name says how a name starts")
    void unusableNameSaysHowANameStarts() throws IOException {
        String file = written("name.yaml", source("customers:", "-a:"));
        StartupRefusalException refusal = refusal(List.of("dataprism.json-sources.config-location=" + file));
        assertThat(refusal.code()).isEqualTo("INVALID_SOURCE_NAME");
        assertThat(refusal.getMessage()).contains("starting with a letter");
    }

    @Test
    @DisplayName("a YAML syntax error gives its line and nothing the file holds")
    void syntaxErrorGivesTheLine() throws IOException {
        String good = written("good.yaml", SOURCE);
        String bad = written("bad.yaml", "json-sources:\n  others:\n    PLANTED: PLANTED: PLANTED\n");
        StartupRefusalException refusal = refusal(List.of(
                "dataprism.json-sources.config-location[0]=" + good,
                "dataprism.json-sources.config-location[1]=" + bad));
        assertThat(refusal.code()).isEqualTo("JSON_SOURCE_CONFIG_INVALID");
        assertThat(refusal.where()).isEqualTo(ConfiguredJsonSourcesInitializer.describe(bad) + ", at or after line 3");
        assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(
                new ByteArrayInputStream("a: b: c".getBytes(StandardCharsets.UTF_8)), false))
                .isInstanceOfSatisfying(StartupRefusalException.class,
                        noLocation -> assertThat(noLocation.where()).isEmpty());
        assertThat(refusal.getMessage()).contains("at or after line 3");
    }

    @Test
    @DisplayName("a YAML file whose root is not a mapping is refused with no line")
    void rootThatIsNotAMappingGivesNoLine() throws IOException {
        String file = written("list.yaml", "- PLANTED\n");
        StartupRefusalException refusal = refusal(List.of("dataprism.json-sources.config-location=" + file));
        assertThat(refusal.getMessage()).endsWith("could not be read as a YAML mapping");
    }

    @Test
    @DisplayName("a YAML file whose parser failure has no location is refused with no line")
    void parserFailureWithNoLocationGivesNoLine() throws IOException {
        String file = written("number.yaml", "a: " + "9".repeat(1001) + "\n");
        StartupRefusalException refusal = refusal(List.of("dataprism.json-sources.config-location=" + file));
        assertThat(refusal.code()).isEqualTo("JSON_SOURCE_CONFIG_INVALID");
        assertThat(refusal.where()).isEqualTo(ConfiguredJsonSourcesInitializer.describe(file));
        assertThat(refusal.getMessage()).endsWith("could not be read as a YAML mapping");
    }

    @ParameterizedTest
    @CsvSource({"missing,the file cannot be read", "wrong-password,the password or store-type is wrong or the store is damaged"})
    @DisplayName("a key store that cannot be loaded says why, naming no path and no other store")
    void keyStoreReason(String kind, String reason) throws Exception {
        Path keyStore = directory.resolve("PLANTED-key.p12");
        if (kind.equals("wrong-password")) {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            try (OutputStream out = Files.newOutputStream(keyStore)) {
                store.store(out, "invented-other-password".toCharArray());
            }
        }
        String file = written("tls.yaml", TLS.replace("/nowhere/PLANTED-key.p12", keyStore.toString()) + SOURCE);
        StartupRefusalException refusal = refusal(List.of("dataprism.json-sources.config-location=" + file));
        assertThat(refusal.where()).endsWith(" tls.key-store");
        assertThat(refusal.getMessage())
                .isEqualTo("JSON_SOURCE_TLS_UNUSABLE: tls.key-store could not be loaded: " + reason);
    }

    @Test
    @DisplayName("a trust store that cannot be read is the store the refusal names")
    void missingTrustStoreReason() throws Exception {
        Path keyStore = directory.resolve("key.p12");
        emptyStore(keyStore);
        String file = written("tls.yaml", TLS.replace("/nowhere/PLANTED-key.p12", keyStore.toString()) + SOURCE);
        StartupRefusalException refusal = refusal(List.of("dataprism.json-sources.config-location=" + file));
        assertThat(refusal.where()).endsWith(" tls.trust-store");
        assertThat(refusal.getMessage())
                .isEqualTo("JSON_SOURCE_TLS_UNUSABLE: tls.trust-store could not be loaded: the file cannot be read");
    }

    @Test
    @DisplayName("a trust store opened with the wrong password is the store the refusal names")
    void wrongPasswordTrustStoreReason() throws Exception {
        Path keyStore = directory.resolve("key.p12");
        emptyStore(keyStore);
        Path trustStore = directory.resolve("PLANTED-trust.p12");
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        try (OutputStream out = Files.newOutputStream(trustStore)) {
            store.store(out, "invented-other-password".toCharArray());
        }
        String file = written("tls.yaml", TLS.replace("/nowhere/PLANTED-key.p12", keyStore.toString())
                .replace("/nowhere/PLANTED-trust.p12", trustStore.toString()) + SOURCE);
        StartupRefusalException refusal = refusal(List.of("dataprism.json-sources.config-location=" + file));
        assertThat(refusal.where()).endsWith(" tls.trust-store");
        assertThat(refusal.getMessage()).isEqualTo("JSON_SOURCE_TLS_UNUSABLE: tls.trust-store could not be loaded:"
                + " the password or store-type is wrong or the store is damaged");
    }

    // ---- task 334 ----

    private static final String BASE = "base-url: https://api.example.invalid/PLANTED";

    private static String withPath(String base, String path) {
        return replaced(source(BASE, "base-url: " + base), "path: /c/{subject}",
                "path: '" + path.replace("'", "''") + "'");
    }

    static Stream<Row> pathsOutsideBaseUrl() {
        String bare = "https://api.example.invalid";
        String named = "https://api.example.invalid/PLANTED";
        return Stream.of(
                outside(bare, "http://other.example.invalid/PLANTED/{subject}"),
                outside(bare, "HTTPS://other.example.invalid/PLANTED/{subject}"),
                outside(bare, "https://{subject}/PLANTED"),
                outside(bare, "http:/PLANTED/{subject}"),
                outside(bare, "loans:PLANTED/{subject}"),
                outside(bare, "http://api.example.invalid/PLANTED/{subject}"),
                outside(named, "https://api.example.invalid/other-PLANTED/{subject}"),
                outside(named, "//other.example.invalid/PLANTED/{subject}"),
                outside(named, "//user:PLANTED{subject}@"),
                outside(named, "/PLANTED#{subject}"),
                outside(named, "/PLANTED/{region}/{subject}"),
                outside(named, "/PLANTED/{{subject}}"),
                outside(named, "/PLANTED?where={\"id\":\"{subject}\"}"),
                outside(named, "PLANTED/{subject}"));
    }

    private static Row outside(String base, String path) {
        return row(path, "JSON_SOURCE_PATH_INVALID", "customers path", withPath(base, path));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pathsOutsideBaseUrl")
    @DisplayName("a path that is not a path under base-url refuses startup")
    void pathOutsideBaseUrlRefuses(Row row) throws Exception {
        startupRefuses(row);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "https://api.example.invalid/v1|/customers?id={subject}",
            "https://api.example.invalid/v1|/customers/{subject}#part",
            "https://api.example.invalid/v1|/Customers('{subject}')",
            "https://api.example.invalid/v1|/a:b/{subject}",
            "https://api.example.invalid/v1|/search?opts={}&id={subject}",
            "https://api.example.invalid/v1|/customers/{subject}?back=https://x.example.invalid/",
            "https://api.example.invalid/v1|?id={subject}",
            "https://api.example.invalid|customers/{subject}",
            "https://api.example.invalid/v1/|customers/{subject}",
            "https://api.example.invalid/v1|/x/5%/{subject}",
            "https://api.example.invalid/v1|/../{subject}",
            "https://api.example.invalid/v1|/x/%2e%2e/{subject}"})
    @DisplayName("a path under base-url starts")
    void pathUnderBaseUrlStarts(String base, String path) throws IOException {
        String file = written("path.yaml", withPath(base, path));
        runner().withPropertyValues("dataprism.json-sources.config-location=" + file)
                .run(context -> assertThat(context).hasNotFailed());
    }

    private String written(String name, String yaml) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, yaml);
        return file.toUri().toString();
    }

    /** The refusal that startup raises, checked for the type, no cause and no planted text. */
    private static StartupRefusalException refusal(List<String> properties) {
        StartupRefusalException[] found = new StartupRefusalException[1];
        runner().withPropertyValues(properties.toArray(String[]::new)).run(context -> {
            assertThat(context).hasFailed();
            Throwable t = context.getStartupFailure();
            while (!(t instanceof StartupRefusalException) && t.getCause() != null) {
                t = t.getCause();
            }
            assertThat(t).isExactlyInstanceOf(StartupRefusalException.class).hasNoCause();
            assertThat(t.getMessage()).doesNotContain(PLANTED);
            found[0] = (StartupRefusalException) t;
        });
        return found[0];
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfiguredJsonSourcesInitializer())
                .withUserConfiguration(ConfiguredJsonSourcesAutoConfigurationTest.RequiredCollaborators.class)
                .withConfiguration(AutoConfigurations.of(ConfiguredJsonSourcesAutoConfiguration.class));
    }

    private static void assertRefused(List<String> properties, String code, String where) {
        runner()
                .withPropertyValues(properties.toArray(String[]::new))
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable failure = context.getStartupFailure();
                    for (Throwable t = failure; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain(PLANTED);
                    }
                    Function<Throwable, Throwable> root = t -> {
                        while (!(t instanceof StartupRefusalException) && t.getCause() != null) {
                            t = t.getCause();
                        }
                        return t;
                    };
                    assertRefusal(root.apply(failure), code, where);
                });
    }

    private static void assertRefusal(Throwable thrown, String code, String where) {
        assertThat(thrown).isExactlyInstanceOf(StartupRefusalException.class)
                .hasNoCause()
                .hasMessageStartingWith(code + ": ");
        assertThat(thrown.getMessage()).doesNotContain(PLANTED);
        StartupRefusalException refusal = (StartupRefusalException) thrown;
        assertThat(refusal.code()).isEqualTo(code);
        assertThat(refusal.where()).isEqualTo(where).doesNotContain(PLANTED);
    }
}
