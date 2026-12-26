package io.github._16kush.recon.otel;

import static org.assertj.core.api.Assertions.assertThat;

import io.github._16kush.recon.core.Money;
import io.github._16kush.recon.core.ReconEntry;
import io.github._16kush.recon.core.ReconEvent;
import io.github._16kush.recon.core.Side;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.LongCounterBuilder;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.context.Context;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReconMetricsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 26);

    @Test
    void recordsMatchedBreakAndLateEvictedCountersInMicrometer() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerReconRecorder recorder = new MicrometerReconRecorder(registry);

        ReconEntry l1 = ReconEntry.of("L1", Side.LEFT, DAY, Money.ofMinor(100L, "USD"), Map.of("ref", "1"));
        ReconEntry r1 = ReconEntry.of("R1", Side.RIGHT, DAY, Money.ofMinor(100L, "USD"), Map.of("ref", "1"));
        ReconEntry lLate = ReconEntry.of("L2", Side.LEFT, DAY, Money.ofMinor(50L, "EUR"), Map.of("ref", "2"));

        recorder.accept(new ReconEvent.MatchedExact(l1, r1));
        recorder.accept(new ReconEvent.BreakLateEvicted(lLate));

        assertThat(registry.get("recon.matched").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("recon.breaks").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("recon.late_evicted").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("recon.events").tags("type", "MATCHED_EXACT", "currency", "USD").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("recon.events").tags("type", "BREAK_LATE_EVICTED", "currency", "EUR").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void recordsMatchedBreakAndLateEvictedCountersInOpenTelemetryMeter() {
        Map<String, Long> counts = new HashMap<>();
        Meter meter = recordingMeter(counts);
        OtelReconRecorder recorder = new OtelReconRecorder(meter);

        ReconEntry l1 = ReconEntry.of("L1", Side.LEFT, DAY, Money.ofMinor(100L, "INR"), Map.of("ref", "1"));
        ReconEntry r1 = ReconEntry.of("R1", Side.RIGHT, DAY, Money.ofMinor(100L, "INR"), Map.of("ref", "1"));
        ReconEntry l2 = ReconEntry.of("L2", Side.LEFT, DAY, Money.ofMinor(50L, "INR"), Map.of("ref", "2"));
        ReconEntry lLate = ReconEntry.of("L3", Side.LEFT, DAY, Money.ofMinor(25L, "INR"), Map.of("ref", "3"));

        recorder.accept(new ReconEvent.MatchedExact(l1, r1));
        recorder.accept(new ReconEvent.BreakUnmatchedLeft(l2));
        recorder.accept(new ReconEvent.BreakLateEvicted(lLate));

        assertThat(counts.get("recon.matched")).isEqualTo(1L);
        assertThat(counts.get("recon.breaks")).isEqualTo(2L);
        assertThat(counts.get("recon.late_evicted")).isEqualTo(1L);
        assertThat(counts.get("recon.events")).isEqualTo(3L);
    }

    private static Meter recordingMeter(Map<String, Long> counts) {
        return (Meter) Proxy.newProxyInstance(
                Meter.class.getClassLoader(),
                new Class<?>[] {Meter.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("counterBuilder")) {
                        String name = (String) args[0];
                        return longCounterBuilder(name, counts);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static LongCounterBuilder longCounterBuilder(String name, Map<String, Long> counts) {
        LongCounter counter = new LongCounter() {
            @Override
            public void add(long value) {
                counts.merge(name, value, Long::sum);
            }

            @Override
            public void add(long value, Attributes attributes) {
                counts.merge(name, value, Long::sum);
            }

            @Override
            public void add(long value, Attributes attributes, Context context) {
                counts.merge(name, value, Long::sum);
            }
        };
        return (LongCounterBuilder) Proxy.newProxyInstance(
                LongCounterBuilder.class.getClassLoader(),
                new Class<?>[] {LongCounterBuilder.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("build")) {
                        return counter;
                    }
                    if (method.getReturnType().isInstance(proxy)) {
                        return proxy;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
