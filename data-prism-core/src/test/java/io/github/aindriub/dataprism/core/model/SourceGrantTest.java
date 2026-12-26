package io.github.aindriub.dataprism.core.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceGrantTest {

    @Test
    @DisplayName("a source name matches that name only")
    void nameMatchesItself() {
        SourceGrant grant = SourceGrant.of(List.of("crm"));

        assertThat(grant.permits("crm")).isTrue();
        assertThat(grant.permits("crm-eu")).isFalse();
        assertThat(grant.permits("my-crm")).isFalse();
    }

    @Test
    @DisplayName("a prefix matches every name that starts with it, and no name that only holds it")
    void prefixMatchesStartOfName() {
        assertThat(SourceGrant.of(List.of("crm*")).permits("crm")).isTrue();
        assertThat(SourceGrant.of(List.of("crm*")).permits("crm-eu")).isTrue();
        assertThat(SourceGrant.of(List.of("crm*")).permits("my-crm")).isFalse();
        assertThat(SourceGrant.of(List.of("crm-*")).permits("crm-eu")).isTrue();
        assertThat(SourceGrant.of(List.of("crm-*")).permits("crm")).isFalse();
    }

    @Test
    @DisplayName("a star matches every name")
    void starMatchesAll() {
        SourceGrant grant = SourceGrant.of(List.of("*"));

        assertThat(grant.permits("crm")).isTrue();
        assertThat(grant.permits("orders-eu")).isTrue();
    }

    @Test
    @DisplayName("matching is case-sensitive and trims nothing")
    void matchingIsExact() {
        SourceGrant grant = SourceGrant.of(List.of("crm"));

        assertThat(grant.permits("CRM")).isFalse();
        assertThat(grant.permits(" crm")).isFalse();
        assertThat(grant.permits("crm ")).isFalse();
    }

    @Test
    @DisplayName("none() and an empty set match nothing, and nothing matches a null name")
    void noneMatchesNothing() {
        assertThat(SourceGrant.none().permits("crm")).isFalse();
        assertThat(SourceGrant.none().patterns()).isEmpty();
        assertThat(SourceGrant.of(List.of()).permits("crm")).isFalse();
        assertThat(SourceGrant.of(List.of("*")).permits(null)).isFalse();
    }

    @Test
    @DisplayName("patterns are copied immutably and equal sets make equal grants")
    void immutable() {
        Set<String> mutable = new HashSet<>(Set.of("crm"));
        SourceGrant grant = SourceGrant.of(mutable);

        mutable.add("*");

        assertThat(grant.permits("orders")).isFalse();
        assertThat(grant).isEqualTo(SourceGrant.of(List.of("crm", "crm"))).hasSameHashCodeAs(SourceGrant.of(Set.of("crm")));
        assertThatThrownBy(() -> grant.patterns().add("*")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("the longest name the grammar allows is accepted, alone and as a prefix")
    void longestNameAccepted() {
        String name = "a".repeat(64);

        assertThat(SourceGrant.of(List.of(name)).permits(name)).isTrue();
        assertThat(SourceGrant.of(List.of(name + "*")).permits(name)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " crm", "crm ", "*crm", "a*b", "**", "Crm", "1crm",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    @DisplayName("a pattern outside the grammar is refused with the rule")
    void outsideGrammarRefused(String pattern) {
        assertThatThrownBy(() -> SourceGrant.of(Arrays.asList("crm", pattern)))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[a-z][a-z0-9-]{0,63}");
    }
}
