package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConservationCheckerTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 2);

    private static ReconEntry entry(String id, Side side, long minor, String currency) {
        return ReconEntry.of(id, side, DAY, Money.ofMinor(minor, currency), Map.of("ref", "R1"));
    }

    @Test
    void verifiesSplitAndToleranceDeltasPerCurrency() {
        ReconEntry l1 = entry("L1", Side.LEFT, 1000L, "USD");
        ReconEntry r1 = entry("R1", Side.RIGHT, 600L, "USD");
        ReconEntry r2 = entry("R2", Side.RIGHT, 397L, "USD");
        ReconEntry l2 = entry("L2", Side.LEFT, 250L, "USD");
        ReconEntry lEur = entry("LE1", Side.LEFT, 500L, "EUR");
        ReconEntry rEur = entry("RE1", Side.RIGHT, 502L, "EUR");

        ConservationChecker checker = new ConservationChecker();
        List.of(l1, r1, r2, l2, lEur, rEur).forEach(checker::recordInput);

        checker.recordEvent(new ReconEvent.MatchedSplitOneToMany(l1, List.of(r1, r2), 3L));
        checker.recordEvent(new ReconEvent.BreakUnmatchedLeft(l2));
        checker.recordEvent(new ReconEvent.MatchedTolerance(lEur, rEur, -2L));

        ConservationChecker.Report report = checker.report();
        assertThat(report.ok()).isTrue();
        assertThat(report.matchedCount()).isEqualTo(2L);
        assertThat(report.breakCount()).isEqualTo(1L);

        ConservationChecker.CurrencyTotals usd = report.byCurrency().get("USD");
        assertThat(usd.toleranceDelta()).isEqualTo(BigInteger.valueOf(3L));
        assertThat(usd.unmatchedLeft()).isEqualTo(BigInteger.valueOf(250L));
        assertThat(usd.isConserved()).isTrue();
        assertThat(usd.isComplete()).isTrue();

        ConservationChecker.CurrencyTotals eur = report.byCurrency().get("EUR");
        assertThat(eur.toleranceDelta()).isEqualTo(BigInteger.valueOf(-2L));
        assertThat(eur.isConserved()).isTrue();
    }

    @Test
    void detectsMissingEventOrDroppedEntry() {
        ReconEntry l1 = entry("L1", Side.LEFT, 100L, "USD");
        ReconEntry r1 = entry("R1", Side.RIGHT, 100L, "USD");

        ConservationChecker checker = new ConservationChecker();
        checker.recordInput(l1);
        checker.recordInput(r1);
        checker.recordEvent(new ReconEvent.BreakUnmatchedLeft(l1));

        ConservationChecker.Report report = checker.report();
        assertThat(report.balanced()).isFalse();
        assertThat(report.complete()).isFalse();
    }

    @Test
    void bucketKeyAvoidsDelimiterAndMissingCollisions() {
        ReconEntry a = ReconEntry.of("1", Side.LEFT, DAY, Money.ofMinor(10, "USD"), Map.of("k1", "a|b", "k2", "c"));
        ReconEntry b = ReconEntry.of("2", Side.LEFT, DAY, Money.ofMinor(10, "USD"), Map.of("k1", "a", "k2", "b|c"));
        ReconEntry missing = ReconEntry.of("3", Side.LEFT, DAY, Money.ofMinor(10, "USD"), Map.of("k1", "a"));
        ReconEntry empty = ReconEntry.of("4", Side.LEFT, DAY, Money.ofMinor(10, "USD"), Map.of("k1", "a", "k2", ""));

        List<String> keys = List.of("k1", "k2");
        assertThat(BucketKey.extract(a, keys)).isNotEqualTo(BucketKey.extract(b, keys));
        assertThat(BucketKey.extract(missing, keys)).isNotEqualTo(BucketKey.extract(empty, keys));
    }
}
