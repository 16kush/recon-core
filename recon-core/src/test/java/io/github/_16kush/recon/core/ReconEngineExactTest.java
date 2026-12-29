package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReconEngineExactTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 10);
    private static final Instant T0 = Instant.parse("2026-12-10T09:00:00Z");

    private static ReconEntry entry(String id, Side side, String ref, long minor, String currency, long secOffset) {
        return new ReconEntry(
                id,
                side,
                T0.plusSeconds(secOffset),
                DAY,
                Money.ofMinor(minor, currency),
                Map.of("ref", ref));
    }

    @Test
    void matchesExactPairsAndConservesTotals() {
        ReconPolicy policy = ReconPolicy.exact(List.of("ref"), Duration.ofHours(1));
        List<ReconEvent> events = new ArrayList<>();

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(
                        entry("L1", Side.LEFT, "INV-1", 1000L, "USD", 0),
                        entry("L2", Side.LEFT, "INV-2", 2500L, "USD", 5)).stream(),
                List.of(
                        entry("R2", Side.RIGHT, "INV-2", 2500L, "USD", 6),
                        entry("R1", Side.RIGHT, "INV-1", 1000L, "USD", 2)).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(report.matchedCount()).isEqualTo(2L);
        assertThat(report.breakCount()).isZero();
        assertThat(events).allMatch(e -> e.type() == ReconEvent.EventType.MATCHED_EXACT);
    }

    @Test
    void emitsDuplicateCurrencyAmountAndLateEvictedBreaks() {
        ReconPolicy policy = ReconPolicy.exact(List.of("ref"), Duration.ofSeconds(10));
        List<ReconEvent> events = new ArrayList<>();

        try (ReconEngine engine = new ReconEngine(policy, events::add)) {
            engine.accept(entry("L-dup", Side.LEFT, "DUP", 500L, "USD", 0));
            engine.accept(entry("L-dup", Side.LEFT, "DUP", 500L, "USD", 1));
            engine.accept(entry("R-dup", Side.RIGHT, "DUP", 500L, "USD", 1));

            engine.accept(entry("L-cur", Side.LEFT, "CUR", 100L, "USD", 2));
            engine.accept(entry("R-cur", Side.RIGHT, "CUR", 100L, "EUR", 2));

            engine.accept(entry("L-amt", Side.LEFT, "AMT", 1000L, "USD", 2));
            engine.accept(entry("R-amt", Side.RIGHT, "AMT", 950L, "USD", 2));

            // Advances watermark to 10s, closing older buckets.
            engine.accept(entry("L-far", Side.LEFT, "FAR", 200L, "USD", 20));
            // Late relative to watermark=10s.
            engine.accept(entry("R-late", Side.RIGHT, "FAR", 200L, "USD", 5));

            engine.close();
            assertThat(engine.conservationReport().ok()).isTrue();
        }

        assertThat(events)
                .extracting(ReconEvent::type)
                .containsExactlyInAnyOrder(
                        ReconEvent.EventType.MATCHED_EXACT,
                        ReconEvent.EventType.BREAK_DUPLICATE_KEY,
                        ReconEvent.EventType.BREAK_CURRENCY_MISMATCH,
                        ReconEvent.EventType.BREAK_CURRENCY_MISMATCH,
                        ReconEvent.EventType.BREAK_AMOUNT_MISMATCH,
                        ReconEvent.EventType.BREAK_UNMATCHED_LEFT,
                        ReconEvent.EventType.BREAK_LATE_EVICTED);
    }

    @Test
    void doesNotNetAcrossCurrenciesEvenWhenAmountsEqual() {
        ReconPolicy policy = ReconPolicy.exact(List.of("ref"), Duration.ofHours(1));
        List<ReconEvent> events = new ArrayList<>();

        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(entry("L1", Side.LEFT, "X", 100L, "USD", 0)).stream(),
                List.of(entry("R1", Side.RIGHT, "X", 100L, "INR", 0)).stream(),
                policy,
                events::add);

        assertThat(report.ok()).isTrue();
        assertThat(report.matchedCount()).isZero();
        assertThat(report.breakCount()).isEqualTo(2L);
        assertThat(events)
                .extracting(ReconEvent::type)
                .containsOnly(ReconEvent.EventType.BREAK_CURRENCY_MISMATCH);
    }
}
