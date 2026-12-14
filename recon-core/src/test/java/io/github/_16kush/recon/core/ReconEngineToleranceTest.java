package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReconEngineToleranceTest {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 10);

    private static ReconEntry entry(String id, Side side, String ref, LocalDate date, long minor) {
        return ReconEntry.of(id, side, date, Money.ofMinor(minor, "USD"), Map.of("ref", ref));
    }

    @Test
    void matchesExactAcrossValueDateLagAndPrefersSmallestLag() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 0L, 2, Duration.ofDays(5), 1, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(entry("L1", Side.LEFT, "INV", D1, 1000L)).stream(),
                List.of(
                        entry("R-lag2", Side.RIGHT, "INV", D1.plusDays(2), 1000L),
                        entry("R-lag1", Side.RIGHT, "INV", D1.plusDays(1), 1000L)).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(events).containsExactlyInAnyOrder(
                new ReconEvent.MatchedExact(
                        entry("L1", Side.LEFT, "INV", D1, 1000L),
                        entry("R-lag1", Side.RIGHT, "INV", D1.plusDays(1), 1000L)),
                new ReconEvent.BreakUnmatchedRight(
                        entry("R-lag2", Side.RIGHT, "INV", D1.plusDays(2), 1000L)));
    }

    @Test
    void doesNotMatchBeyondValueDateLag() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 5L, 1, Duration.ofDays(10), 1, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(entry("L1", Side.LEFT, "INV", D1, 1000L)).stream(),
                List.of(entry("R1", Side.RIGHT, "INV", D1.plusDays(3), 1000L)).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(events).extracting(ReconEvent::type).containsExactlyInAnyOrder(
                ReconEvent.EventType.BREAK_UNMATCHED_LEFT,
                ReconEvent.EventType.BREAK_UNMATCHED_RIGHT);
    }

    @Test
    void matchesWithinToleranceAndRecordsSignedDelta() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 5L, 1, Duration.ofDays(5), 1, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(
                        entry("L1", Side.LEFT, "A", D1, 1003L),
                        entry("L2", Side.LEFT, "B", D1, 1000L),
                        entry("L3", Side.LEFT, "C", D1, 1000L)).stream(),
                List.of(
                        entry("R1", Side.RIGHT, "A", D1, 1000L),
                        entry("R2", Side.RIGHT, "B", D1, 1004L),
                        entry("R3", Side.RIGHT, "C", D1, 1006L)).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(report.matchedCount()).isEqualTo(2L);
        assertThat(report.breakCount()).isEqualTo(1L);
        assertThat(events).containsExactlyInAnyOrder(
                new ReconEvent.MatchedTolerance(
                        entry("L1", Side.LEFT, "A", D1, 1003L),
                        entry("R1", Side.RIGHT, "A", D1, 1000L),
                        3L),
                new ReconEvent.MatchedTolerance(
                        entry("L2", Side.LEFT, "B", D1, 1000L),
                        entry("R2", Side.RIGHT, "B", D1, 1004L),
                        -4L),
                new ReconEvent.BreakAmountMismatch(
                        entry("L3", Side.LEFT, "C", D1, 1000L),
                        entry("R3", Side.RIGHT, "C", D1, 1006L),
                        -6L));
    }

    @Test
    void toleranceTieBreakPicksSmallestAbsoluteDeltaDeterministically() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 10L, 0, Duration.ofDays(5), 1, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ReconEntry l = entry("L1", Side.LEFT, "T", D1, 1000L);
        ReconEntry rFar = entry("R1", Side.RIGHT, "T", D1, 992L);
        ReconEntry rClose = entry("R2", Side.RIGHT, "T", D1, 1002L);

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(l).stream(),
                List.of(rFar, rClose).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(events).containsExactlyInAnyOrder(
                new ReconEvent.MatchedTolerance(l, rClose, -2L),
                new ReconEvent.BreakUnmatchedRight(rFar));
    }
}
