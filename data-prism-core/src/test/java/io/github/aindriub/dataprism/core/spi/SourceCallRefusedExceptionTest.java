package io.github.aindriub.dataprism.core.spi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Modifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceCallRefusedExceptionTest {

    @Test
    void isPublicFinalAndAnIllegalStateException() {
        int modifiers = SourceCallRefusedException.class.getModifiers();
        assertThat(Modifier.isPublic(modifiers)).isTrue();
        assertThat(Modifier.isFinal(modifiers)).isTrue();
        assertThat(IllegalStateException.class).isAssignableFrom(SourceCallRefusedException.class);
    }

    @Test
    void carriesItsCodeAndPrefixesTheMessageWithNoCause() {
        SourceCallRefusedException e = new SourceCallRefusedException("SOURCE_PATH_NOT_ALLOWED", "source loans refused");
        assertThat(e.code()).isEqualTo("SOURCE_PATH_NOT_ALLOWED");
        assertThat(e).hasMessage("SOURCE_PATH_NOT_ALLOWED: source loans refused");
        assertThat(e.getCause()).isNull();
    }

    @Test
    void aNullCodeIsANullPointerException() {
        assertThatThrownBy(() -> new SourceCallRefusedException(null, "m")).isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "bad code", "lower_case", "9STARTS_DIGIT",
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    void aMalformedCodeIsAnIllegalArgumentException(String code) {
        assertThatThrownBy(() -> new SourceCallRefusedException(code, "m"))
                .isExactlyInstanceOf(IllegalArgumentException.class);
    }
}
