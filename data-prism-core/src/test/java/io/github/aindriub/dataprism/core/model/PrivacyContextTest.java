package io.github.aindriub.dataprism.core.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrivacyContextTest {

    private static PrivacyContext scoped(String scopeId) {
        return new PrivacyContext(scopeId, PrivacyScopeType.CASE, "DEFAULT", "purpose-1", null,
                PseudonymisationVersion.HMAC_SHA256_V1.withKey("key-1").withVocabulary("vocab-1"));
    }

    @Test
    @DisplayName("a scope id containing the delimiter is refused without being quoted")
    void delimiterInScopeIdIsRefused() {
        assertThatThrownBy(() -> scoped("case:alpha-77|bravo-88"))
                .isInstanceOfSatisfying(IllegalArgumentException.class,
                        e -> assertThat(e.getMessage()).doesNotContain("alpha", "77", "bravo", "88"));
    }

    @Test
    @DisplayName("a scope id with other punctuation is kept unchanged")
    void otherPunctuationIsKept() {
        assertThat(scoped("case:a b/c:d").scopeId()).isEqualTo("case:a b/c:d");
    }
}
