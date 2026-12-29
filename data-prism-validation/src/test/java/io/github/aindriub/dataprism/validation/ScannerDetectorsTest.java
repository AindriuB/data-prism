package io.github.aindriub.dataprism.validation;

import io.github.aindriub.dataprism.annotations.DataClassification;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.StringNode;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which numbers the detectors report as having a right check digit. Every candidate of an invented body is
 * built at run time and judged by the published rule, written here apart from the scanner's, so that no
 * number with right check digits is in this file.
 */
class ScannerDetectorsTest {

    private final SensitiveDataScanner scanner = new SensitiveDataScanner();

    /** The candidates the scanner reports with {@code checked}; all of them must be found by shape or check. */
    private List<String> reportedAs(String checked, DataClassification classification, List<String> candidates) {
        List<String> out = new ArrayList<>();
        for (String candidate : candidates) {
            List<SensitiveMatch> matches = scanner.scan(StringNode.valueOf(candidate)).matches();
            assertThat(matches).as("a candidate of %s", classification).singleElement()
                    .satisfies(match -> assertThat(match.classification()).isEqualTo(classification));
            if (matches.get(0).detectionMethod().equals(checked)) {
                out.add(candidate);
            }
        }
        return out;
    }

    private static List<String> valid(List<String> candidates, Predicate<String> rule) {
        List<String> out = candidates.stream().filter(rule).toList();
        assertThat(out).isNotEmpty();
        return out;
    }

    /** ISO 13616: the first four characters go to the end, letters count from 10, the remainder of 97 is 1. */
    private static boolean mod97(String iban) {
        StringBuilder digits = new StringBuilder();
        for (char c : (iban.substring(4) + iban.substring(0, 4)).toCharArray()) {
            digits.append(Character.getNumericValue(c));
        }
        return new BigInteger(digits.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
    }

    @Test
    void anIbanIsReportedAsCheckedExactlyWhereMod97Holds() {
        List<String> candidates = new ArrayList<>();
        for (String[] account : new String[][] {
                {"IE", "TEST00909999990009"}, {"ZA", "AZAZ9090AZ09"}, {"DE", "000000009999999990"}}) {
            for (int digits = 0; digits < 100; digits++) {
                candidates.add(account[0] + "%02d".formatted(digits) + account[1]);
            }
        }

        assertThat(reportedAs("iban-mod97", DataClassification.BANKING, candidates))
                .isEqualTo(valid(candidates, ScannerDetectorsTest::mod97));
    }

    private static boolean luhn(String card) {
        int[] doubled = {0, 2, 4, 6, 8, 1, 3, 5, 7, 9};
        String reversed = new StringBuilder(card.replace(" ", "").replace("-", "")).reverse().toString();
        int sum = 0;
        for (int i = 0; i < reversed.length(); i++) {
            int digit = reversed.charAt(i) - '0';
            sum += i % 2 == 0 ? digit : doubled[digit];
        }
        return sum % 10 == 0;
    }

    @Test
    void aCardNumberIsReportedAsCheckedExactlyWhereLuhnHolds() {
        List<String> candidates = new ArrayList<>();
        for (String body : List.of("400000000000", "400000567898765", "4000 0098 7654 321", "400000999999999999",
                "4000-0000-0000-505")) {
            for (int digit = 0; digit < 10; digit++) {
                candidates.add(body + digit);
            }
        }

        assertThat(reportedAs("card-luhn", DataClassification.FINANCIAL, candidates))
                .isEqualTo(valid(candidates, ScannerDetectorsTest::luhn));
    }

    /** Weights 8 down to 2, the second letter at 9 (W counts as nothing), and the check letter is the sum mod 23. */
    private static boolean ppsn(String number) {
        String upper = number.toUpperCase(java.util.Locale.ROOT);
        int sum = 0;
        for (int i = 0; i < 7; i++) {
            sum += Character.getNumericValue(upper.charAt(i)) * (8 - i);
        }
        if (upper.length() == 9) {
            int second = "WABCDEFGHIJKLMNOPQRSTUV".indexOf(upper.charAt(8));
            if (second < 0) {
                return false;
            }
            sum += second * 9;
        }
        return "WABCDEFGHIJKLMNOPQRSTUV".indexOf(upper.charAt(7)) == sum % 23;
    }

    @Test
    void aPpsnIsReportedAsCheckedExactlyWhereItsCheckCharacterHolds() {
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        List<String> candidates = new ArrayList<>();
        for (String digits : List.of("9876543", "1234567", "0000000")) {
            for (char check : letters.toCharArray()) {
                candidates.add(digits + check);
                for (char second : letters.toCharArray()) {
                    candidates.add(digits + check + second);
                }
            }
        }
        candidates.addAll(candidates.stream().map(c -> c.toLowerCase(java.util.Locale.ROOT)).limit(100).toList());

        assertThat(reportedAs("ppsn-check-character", DataClassification.GOVERNMENT_IDENTIFIER, candidates))
                .isEqualTo(valid(candidates, ScannerDetectorsTest::ppsn));
    }
}
