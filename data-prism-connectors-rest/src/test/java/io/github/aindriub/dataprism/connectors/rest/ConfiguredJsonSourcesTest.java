package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The schema/contract test for configuration-driven JSON REST sources: a
 * startup-time check, with a stable, named failure for every way this
 * configuration can be invalid or incomplete. See docs/pack.md's fail-closed
 * requirement and CLAUDE.md rule 6.
 */
class ConfiguredJsonSourcesTest {

    private static final String VALID = """
            json-sources:
              customer-api:
                base-url: https://customer.example
                path: /v1/customers/{subject}
                timeout: PT2S
                model-version: customer-v1
                subject-json-path: customerId
                fields:
                  customerId:
                    identifier: true
                  customerName:
                    classifications: [PII]
                    namespace: PERSON_NAME
                    action: SYNTHESIZE
                  email:
                    classifications: [CONTACT]
                    namespace: EMAIL
                    action: REDACT
                  status:
                    nonSensitive: "enumerated lifecycle state"
            """;

    private static InputStream stream(String yaml) {
        return new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8));
    }

    private static ConfiguredJsonSourcesConfig load(String yaml) {
        return ConfiguredJsonSources.fromYaml(stream(yaml));
    }

    @Test
    @DisplayName("a fully specified source parses into a complete catalogue")
    void parsesAValidSource() {
        ConfiguredJsonSourcesConfig config = load(VALID);

        ConfiguredJsonSource source = config.sources().get("customer-api");
        assertThat(source).isNotNull();
        assertThat(source.modelVersion()).isEqualTo("customer-v1");
        assertThat(source.subjectField()).isEqualTo("customerId");
        assertThat(source.fields()).containsOnlyKeys("customerId", "customerName", "email", "status");

        FieldMetadata id = source.fields().get("customerId");
        assertThat(id.internalIdentifier()).isTrue();

        FieldMetadata name = source.fields().get("customerName");
        assertThat(name.classifications()).containsExactly(DataClassification.PII);
        assertThat(name.namespace()).isEqualTo(PrivacyNamespace.PERSON_NAME);
        assertThat(name.suggestedAction()).isEqualTo(PrivacyAction.SYNTHESIZE);

        FieldMetadata status = source.fields().get("status");
        assertThat(status.sensitive()).isFalse();
        assertThat(status.nonSensitiveReason()).isEqualTo("enumerated lifecycle state");
        assertThat(status.declared()).isTrue();
    }

    @Test
    @DisplayName("no json-sources section is a stable, named refusal")
    void noSectionRefuses() {
        assertThatThrownBy(() -> load("json-sources: {}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("json-sources");
    }

    @Test
    @DisplayName("an unknown top-level key on a source refuses rather than being ignored")
    void unknownSourceKeyRefuses() {
        String yaml = VALID.replace("timeout: PT2S", "timeout: PT2S\n    extra: true");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown key");
    }

    @Test
    @DisplayName("a missing timeout refuses; this mode never defaults one")
    void missingTimeoutRefuses() {
        String yaml = VALID.replace("    timeout: PT2S\n", "");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout");
    }

    @Test
    @DisplayName("a missing model-version refuses")
    void missingModelVersionRefuses() {
        String yaml = VALID.replace("    model-version: customer-v1\n", "");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("model-version");
    }

    @Test
    @DisplayName("a missing fields catalogue refuses")
    void missingFieldsRefuses() {
        String yaml = """
                json-sources:
                  customer-api:
                    base-url: https://customer.example
                    path: /v1/customers/{subject}
                    timeout: PT2S
                    model-version: customer-v1
                    subject-json-path: customerId
                """;
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fields catalogue");
    }

    @Test
    @DisplayName("a subject-json-path outside the bounded grammar refuses")
    void subjectJsonPathMustBeABareFieldName() {
        for (String hostile : new String[] {
                "customerId.nested", "customer/id", "http://evil.example",
                "customerId?x=1", "customerId#frag", "../customerId", ""}) {
            String yaml = VALID.replace("subject-json-path: customerId", "subject-json-path: \"" + hostile + "\"");
            assertThatThrownBy(() -> load(yaml))
                    .as("hostile subject-json-path %s", hostile)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("a subject-json-path naming a field the catalogue never declares refuses")
    void subjectJsonPathMustNameACataloguedField() {
        String yaml = VALID.replace("subject-json-path: customerId", "subject-json-path: nonExistentField");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must name a field");
    }

    @Test
    @DisplayName("a subject-json-path naming a classified, non-identifier field refuses")
    void subjectJsonPathCannotNameAClassifiedField() {
        String yaml = VALID.replace("subject-json-path: customerId", "subject-json-path: customerName");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("identifier: true");
    }

    @Test
    @DisplayName("a field stating both classifications and nonSensitive refuses")
    void fieldCannotBeBothSensitiveAndNonSensitive() {
        String yaml = VALID.replace(
                "      status:\n        nonSensitive: \"enumerated lifecycle state\"\n",
                "      status:\n        nonSensitive: \"enumerated lifecycle state\"\n"
                        + "        classifications: [PII]\n");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly one of");
    }

    @Test
    @DisplayName("a field with no classification, reason or identifier marker refuses")
    void fieldMustStateSomething() {
        String yaml = VALID.replace(
                "      status:\n        nonSensitive: \"enumerated lifecycle state\"\n",
                "      status: {}\n");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly one of");
    }

    @Test
    @DisplayName("an unknown classification enum value refuses, without repeating it")
    void unknownClassificationRefuses() {
        String yaml = VALID.replace("classifications: [PII]", "classifications: [NOT_A_REAL_CLASSIFICATION]");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown DataClassification")
                .hasMessageNotContaining("NOT_A_REAL_CLASSIFICATION");
    }

    @Test
    @DisplayName("an unknown namespace enum value refuses")
    void unknownNamespaceRefuses() {
        String yaml = VALID.replace("namespace: PERSON_NAME", "namespace: NOT_A_REAL_NAMESPACE");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown PrivacyNamespace")
                .hasMessageNotContaining("NOT_A_REAL_NAMESPACE");
    }

    @Test
    @DisplayName("a field key that is neither a bare name nor a restricted path refuses with a path code")
    void fieldKeyMustBeANameOrAPath() {
        String yaml = VALID.replace("customerName:", "customer.name:");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_MALFORMED: json source customer-api field key 'customer.name'");
    }

    @Test
    @DisplayName("a plaintext http base URL refuses by default, the same gate a Java-first "
            + "source's dataprism.sources.<name>.base-url must clear")
    void httpBaseUrlRefusedByDefault() {
        String yaml = VALID.replace("https://customer.example", "http://customer.example");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https");
    }

    @Test
    @DisplayName("a base-url carrying user-info, a query string or a fragment refuses, "
            + "matching DataPrismProperties.trustedUri's clauses beyond the scheme check")
    void baseUrlCannotCarryUserInfoQueryOrFragment() {
        for (String hostile : new String[] {
                "https://ops@customer.example",
                "https://customer.example?k=v",
                "https://customer.example#frag"}) {
            String yaml = VALID.replace("https://customer.example", hostile);
            assertThatThrownBy(() -> load(yaml))
                    .as("hostile base-url %s", hostile)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("user-info, a query string or a fragment");
        }
    }

    @Test
    @DisplayName("a loopback http base URL is refused unless fixture-development says otherwise")
    void httpAllowedForLoopbackOnlyWhenFixtureDevelopment() {
        String yaml = VALID.replace("https://customer.example", "http://127.0.0.1:1");

        assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(stream(yaml), false))
                .as("fixture-development not set")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https");
        assertThatThrownBy(() -> load(yaml))
                .as("the single-argument overload defaults to false, the same as production")
                .isInstanceOf(IllegalArgumentException.class);

        ConfiguredJsonSourcesConfig config = ConfiguredJsonSources.fromYaml(stream(yaml), true);
        assertThat(config.sources().get("customer-api").transport().baseUrl().toString())
                .isEqualTo("http://127.0.0.1:1");
    }

    @Test
    @DisplayName("fixture-development does not widen the exception past a loopback host")
    void nonLoopbackHttpRefusedEvenWithFixtureDevelopment() {
        String yaml = VALID.replace("https://customer.example", "http://customer.example");
        assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(stream(yaml), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https");
    }

    @Test
    @DisplayName("a tls: block closes the loopback exception even under fixture-development")
    void tlsBlockClosesTheLoopbackException() throws Exception {
        java.nio.file.Path store = java.nio.file.Files.createTempFile("dp-json-source-tls", ".p12");
        String yaml = VALID.replace("https://customer.example", "http://127.0.0.1:1") + """
                tls:
                  key-store: %s
                  key-store-password-env: DATA_PRISM_TEST_TLS_PASSWORD
                  trust-store: %s
                  trust-store-password-env: DATA_PRISM_TEST_TLS_PASSWORD
                  store-type: PKCS12
                """.formatted(store, store);
        assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(stream(yaml), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https");
    }

    @Test
    @DisplayName("duplicate identifier markers in one catalogue refuse")
    void duplicateIdentifiersRefuse() {
        String yaml = """
                json-sources:
                  customer-api:
                    base-url: https://customer.example
                    path: /v1/customers/{subject}
                    timeout: PT2S
                    model-version: customer-v1
                    subject-json-path: customerId
                    fields:
                      customerId:
                        identifier: true
                      email:
                        identifier: true
                """;
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly one is required");
    }

    // --- the retired nesting grammar ----------------------------------------

    @Test
    @DisplayName("a catalogue using nested-catalogues, in any shape, refuses with the retirement code naming the source")
    void nestedCataloguesAreRetired() {
        for (String value : new String[] {"", " x", " [a]", "\n      address:\n        line1:\n          nonSensitive: \"x\""}) {
            assertThatThrownBy(() -> load(VALID.replace("    fields:", "    nested-catalogues:" + value + "\n    fields:")))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("JSON_SOURCE_NESTED_CATALOGUE_RETIRED: json source customer-api ");
        }
    }

    @Test
    @DisplayName("a field using nested: refuses with the retirement code naming the source and the field")
    void nestedFieldIsRetired() {
        assertThatThrownBy(() -> load(VALID.replace("nonSensitive: \"enumerated lifecycle state\"", "nested: address")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_SOURCE_NESTED_CATALOGUE_RETIRED: json source customer-api field status ");
    }

    @Test
    @DisplayName("the source name in a retirement refusal is cut to 64 characters, control characters replaced")
    void retirementMessageTruncatesName() {
        assertThatThrownBy(() -> load(VALID.replace("customer-api:", "\"" + "n".repeat(100) + "\\nx\":")
                .replace("    fields:", "    nested-catalogues:\n    fields:")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_SOURCE_NESTED_CATALOGUE_RETIRED: json source " + "n".repeat(64) + " declares")
                .hasMessageNotContaining("n".repeat(65));
    }

    private static void assertRefused(String yaml, String prefix) {
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith(prefix);
    }

    @Test
    @DisplayName("an unknown key on a source is refused with UNKNOWN_CONFIG_KEY, naming the key")
    void unknownSourceKeyCode() {
        assertRefused(VALID.replace("timeout: PT2S", "timeout: PT2S\n    extra: true"),
                "UNKNOWN_CONFIG_KEY: json source customer-api has an unknown key 'extra'");
    }

    @Test
    @DisplayName("an unknown key on a field is refused with UNKNOWN_CONFIG_KEY, naming the key")
    void unknownFieldKeyCode() {
        assertRefused(VALID.replace("nonSensitive: \"enumerated lifecycle state\"",
                        "nonSensitive: \"enumerated lifecycle state\"\n        extra: true"),
                "UNKNOWN_CONFIG_KEY: json source customer-api field status has an unknown key 'extra'");
    }

    @Test
    @DisplayName("an unknown top-level key is refused with UNKNOWN_CONFIG_KEY")
    void unknownTopLevelKey() {
        assertRefused("extra: 1\n" + VALID,
                "UNKNOWN_CONFIG_KEY: configured JSON source configuration has an unknown key 'extra'");
    }

    @Test
    @DisplayName("an unknown key in tls is refused with UNKNOWN_CONFIG_KEY")
    void unknownTlsKey() {
        assertRefused(VALID + "tls:\n  key-store: ks.p12\n  key-store-password-env: PATH\n  trust-store: ts.p12\n"
                        + "  trust-store-password-env: PATH\n  store-type: PKCS12\n  surprise: 1\n",
                "UNKNOWN_CONFIG_KEY: tls configuration has an unknown key 'surprise'");
    }

    @Test
    @DisplayName("a unknown key longer than 64 characters is named cut to 64")
    void longUnknownKeyIsTruncated() {
        assertThatThrownBy(() -> load(VALID.replace("timeout: PT2S", "timeout: PT2S\n    " + "k".repeat(100) + ": 1")))
                .hasMessageContaining("'" + "k".repeat(64) + "'")
                .hasMessageNotContaining("k".repeat(65));
    }

    @Test
    @DisplayName("a duplicate top-level key is refused with DUPLICATE_CONFIG_KEY")
    void duplicateTopLevelKey() {
        assertRefused(VALID + VALID,
                "DUPLICATE_CONFIG_KEY: configured JSON source configuration has a duplicate key 'json-sources'");
    }

    @Test
    @DisplayName("a duplicate key in a source is refused with DUPLICATE_CONFIG_KEY, naming the path")
    void duplicateKeyInSource() {
        assertRefused(VALID.replace("timeout: PT2S", "timeout: PT2S\n    timeout: PT9S"),
                "DUPLICATE_CONFIG_KEY: configured JSON source configuration has a duplicate key 'timeout'"
                        + " in json-sources.customer-api");
    }

    @Test
    @DisplayName("a duplicate field name is refused with DUPLICATE_CONFIG_KEY")
    void duplicateFieldName() {
        assertRefused(VALID + "      email:\n        nonSensitive: \"again\"\n",
                "DUPLICATE_CONFIG_KEY: configured JSON source configuration has a duplicate key 'email'"
                        + " in json-sources.customer-api.fields");
    }

    @Test
    @DisplayName("a second YAML document is refused with TRAILING_CONFIG_CONTENT")
    void secondDocument() {
        assertRefused(VALID + "---\n" + VALID, "TRAILING_CONFIG_CONTENT: configured JSON source configuration ");
    }

    @Test
    @DisplayName("identifier accepts true and refuses yes, on and True with INVALID_CONFIG_BOOLEAN")
    void identifierBoolean() {
        for (String spelling : new String[] {"yes", "on", "True", "1"}) {
            assertRefused(VALID.replace("identifier: true", "identifier: " + spelling),
                    "INVALID_CONFIG_BOOLEAN: json source customer-api field customerId.identifier "
                            + "must be exactly true or false");
        }
    }

    @Test
    @DisplayName("a nonSensitive reason, timeout or model-version written as a non-string is refused with NON_STRING_CONFIG_SCALAR")
    void stringFieldsMustBeStrings() {
        assertRefused(VALID.replace("nonSensitive: \"enumerated lifecycle state\"", "nonSensitive: 12345"),
                "NON_STRING_CONFIG_SCALAR: json source customer-api field status nonSensitive must be a quoted string");
        assertRefused(VALID.replace("timeout: PT2S", "timeout: 2"),
                "NON_STRING_CONFIG_SCALAR: json source customer-api timeout must be a quoted string");
        assertRefused(VALID.replace("model-version: customer-v1", "model-version: 1.0"),
                "NON_STRING_CONFIG_SCALAR: json source customer-api model-version must be a quoted string");
    }

    @Test
    @DisplayName("a base-url with user-info is refused without repeating the URL or its credentials")
    void userInfoBaseUrlDoesNotEchoCredentials() {
        assertThatThrownBy(() -> load(VALID.replace("https://customer.example", "https://svc:s3cr3t@customer.example")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("JSON_SOURCE_BASE_URL_INVALID: json source customer-api base-url must not carry user-info, a query string or a fragment")
                .hasNoCause();
    }

    @Test
    @DisplayName("an unparseable base-url is refused without repeating it")
    void unparseableBaseUrlDoesNotEchoCredentials() {
        assertThatThrownBy(() -> load(VALID.replace("https://customer.example", "\"https://svc:s3cr3t@cust omer\"")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("JSON_SOURCE_BASE_URL_INVALID: json source customer-api has an unparseable base-url")
                .hasNoCause();
    }

    @Test
    @DisplayName("an empty tls value is refused with INVALID_CONFIG_SHAPE rather than meaning no tls")
    void emptyTls() {
        assertRefused(VALID + "tls:\n", "INVALID_CONFIG_SHAPE: tls configuration tls must be a mapping");
    }

    @Test
    @DisplayName("a null-like nonSensitive reason is refused with NULL_LIKE_CONFIG_SCALAR")
    void nullLikeReason() {
        assertRefused(VALID.replace("nonSensitive: \"enumerated lifecycle state\"", "nonSensitive: Null"),
                "NULL_LIKE_CONFIG_SCALAR: json source customer-api field status nonSensitive ");
    }

    @Test
    @DisplayName("an alias is refused with UNSUPPORTED_CONFIG_YAML")
    void aliasRefused() {
        assertRefused(VALID.replace("classifications: [CONTACT]", "classifications: &c [CONTACT]")
                .replace("classifications: [PII]", "classifications: *c"), "UNSUPPORTED_CONFIG_YAML: ");
    }

    @Test
    @DisplayName("a source name is cut to 64 characters, with control characters replaced, in a refusal message")
    void sourceNameIsTruncatedInMessages() {
        String longName = "n".repeat(100);
        assertThatThrownBy(() -> load(VALID.replace("customer-api:", "\"" + longName + "\\nx\":")
                .replace("    timeout: PT2S\n", "")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_SOURCE_TIMEOUT_INVALID: json source " + "n".repeat(64) + " has no timeout")
                .hasMessageNotContaining("n".repeat(65));
        assertThatThrownBy(() -> load(VALID.replace("customer-api:", "\"a\\nb\":").replace("    timeout: PT2S\n", "")))
                .hasMessageStartingWith("JSON_SOURCE_TIMEOUT_INVALID: json source a?b has no timeout");
    }

    @Test
    @DisplayName("an anchor on a scalar value is refused with UNSUPPORTED_CONFIG_YAML, naming the file and the key")
    void scalarAnchorRefused() {
        String yaml = VALID.replace("model-version: customer-v1", "model-version: &v customer-v1");

        assertThatThrownBy(() -> ConfiguredJsonSources.read(stream(yaml), false, null, "sources.yaml"))
                .isInstanceOfSatisfying(StartupRefusalException.class, refusal -> {
                    assertThat(refusal.code()).isEqualTo("UNSUPPORTED_CONFIG_YAML");
                    assertThat(refusal.where())
                            .isEqualTo("sources.yaml, key json-sources.customer-api.model-version");
                })
                .hasNoCause();
    }

    @Test
    @DisplayName("a malformed byte after many valid lines still gives the line in where")
    void malformedByteKeepsTheLine() {
        byte[] yaml = (VALID + "# filler\n".repeat(200) + "# caf\u00E9 noir\n")
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);

        assertThatThrownBy(() -> ConfiguredJsonSources.read(new java.io.ByteArrayInputStream(yaml), false, null,
                "sources.yaml"))
                .isInstanceOfSatisfying(StartupRefusalException.class, refusal -> assertThat(refusal.where())
                        .matches("sources\\.yaml, at or after line \\d+"));
    }
}
