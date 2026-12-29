package io.github.aindriub.dataprism.validation;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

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

    @ParameterizedTest
    @CsvSource({"1200.5, 1200.50", "1200.5, 1200.500", "1200.5, 12005E-1", "1200, 1200.00", "10000000, 1E7",
            "0, 0.00", "1.2E+3, 1200.0", "1200.50, 1200.5", "1200, 1.2E3"})
    void aTextWrittenAsADecimalIsRefusedByItsValue(String prohibited, String shown) {
        assertRefused(mapper.createObjectNode().put("amount", shown), prohibited);
    }

    @ParameterizedTest
    @CsvSource({"0.50, .50", "0.50, .5", "-0.75, -.75", "1200.00, 1200."})
    void aTextWithDigitsOnOneSideOfItsPointIsRefusedAsAValueAndAsAName(String prohibited, String shown) {
        ObjectNode response = mapper.createObjectNode().put("amount", shown).put(shown, "x");

        assertThat(validator.validate(response, Set.of(prohibited), NONE, context).violations())
                .extracting(Violation::path)
                .containsExactly("$.amount", "$.<undeclared>");
    }

    @ParameterizedTest
    @CsvSource({"1200, 1200", "1200.50, 1200.5", "1.0, 1", "0.0000001, 0.0000001", "1.2E+3, 1200",
            "12005E-1, 1200.5"})
    void aDecimalNumberIsRefusedByItsValueWhateverHoldsIt(String prohibited, String shown) {
        // A Java-first BigDecimal reaches the check stripped, so 1200 is written 1.2E+3.
        assertRefused(mapper.createObjectNode().put("amount", new BigDecimal(shown).stripTrailingZeros()),
                prohibited);
        assertRefused(mapper.createObjectNode().put("amount", Double.parseDouble(shown)), prohibited);
        assertRefused(mapper.createObjectNode().put("amount", Float.parseFloat(shown)), prohibited);
    }

    @Test
    void theTwoZerosOfADoubleRefuseEachOther() {
        // What a source holding a double of -0.0 or 0.0 prohibits.
        assertRefused(mapper.createObjectNode().put("amount", 0.0d), "-0.0", "0");
        assertRefused(mapper.createObjectNode().put("amount", -0.0d), "0.0", "0");
        assertRefused(mapper.createObjectNode().put("amount", -0.0d), "0.0");
    }

    @Test
    void aSensitiveDecimalTextRefusesNoWholeNumberAndNoOtherValue() {
        ObjectNode response = mapper.createObjectNode().put("count", 1).put("zero", 0).put("text", "1")
                .put("big", java.math.BigInteger.ZERO).put("near", new BigDecimal("1200.51"))
                .put("written", "1200.51").put("blank", " ");

        assertThat(validator.validate(response, Set.of("1.0", "0.00", "1200.5", " "), NONE, context).violations())
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"1200.5, 1200.50", "1200, 1200.0", "1200.50, 12005E-1"})
    void aPropertyNameIsRefusedByItsValueAndKeptOutOfThePath(String prohibited, String name) {
        ObjectNode response = mapper.createObjectNode();
        response.putObject("totals").putObject(name).put("note", "x").put("leak", "Patrick Murphy");

        assertThat(validator.validate(response, Set.of(prohibited, "Patrick Murphy"), NONE, context).violations())
                .extracting(Violation::path)
                .containsExactly("$.totals.<undeclared>", "$.totals.<undeclared>.leak");
    }

    @Test
    void aDecimalTextTooLongToReadIsRefusedAsAValueAndAsAName() {
        String longest = "1." + "3".repeat(1_098);
        String tooLong = longest + "3";
        assertThat(validator.validate(mapper.createObjectNode().put("amount", longest).put(longest, "x"),
                Set.of("7"), NONE, context).violations()).isEmpty();

        ValidationResult result = validator.validate(mapper.createObjectNode().put("amount", tooLong)
                .put(tooLong, "x"), Set.of(), NONE, context);

        assertThat(result.violations()).extracting(Violation::code)
                .containsExactly("RAW_SOURCE_VALUE", "RAW_SOURCE_VALUE");
        assertThat(result.violations()).extracting(Violation::path)
                .containsExactly("$.amount", "$.<undeclared>");
        assertThat(result.violations().toString()).doesNotContain("3333");
    }

    @Test
    void besideASensitiveDecimalTooLongToReadNoDecimalCanBeCleared() {
        String unread = "1200.5" + "0".repeat(1_100);
        ObjectNode response = mapper.createObjectNode().put("count", 1200).put("text", "1200")
                .put("amount", new BigDecimal("77.5")).put("written", "77.5").put("double", 77.5d);

        assertThat(validator.validate(response, Set.of(unread), NONE, context).violations())
                .extracting(Violation::path)
                .containsExactly("$.amount", "$.written", "$.double");
    }

    // A check of a lone name runs once per path segment, so it must not pay for every raw value's form.
    @Test
    void theFormsOfTheRawValuesAreMadeOnlyOnceADecimalIsMet() {
        var prohibited = new RawValueLeakValidator.Prohibited(Set.of("1200.50"));
        prohibited.matches("field");
        prohibited.matches("1200.50");
        prohibited.matches(mapper.createObjectNode().numberNode(7));
        assertThat(prohibited.formsMade()).isFalse();

        assertThat(prohibited.matches("1200.5")).isNotNull();
        assertThat(prohibited.formsMade()).isTrue();
    }

    @Test
    void anExponentOfABillionIsMatchedWithoutItsDigits() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            ObjectNode response = mapper.createObjectNode().put("number", new BigDecimal("1E+1000000000"))
                    .put("text", "10E999999999").put("small", "1E-1000000000").put("other", "2E1000000000");

            assertThat(validator.validate(response, Set.of("1E+1000000000", "1.0E-1000000000"), NONE, context)
                    .violations()).extracting(Violation::path)
                    .containsExactly("$.number", "$.text", "$.small");
        });
    }

    private void assertRefused(ObjectNode response, String... prohibited) {
        assertThat(validator.validate(response, Set.of(prohibited), NONE, context).violations())
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.code()).isEqualTo("RAW_SOURCE_VALUE");
                    assertThat(v.path()).isEqualTo("$.amount");
                });
    }

    private void assertRefusedAtAmount(String sent, String prohibited) {
        ObjectNode response = mapper.createObjectNode();
        response.put("amount", new BigDecimal(sent));

        assertThat(validator.validate(response, Set.of(prohibited), NONE, context).violations())
                .singleElement()
                .satisfies(v -> assertThat(v.path()).isEqualTo("$.amount"));
    }
}
