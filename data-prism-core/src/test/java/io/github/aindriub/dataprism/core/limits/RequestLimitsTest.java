package io.github.aindriub.dataprism.core.limits;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestLimitsTest {

    private static RequestLimits with(Duration perSource, Duration request, int scopeTotal) {
        return new RequestLimits(8, 500, 512 * 1024, perSource, 4, 100, request, scopeTotal);
    }

    @Test
    @DisplayName("the defaults are the decided ones: a 10 s deadline and a scope total of 50,000")
    void defaults() {
        assertThat(RequestLimits.DEFAULT.requestTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(RequestLimits.DEFAULT.scopeTotalReadBudget()).isEqualTo(50_000);
        assertThat(RequestLimits.DEFAULT.scopeReadBudget()).isEqualTo(100);
        assertThat(RequestLimits.DEFAULT.perSourceTimeout()).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    @DisplayName("a deadline equal to the per-source timeout is allowed")
    void deadlineMayEqualPerSource() {
        assertThat(with(Duration.ofSeconds(3), Duration.ofSeconds(3), 1).requestTimeout())
                .isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    @DisplayName("a deadline below the per-source timeout is refused, naming the component")
    void deadlineBelowPerSource() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(3), Duration.ofSeconds(2), 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requestTimeout")
                .hasMessageNotContaining("PT2S");
    }

    @Test
    @DisplayName("a zero or negative deadline is refused, naming the component and not the value")
    void deadlineMustBePositive() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(3), Duration.ZERO, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("requestTimeout");
        assertThatThrownBy(() -> with(Duration.ofSeconds(3), Duration.ofSeconds(-7), 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("requestTimeout")
                .hasMessageNotContaining("-7");
    }

    @Test
    @DisplayName("a scope total that is not positive is refused, naming the component and not the value")
    void scopeTotalMustBePositive() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(3), Duration.ofSeconds(10), 0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scopeTotalReadBudget");
        assertThatThrownBy(() -> with(Duration.ofSeconds(3), Duration.ofSeconds(10), -4242))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scopeTotalReadBudget")
                .hasMessageNotContaining("4242");
    }

    @Test
    @DisplayName("a missing deadline is refused, naming the component")
    void deadlineMustBePresent() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(3), null, 1))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("requestTimeout");
    }

    @Test
    @DisplayName("a zero per-source timeout is refused, naming the component and not the value")
    void perSourceTimeoutMustBePositive() {
        assertThatThrownBy(() -> with(Duration.ZERO, Duration.ofSeconds(10), 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("perSourceTimeout")
                .hasMessageNotContaining("PT0S");
        assertThatThrownBy(() -> with(Duration.ofSeconds(-9), Duration.ofSeconds(10), 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("perSourceTimeout")
                .hasMessageNotContaining("-9").hasMessageNotContaining("PT-9S");
    }

    @Test
    @DisplayName("a zero deadline names the component and not the value")
    void zeroDeadlineMessage() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(3), Duration.ZERO, 1))
                .hasMessageContaining("requestTimeout").hasMessageNotContaining("PT0S");
    }

    @Test
    @DisplayName("a deadline below the per-source timeout names neither value")
    void deadlineBelowPerSourceMessage() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(37), Duration.ofSeconds(23), 1))
                .hasMessageContaining("requestTimeout").hasMessageContaining("perSourceTimeout")
                .hasMessageNotContaining("37").hasMessageNotContaining("23");
    }

    private static RequestLimits capped(int records, int bytes, int perSourceRecords, int perSourceBytes) {
        return new RequestLimits(8, records, bytes, Duration.ofSeconds(3), 4, 100, Duration.ofSeconds(10), 50_000,
                perSourceRecords, perSourceBytes);
    }

    @Test
    @DisplayName("the per-source caps default to 60 records and 64 KB")
    void perSourceDefaults() {
        assertThat(RequestLimits.DEFAULT.maxRecordsPerSource()).isEqualTo(60);
        assertThat(RequestLimits.DEFAULT.maxSourceResponseBytes()).isEqualTo(64 * 1024);
    }

    @Test
    @DisplayName("without them the per-source caps are the smaller of the default and the whole-call cap")
    void perSourceFilledFromTheWholeCallCap() {
        var small = new RequestLimits(8, 3, 100, Duration.ofSeconds(3), 4, 100, Duration.ofSeconds(10), 1);
        assertThat(small.maxRecordsPerSource()).isEqualTo(3);
        assertThat(small.maxSourceResponseBytes()).isEqualTo(100);
        var large = with(Duration.ofSeconds(3), Duration.ofSeconds(10), 1);
        assertThat(large.maxRecordsPerSource()).isEqualTo(60);
        assertThat(large.maxSourceResponseBytes()).isEqualTo(64 * 1024);
    }

    @Test
    @DisplayName("a per-source cap equal to its whole-call cap is allowed")
    void perSourceMayEqualWholeCall() {
        assertThat(capped(7, 900, 7, 900).maxRecordsPerSource()).isEqualTo(7);
    }

    @Test
    @DisplayName("a per-source cap that is not positive is refused, naming the component and not the value")
    void perSourceMustBePositive() {
        assertThatThrownBy(() -> capped(500, 9000, 0, 10)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxRecordsPerSource");
        assertThatThrownBy(() -> capped(500, 9000, 10, -4242)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxSourceResponseBytes").hasMessageNotContaining("4242");
    }

    @Test
    @DisplayName("a per-source cap above its whole-call cap is refused, naming the component and not the value")
    void perSourceMayNotExceedWholeCall() {
        assertThatThrownBy(() -> capped(500, 9000, 501, 10)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxRecordsPerSource").hasMessageNotContaining("501");
        assertThatThrownBy(() -> capped(500, 9000, 10, 9001)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxSourceResponseBytes").hasMessageNotContaining("9001");
    }
}
