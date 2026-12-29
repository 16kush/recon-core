package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReconEventTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    private static ReconEntry entry(String id, Side side, long minor, String currency) {
        return ReconEntry.of(id, side, DAY, Money.ofMinor(minor, currency), Map.of("ref", "R1"));
    }

    @Test
    void validatesMatchedDeltaAndSideConstraints() {
        ReconEntry left = entry("L1", Side.LEFT, 1000L, "USD");
        ReconEntry right1 = entry("R1", Side.RIGHT, 600L, "USD");
        ReconEntry right2 = entry("R2", Side.RIGHT, 395L, "USD");

        ReconEvent split = new ReconEvent.MatchedSplitOneToMany(left, List.of(right1, right2), 5L);
        assertThat(split.type()).isEqualTo(ReconEvent.EventType.MATCHED_SPLIT_1_TO_N);
        assertThat(split.deltaMinor()).isEqualTo(5L);
        assertThat(split.isBreak()).isFalse();

        assertThatThrownBy(() -> new ReconEvent.MatchedSplitOneToMany(left, List.of(right1, right2), 0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("deltaMinor");

        assertThatThrownBy(() -> new ReconEvent.MatchedExact(right1, left))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Expected side LEFT");

        assertThatThrownBy(() -> new ReconEvent.MatchedExact(left, entry("R-EUR", Side.RIGHT, 1000L, "EUR")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Currency mismatch");
    }

    @Test
    void validatesPolicyBounds() {
        assertThatThrownBy(() -> ReconPolicy.exact(List.of(), Duration.ofDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReconPolicy(List.of("ref"), -1L, 0, Duration.ofDays(1), 4, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReconPolicy(List.of("ref"), 0L, 0, Duration.ofSeconds(-1), 4, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReconPolicy(List.of("ref"), 0L, 0, Duration.ofDays(1), 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
