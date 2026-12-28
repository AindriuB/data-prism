package io.github.aindriub.dataprism.validation;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RawValueLeakValidatorTest {

    /** This validator compares against source values, so the emitted allowlist is never its input. */
    private static final Set<String> NONE = Set.of();

    private final RawValueLeakValidator validator = new RawValueLeakValidator();
    private final ObjectMapper mapper = JsonMapper.builder().build();

    private final PrivacyContext context = new PrivacyContext("CASE-1", PrivacyScopeType.CASE,
            "DEFAULT", "test", Instant.parse("2030-01-01T00:00:00Z"),
            PseudonymisationVersion.HMAC_SHA256_V1);

    @Test
    @DisplayName("a scrubbed response passes")
    void passesScrubbedResponse() {
        ObjectNode response = mapper.createObjectNode();
        response.put("fullName", "Morgan Rossi (6H10)");
        response.put("state", "ACTIVE");

        assertThat(validator.validate(response, Set.of("Patrick Murphy"), NONE, context).valid()).isTrue();
    }

    @Test
    @DisplayName("a raw source value anywhere in the tree fails the response")
    void failsOnRawValue() {
        ObjectNode response = mapper.createObjectNode();
        response.putObject("nested").putArray("aliases").add("Patrick Murphy");

        ValidationResult result = validator.validate(response, Set.of("Patrick Murphy"), NONE, context);

        assertThat(result.valid()).isFalse();
        assertThat(result.violations()).singleElement()
                .satisfies(v -> {
                    assertThat(v.code()).isEqualTo("RAW_SOURCE_VALUE");
                    assertThat(v.path()).isEqualTo("$.nested.aliases[0]");
                });
    }

    @Test
    @DisplayName("a violation never records the value that triggered it")
    void violationCarriesNoValue() {
        ObjectNode response = mapper.createObjectNode();
        response.put("leaked", "patrick@example.invalid");

        ValidationResult result = validator.validate(
                response, Set.of("patrick@example.invalid"), NONE, context);

        // The violation is written to logs and audit. Putting the detected value
        // in it would leak exactly what the check just caught.
        assertThat(result.violations()).allSatisfy(v ->
                assertThat(v.toString()).doesNotContain("patrick@example.invalid"));
    }

    @Test
    @DisplayName("a leak spelled in another Unicode form is still caught")
    void catchesNormalisationVariants() {
        // The source stored the decomposed form; the response carries the
        // precomposed one. Byte equality would pass this and report the check as
        // successful, which is the worst outcome available to a last line of
        // defence.
        ObjectNode response = mapper.createObjectNode();
        response.put("name", "Seán Ó Súilleabháin");

        ValidationResult result = validator.validate(
                response, Set.of("Seán Ó Súilleabháin"), NONE, context);

        assertThat(result.valid()).isFalse();
        assertThat(result.violations()).singleElement()
                .satisfies(v -> assertThat(v.code()).isEqualTo("RAW_SOURCE_VALUE"));
    }

    @Test
    @DisplayName("a leak hidden behind invisible marks is still caught")
    void catchesInvisibleCharacterVariants() {
        ObjectNode response = mapper.createObjectNode();
        response.put("name", "‎عبدالله‏");

        assertThat(validator.validate(response,
                Set.of("عبدالله"), NONE, context).valid()).isFalse();
    }

    @Test
    @DisplayName("normalisation does not make the validator over-eager")
    void doesNotOverMatch() {
        ObjectNode response = mapper.createObjectNode();
        response.put("name", "Sean Murphy");

        // "Sean" is not "Seán". Folding accents away would merge genuinely
        // different names and start refusing responses that are perfectly safe.
        assertThat(validator.validate(response, Set.of("Seán Murphy"), NONE, context).valid()).isTrue();
    }

    @Test
    @DisplayName("an empty prohibited set does not make the validator vacuous by accident")
    void emptyProhibitedPasses() {
        ObjectNode response = mapper.createObjectNode();
        response.put("anything", "at all");

        // Recorded deliberately: with nothing prohibited there is nothing to
        // find, so a caller passing an empty set gets no protection from this
        // validator. That is why the orchestrator derives the set from the
        // source rather than accepting one.
        assertThat(validator.validate(response, Set.of(), NONE, context).valid()).isTrue();
    }

    @Test
    @DisplayName("an exact number is held by its own text")
    void anExactNumberIsMatchedByItsOwnText() {
        assertRefusedAtAmount("12345678901234567.89", "12345678901234567.89");
    }

    @Test
    @DisplayName("an exact number is also held by the text a double gives it")
    void anExactNumberIsMatchedByTheTextADoubleGivesIt() {
        assertRefusedAtAmount("12345678901234567.89", "1.2345678901234568E16");
    }

    @Test
    @DisplayName("an exact zero is also held as the negative zero it may have been")
    void anExactZeroIsMatchedByNegativeZero() {
        assertRefusedAtAmount("0", "-0.0");
    }

    @Test
    @DisplayName("an exact number too large for a double is not held as Infinity")
    void anExactNumberIsNeverMatchedByInfinity() {
        ObjectNode response = mapper.createObjectNode();
        response.put("amount", new BigDecimal("1E400"));
        response.put("debt", new BigDecimal("-1E400"));

        assertThat(validator.validate(response, Set.of("Infinity", "-Infinity"), NONE, context).valid()).isTrue();
    }

    @Test
    @DisplayName("a decimal is held by the value of a prohibited text written as a decimal number")
    void aDecimalIsMatchedByValueByAProhibitedDecimalText() {
        assertRefusedAtAmount("10000000", "10000000.0");
        assertRefusedAtAmount("1200", "1200.00");
        assertRefusedAtAmount("1200.0", "1.2E+3");
        assertRefusedAtAmount("1E1000000000", "10E999999999");
    }

    @Test
    @DisplayName("an integer, and a text that is not a decimal number, are not compared by value")
    void onlyDecimalsAndDecimalTextsAreComparedByValue() {
        ObjectNode response = mapper.createObjectNode();
        response.put("count", 1);
        response.put("amount", new BigDecimal("1200"));

        // Too long to be read as a number, an exponent too large to hold, and texts in another notation.
        Set<String> prohibited = Set.of("1.0", "1200d", "+1200.0", "0x4B0",
                "1200." + "0".repeat(2_000), "1.0E99999999999");

        assertThat(validator.validate(response, prohibited, NONE, context).violations()).isEmpty();
    }

    private void assertRefusedAtAmount(String sent, String prohibited) {
        ObjectNode response = mapper.createObjectNode();
        response.put("amount", new BigDecimal(sent));

        assertThat(validator.validate(response, Set.of(prohibited), NONE, context).violations())
                .singleElement()
                .satisfies(v -> assertThat(v.path()).isEqualTo("$.amount"));
    }
}
