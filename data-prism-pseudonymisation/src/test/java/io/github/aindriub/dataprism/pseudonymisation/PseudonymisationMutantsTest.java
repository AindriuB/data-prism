package io.github.aindriub.dataprism.pseudonymisation;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The keyed substitutes of a value: pinned, scoped and free of the value. */
class PseudonymisationMutantsTest {

    private static final String VALUE = "ada@example.invalid";

    private final HmacValueTokenSource source =
            new HmacValueTokenSource(StaticSecretKeyProvider.of("mutants-test-key-not-a-secret"));

    private static PrivacyContext scope(String scopeId) {
        return new PrivacyContext(scopeId, PrivacyScopeType.CASE, "DEFAULT", "test",
                Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1);
    }

    private String hash(String value, String scopeId, PrivacyNamespace namespace) {
        return source.hash(value, namespace, scope(scopeId));
    }

    // Computed outside this code: HMAC-SHA256 over "scope|value|namespace|value|version". A change breaks
    // every value already issued.
    @Test
    void theHashAndTheTokenOfAValueArePinned() {
        assertThat(source.available()).isTrue();
        assertThat(hash(VALUE, "CASE-A", PrivacyNamespace.EMAIL)).isEqualTo("fcd9bc9a1fc74b9e6260e8a0f7df6136");
        assertThat(source.token(VALUE, PrivacyNamespace.EMAIL, scope("CASE-A"))).isEqualTo("EMAIL-WSWTZ7BY");
    }

    @Test
    void anotherScopeNamespaceOrValueGivesAnotherHash() {
        String base = hash(VALUE, "CASE-A", PrivacyNamespace.EMAIL);

        assertThat(hash(VALUE, "CASE-B", PrivacyNamespace.EMAIL)).isNotEqualTo(base);
        assertThat(hash(VALUE, "CASE-A", PrivacyNamespace.PHONE)).isNotEqualTo(base);
        assertThat(hash("bea@example.invalid", "CASE-A", PrivacyNamespace.EMAIL)).isNotEqualTo(base);
    }

    @Test
    void theSameNameInTwoUnicodeFormsIsOneValue() {
        assertThat(hash("Sea\u0301n", "CASE-A", PrivacyNamespace.PERSON_NAME))
                .isEqualTo(hash("Se\u00e1n", "CASE-A", PrivacyNamespace.PERSON_NAME));
    }

    @Test
    void anUnusableKeyFailsWithoutNamingTheValue() {
        var empty = new HmacValueTokenSource(keyId -> new byte[0]);

        assertThatThrownBy(() -> empty.hash(VALUE, PrivacyNamespace.EMAIL, scope("CASE-A")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(VALUE);
    }
}
