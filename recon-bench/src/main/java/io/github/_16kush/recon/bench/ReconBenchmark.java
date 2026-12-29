package io.github._16kush.recon.bench;

import io.github._16kush.recon.core.ConservationChecker;
import io.github._16kush.recon.core.Money;
import io.github._16kush.recon.core.ReconEngine;
import io.github._16kush.recon.core.ReconEntry;
import io.github._16kush.recon.core.ReconPolicy;
import io.github._16kush.recon.core.Side;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Streams 1,000,000 synthetic entries (500,000 left + 500,000 right) on the fly without loading
 * inputs or emitted events into heap, suitable for running under {@code -Xmx256m}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgs = {"-Xmx256m", "-XX:+UseG1GC"})
@State(Scope.Benchmark)
public class ReconBenchmark {

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final LocalDate D0 = LocalDate.of(2026, 12, 1);
    private static final Currency USD = Currency.getInstance("USD");
    private static final Currency INR = Currency.getInstance("INR");

    @Param({"500000"})
    public int pairsPerRun;

    @Benchmark
    public ConservationChecker.Report reconcileExactStreaming() {
        ReconPolicy policy = ReconPolicy.exact(List.of("ref"), Duration.ofMinutes(10));
        ConservationChecker.Report report = ReconEngine.reconcile(
                syntheticStream(Side.LEFT, pairsPerRun, false),
                syntheticStream(Side.RIGHT, pairsPerRun, false),
                policy,
                event -> {});
        if (!report.ok()) {
            throw new IllegalStateException("Conservation or completeness failed");
        }
        return report;
    }

    @Benchmark
    public ConservationChecker.Report reconcileToleranceAndSplitsStreaming() {
        ReconPolicy policy = new ReconPolicy(List.of("ref"), 5L, 1, Duration.ofMinutes(10), 4, List.of());
        ConservationChecker.Report report = ReconEngine.reconcile(
                syntheticStream(Side.LEFT, pairsPerRun, true),
                syntheticStream(Side.RIGHT, pairsPerRun, true),
                policy,
                event -> {});
        if (!report.ok()) {
            throw new IllegalStateException("Conservation or completeness failed");
        }
        return report;
    }

    private static Iterator<ReconEntry> syntheticStream(Side side, int totalEntries, boolean mixedMode) {
        return new Iterator<>() {
            private int i;
            private int sub;
            private int emitted;

            @Override
            public boolean hasNext() {
                return emitted < totalEntries;
            }

            @Override
            public ReconEntry next() {
                int idx = i;
                Currency cur = (idx & 1) == 0 ? USD : INR;
                Instant eventTime = T0.plusSeconds(idx / 10L);
                LocalDate date = D0.plusDays((idx / 100_000L) % 5L);
                String ref = "REF-" + idx;
                long baseMinor = 10_000L + (idx % 50_000L);

                if (mixedMode && side == Side.RIGHT && (idx % 20 == 0) && emitted + 1 < totalEntries) {
                    // 1:2 split: two right entries summing to baseMinor - 2.
                    long part = sub == 0 ? baseMinor / 2L : (baseMinor - baseMinor / 2L - 2L);
                    String id = "R-" + idx + "-" + sub;
                    sub++;
                    emitted++;
                    if (sub == 2) {
                        sub = 0;
                        i++;
                    }
                    return new ReconEntry(id, side, eventTime, date, Money.ofMinor(part, cur), Map.of("ref", ref));
                }
                if (mixedMode && side == Side.LEFT && (idx % 20 == 10) && emitted + 1 < totalEntries) {
                    // 2:1 split: two left entries summing to baseMinor + 2.
                    long part = sub == 0 ? baseMinor / 2L : (baseMinor - baseMinor / 2L + 2L);
                    String id = "L-" + idx + "-" + sub;
                    sub++;
                    emitted++;
                    if (sub == 2) {
                        sub = 0;
                        i++;
                    }
                    return new ReconEntry(id, side, eventTime, date, Money.ofMinor(part, cur), Map.of("ref", ref));
                }

                long minor = baseMinor;
                if (mixedMode && side == Side.RIGHT) {
                    int bucket = idx % 20;
                    if (bucket == 5) {
                        minor = baseMinor - 3L; // tolerance match
                    } else if (bucket == 15) {
                        minor = baseMinor + 200L; // amount mismatch break
                    }
                }
                String id = (side == Side.LEFT ? "L-" : "R-") + idx;
                i++;
                emitted++;
                return new ReconEntry(id, side, eventTime, date, Money.ofMinor(minor, cur), Map.of("ref", ref));
            }
        };
    }
}
