package io.github.aindriub.dataprism.core.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.DecimalNode;
import tools.jackson.databind.node.DoubleNode;
import tools.jackson.databind.node.StringNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** The one text of a number, and what the leak check holds for it. */
class NumberTextTest {

    private static DecimalNode decimal(String value) {
        return DecimalNode.valueOf(new BigDecimal(value));
    }

    private static Set<String> held(tools.jackson.databind.JsonNode value) {
        Set<String> out = new HashSet<>();
        SourceValues.addValue(value, out);
        return out;
    }

    // OD-379-1.
    @ParameterizedTest
    @CsvSource({"1200.0, 1200", "1200.00, 1200", "1.2E+3, 1200", "10000000.5, 10000000.5",
            "1234567890123456.80, 1234567890123456.8", "5.0, 5", "0.0000001, 0.0000001"})
    void anExactNumberIsItsPlainForm(String sent, String text) {
        assertThat(NumberText.of(decimal(sent))).isEqualTo(text);
    }

    // AC3: writing these digits out would take the memory or the time.
    @Test
    void aHugeExponentCostsNothingInAnyText() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThat(NumberText.of(decimal("1E+1000000000"))).isEqualTo("1E+1000000000");
            assertThat(NumberText.of(decimal("1E-1000000000"))).isEqualTo("1E-1000000000");
            assertThat(NumberText.of(DecimalNode.valueOf(new BigDecimal(BigInteger.valueOf(100), Integer.MIN_VALUE))))
                    .isEqualTo("1E2147483650");
            assertThat(NumberText.asDouble(new BigDecimal("1E+1000000000"))).isEqualTo("Infinity");
            assertThat(held(decimal("1E+1000000000"))).containsExactly("1E+1000000000");
        });
    }

    @Test
    void anythingThatIsNotANumberIsAsWritten() {
        assertThat(NumberText.of(StringNode.valueOf("1200.00"))).isEqualTo("1200.00");
        assertThat(NumberText.of(BooleanNode.TRUE)).isEqualTo("true");
    }

    @Test
    void anExactNumberIsProhibitedInItsShortItsPlainAndTheTextADoubleGaveIt() {
        assertThat(held(DecimalNode.valueOf(new BigDecimal("4200.00").stripTrailingZeros()))).contains("4.2E+3", "4200", "4200.0");
        assertThat(held(decimal("1234567890123456.78"))).contains("1234567890123456.78", "1.2345678901234568E15");
        assertThat(held(decimal("0.0"))).contains("0", "0.0", "-0.0");
        assertThat(held(DoubleNode.valueOf(4200.0))).containsExactlyInAnyOrder("4200.0", "4200");
    }

    @ParameterizedTest
    @CsvSource({"1200.50, 1200.5", "1200.500, 1200.5", "12005E-1, 1200.5", "1200.00, 1200", "1E7, 10000000",
            "0.00, 0", "-0.0, 0", "1200, 1200", "007, 007", "+1.50, +1.50", "CUST-1.0, CUST-1.0",
            "1E99999999999, 1E99999999999",
            ".50, 0.5", "-.75, -0.75", "1200., 1200", ".5E3, 500", "'.', '.'", "-., -.", ".E1, .E1"})
    void aTextWrittenAsADecimalIsMatchedByItsNumber(String text, String form) {
        assertThat(NumberText.matchForm(text)).isEqualTo(form);
    }

    @Test
    void aDecimalTextTooLongToReadHasNoFormAndIsStillItsOwnSubject() {
        String longest = "1." + "0".repeat(1_098);
        String tooLong = longest + "0";

        assertThat(NumberText.matchForm(longest)).isEqualTo("1");
        assertThat(NumberText.matchForm(tooLong)).isNull();
        assertThat(SourceValues.chargedSubject(tooLong)).isEqualTo(tooLong);
        Set<String> out = new HashSet<>();
        SourceValues.addForms(tooLong, out);
        assertThat(out).containsExactly(tooLong);
        assertThat(NumberText.matchForm("7".repeat(2_000))).isEqualTo("7".repeat(2_000));
    }

    @Test
    void aTextWithAHugeExponentCostsNothing() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThat(NumberText.matchForm("10E999999999")).isEqualTo("1E+1000000000");
            assertThat(NumberText.matchForm("1.0E-1000000000")).isEqualTo("1E-1000000000");
        });
    }

    // A key sealed plain (OD-403-1) keeps the text a double gives it, which its exponent form had held.
    @Test
    void aLongWholeNumberKeyIsAlsoHeldAsTheTextADoubleGivesIt() {
        Set<String> out = new HashSet<>();
        SourceValues.addForms("123456789012345678900", out);
        SourceValues.addForms("-123456789012345678900", out);

        assertThat(out).containsExactlyInAnyOrder("123456789012345678900", "1.2345678901234568E20",
                "-123456789012345678900", "-1.2345678901234568E20");
    }

    @Test
    void aKeyThatIsNoWholeNumberIsNotHeldAsADouble() {
        Set<String> out = new HashSet<>();
        for (String key : new String[] {"0012345678901234567", "CUST-12345678901234567", "-", "1".repeat(1_101),
                "9".repeat(400)}) {
            SourceValues.addForms(key, out);
        }

        assertThat(out).hasSize(5);
    }
}
