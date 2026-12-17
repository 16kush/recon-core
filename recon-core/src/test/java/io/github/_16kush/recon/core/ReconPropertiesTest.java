package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

class ReconPropertiesTest {

    private static final LocalDate BASE_DATE = LocalDate.of(2026, 12, 1);
    private static final Instant BASE_TIME = Instant.parse("2026-12-01T00:00:00Z");

    @Property(tries = 250)
    void perCurrencyConservationAndCompletenessHoldWithToleranceAndSplits(
            @ForAll("entries") @Size(max = 80) List<ReconEntry> entries,
            @ForAll("tolerancePolicies") ReconPolicy policy) {
        List<ReconEvent> events = new ArrayList<>();

        ConservationChecker.Report report;
        try (ReconEngine engine = new ReconEngine(policy, events::add)) {
            for (ReconEntry entry : entries) {
                engine.accept(entry);
            }
            engine.close();
            report = engine.conservationReport();
        }

        assertThat(report.balanced()).isTrue();
        assertThat(report.complete()).isTrue();
        assertThat(report.ok()).isTrue();
    }

    @Property(tries = 200)
    void arrivalOrderInsideWindowDoesNotChangeEventsWithSplitsAndTolerance(
            @ForAll("windowedEntries") @Size(max = 60) List<ReconEntry> entries,
            @ForAll("windowedTolerancePolicies") ReconPolicy policy,
            @ForAll long seed) {
        List<ReconEvent> baseline = runSingleStream(entries, policy);
        List<ReconEntry> shuffled = new ArrayList<>(entries);
        Collections.shuffle(shuffled, new Random(seed));
        List<ReconEvent> permuted = runSingleStream(shuffled, policy);

        assertThat(permuted).isEqualTo(baseline);
    }

    @Property(tries = 150)
    void splitResidualDeltasAreCountedInConservationTotals(
            @ForAll("splitBatches") List<ReconEntry> batch,
            @ForAll long seed) {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 5L, 2, Duration.ofDays(30), 4, List.of());
        List<ReconEntry> shuffled = new ArrayList<>(batch);
        Collections.shuffle(shuffled, new Random(seed));

        List<ReconEvent> baseline = runSingleStream(batch, policy);
        List<ReconEvent> permuted = runSingleStream(shuffled, policy);
        assertThat(permuted).isEqualTo(baseline);
    }

    @Property(tries = 150)
    void neverMatchesAcrossDifferentCurrencies(@ForAll("crossCurrencyPairs") @Size(max = 40) List<ReconEntry> entries) {
        ReconPolicy policy = ReconPolicy.exact(List.of("ref"), Duration.ofDays(30));
        List<ReconEvent> events = runSingleStream(entries, policy);

        assertThat(events).allSatisfy(event -> {
            assertThat(event.isBreak()).isTrue();
            for (ReconEntry left : event.leftEntries()) {
                assertThat(left.amount().currencyCode()).isEqualTo(event.currency().getCurrencyCode());
            }
            for (ReconEntry right : event.rightEntries()) {
                assertThat(right.amount().currencyCode()).isEqualTo(event.currency().getCurrencyCode());
            }
        });
    }

    private static List<ReconEvent> runSingleStream(List<ReconEntry> entries, ReconPolicy policy) {
        List<ReconEvent> events = new ArrayList<>();
        try (ReconEngine engine = new ReconEngine(policy, events::add)) {
            entries.forEach(engine::accept);
            engine.close();
            assertThat(engine.conservationReport().ok()).isTrue();
        }
        return events;
    }

    @Provide
    Arbitrary<List<ReconEntry>> entries() {
        return entry(Arbitraries.longs().between(0, 120)).list();
    }

    @Provide
    Arbitrary<List<ReconEntry>> windowedEntries() {
        return entry(Arbitraries.longs().between(0, 600)).list();
    }

    @Provide
    Arbitrary<ReconPolicy> tolerancePolicies() {
        return Combinators.combine(
                        Arbitraries.longs().between(0, 10),
                        Arbitraries.integers().between(0, 3),
                        Arbitraries.integers().between(1, 4))
                .as((tol, lag, maxSplit) ->
                        new ReconPolicy(List.of("ref"), tol, lag, Duration.ofSeconds(30), maxSplit, List.of()));
    }

    @Provide
    Arbitrary<ReconPolicy> windowedTolerancePolicies() {
        return Combinators.combine(
                        Arbitraries.longs().between(0, 10),
                        Arbitraries.integers().between(0, 3),
                        Arbitraries.integers().between(1, 4))
                .as((tol, lag, maxSplit) ->
                        new ReconPolicy(List.of("ref"), tol, lag, Duration.ofDays(30), maxSplit, List.of()));
    }

    @Provide
    Arbitrary<List<ReconEntry>> splitBatches() {
        return Combinators.combine(
                        Arbitraries.of("USD", "INR", "EUR"),
                        Arbitraries.longs().between(100, 1000),
                        Arbitraries.longs().between(100, 1000),
                        Arbitraries.longs().between(-4, 4),
                        Arbitraries.integers().between(0, 2))
                .as((cur, part1, part2, residual, lag) -> List.of(
                        new ReconEntry(
                                "L-batch",
                                Side.LEFT,
                                BASE_TIME,
                                BASE_DATE,
                                Money.ofMinor(part1 + part2 + residual, cur),
                                Map.of("ref", "SPLIT")),
                        new ReconEntry(
                                "R-1",
                                Side.RIGHT,
                                BASE_TIME.plusSeconds(10),
                                BASE_DATE.plusDays(lag),
                                Money.ofMinor(part1, cur),
                                Map.of("ref", "SPLIT")),
                        new ReconEntry(
                                "R-2",
                                Side.RIGHT,
                                BASE_TIME.plusSeconds(20),
                                BASE_DATE.plusDays(lag),
                                Money.ofMinor(part2, cur),
                                Map.of("ref", "SPLIT"))));
    }

    @Provide
    Arbitrary<List<ReconEntry>> crossCurrencyPairs() {
        Arbitrary<String> ref = Arbitraries.of("K1", "K2", "K3");
        Arbitrary<Long> minor = Arbitraries.longs().between(1, 5000);
        Arbitrary<String> id = Arbitraries.integers().between(1, 50).map(i -> "E" + i);
        return Combinators.combine(
                        id,
                        Arbitraries.of(Side.LEFT, Side.RIGHT),
                        ref,
                        minor)
                .as((entryId, side, r, amount) -> ReconEntry.of(
                        entryId,
                        side,
                        BASE_DATE,
                        Money.ofMinor(amount, side == Side.LEFT ? "USD" : "EUR"),
                        Map.of("ref", r)))
                .list();
    }

    private static Arbitrary<ReconEntry> entry(Arbitrary<Long> secondsOffset) {
        Arbitrary<String> id = Arbitraries.integers().between(1, 30).map(i -> "E" + i);
        Arbitrary<Side> side = Arbitraries.of(Side.LEFT, Side.RIGHT);
        Arbitrary<Integer> dayOffset = Arbitraries.integers().between(0, 2);
        Arbitrary<Long> minor = Arbitraries.longs().between(-500, 500);
        Arbitrary<String> currency = Arbitraries.of("USD", "EUR", "INR", "JPY");
        Arbitrary<String> ref = Arbitraries.of("R1", "R2", "R3", "R4");

        return Combinators.combine(id, side, secondsOffset, dayOffset, minor, currency, ref)
                .as((entryId, s, sec, day, amt, cur, r) -> new ReconEntry(
                        entryId,
                        s,
                        BASE_TIME.plusSeconds(sec),
                        BASE_DATE.plusDays(day),
                        Money.ofMinor(amt, cur),
                        Map.of("ref", r)));
    }
}
