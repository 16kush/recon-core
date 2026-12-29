package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReconEngineSplitTest {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 14);

    private static ReconEntry entry(String id, Side side, String ref, LocalDate date, long minor) {
        return ReconEntry.of(id, side, date, Money.ofMinor(minor, "USD"), Map.of("ref", ref));
    }

    @Test
    void matchesOneToManySplitAndIncludesResidualDeltaInConservation() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 5L, 2, Duration.ofDays(5), 4, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ReconEntry l1 = entry("L1", Side.LEFT, "B1", D1, 1000L);
        ReconEntry r1 = entry("R1", Side.RIGHT, "B1", D1, 600L);
        ReconEntry r2 = entry("R2", Side.RIGHT, "B1", D1.plusDays(1), 397L);

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(l1).stream(),
                List.of(r1, r2).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(events).containsExactly(
                new ReconEvent.MatchedSplitOneToMany(l1, List.of(r1, r2), 3L));
        assertThat(report.byCurrency().get("USD").toleranceDelta())
                .isEqualTo(BigInteger.valueOf(3L));
    }

    @Test
    void matchesManyToOneSplitAndIncludesNegativeResidualDeltaInConservation() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 5L, 2, Duration.ofDays(5), 4, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ReconEntry l1 = entry("L1", Side.LEFT, "B2", D1, 250L);
        ReconEntry l2 = entry("L2", Side.LEFT, "B2", D1, 250L);
        ReconEntry l3 = entry("L3", Side.LEFT, "B2", D1.plusDays(1), 498L);
        ReconEntry r1 = entry("R1", Side.RIGHT, "B2", D1.plusDays(1), 1002L);

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(l1, l2, l3).stream(),
                List.of(r1).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(events).containsExactly(
                new ReconEvent.MatchedSplitManyToOne(List.of(l1, l2, l3), r1, -4L));
        assertThat(report.byCurrency().get("USD").toleranceDelta())
                .isEqualTo(BigInteger.valueOf(-4L));
    }

    @Test
    void respectsMaxSplitCardinalityCap() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 0L, 0, Duration.ofDays(5), 2, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(entry("L1", Side.LEFT, "CAP", D1, 300L)).stream(),
                List.of(
                        entry("R1", Side.RIGHT, "CAP", D1, 100L),
                        entry("R2", Side.RIGHT, "CAP", D1, 100L),
                        entry("R3", Side.RIGHT, "CAP", D1, 100L)).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(report.matchedCount()).isZero();
        assertThat(report.breakCount()).isEqualTo(4L);
    }

    @Test
    void prefersExactSplitOverSmallerToleranceSplitAndWorksWithNegativeAmounts() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 5L, 0, Duration.ofDays(5), 4, List.of());
        List<ReconEvent> events = new ArrayList<>();

        ReconEntry l = entry("L1", Side.LEFT, "NEG", D1, 100L);
        ReconEntry r1 = entry("R1", Side.RIGHT, "NEG", D1, 98L);
        ReconEntry r2 = entry("R2", Side.RIGHT, "NEG", D1, 120L);
        ReconEntry r3 = entry("R3", Side.RIGHT, "NEG", D1, -20L);

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(l).stream(),
                List.of(r1, r2, r3).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(events).containsExactlyInAnyOrder(
                new ReconEvent.MatchedSplitOneToMany(l, List.of(r2, r3), 0L),
                new ReconEvent.BreakUnmatchedRight(r1));
    }

    @Test
    void handlesAdversarialLargeBucketWithinDeterministicBudget() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 0L, 0, Duration.ofDays(5), 4, List.of());
        List<ReconEntry> lefts = new ArrayList<>();
        List<ReconEntry> rights = new ArrayList<>();
        lefts.add(entry("L0", Side.LEFT, "BIG", D1, 999_999_999L));
        for (int i = 0; i < 60; i++) {
            rights.add(entry("R" + i, Side.RIGHT, "BIG", D1, i + 1L));
        }

        List<ReconEvent> events = new ArrayList<>();
        ConservationChecker.Report report = ReconEngine.reconcile(lefts.stream(), rights.stream(), policy, events::add);
        assertThat(report.ok()).isTrue();
        assertThat(report.matchedCount()).isZero();
    }
}
