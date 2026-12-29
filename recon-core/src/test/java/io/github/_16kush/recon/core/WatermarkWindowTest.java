package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WatermarkWindowTest {

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");

    private static ReconEntry at(String id, Side side, String ref, long secondsOffset) {
        Instant eventTime = T0.plusSeconds(secondsOffset);
        LocalDate bookingDate = LocalDate.of(2026, 12, 1);
        return new ReconEntry(id, side, eventTime, bookingDate, Money.ofMinor(100L, "USD"), Map.of("ref", ref));
    }

    @Test
    void evictsExpiredBucketsAndKeepsMemoryBounded() {
        WatermarkWindow window = new WatermarkWindow(Duration.ofSeconds(10));
        List<List<ReconEntry>> closed = new ArrayList<>();
        List<String> keys = List.of("ref");

        ReconEntry a = at("L1", Side.LEFT, "A", 0);
        ReconEntry b = at("L2", Side.LEFT, "B", 5);
        ReconEntry c = at("L3", Side.LEFT, "C", 15);

        assertThat(window.add(a, BucketKey.extract(a, keys), closed::add)).isTrue();
        assertThat(window.add(b, BucketKey.extract(b, keys), closed::add)).isTrue();
        assertThat(window.openBucketCount()).isEqualTo(2);

        assertThat(window.add(c, BucketKey.extract(c, keys), closed::add)).isTrue();
        assertThat(closed).hasSize(1);
        assertThat(closed.get(0)).containsExactly(a);
        assertThat(window.openBucketCount()).isEqualTo(2);
        assertThat(window.openEntryCount()).isEqualTo(2);

        ReconEntry late = at("L-late", Side.LEFT, "A", 4);
        assertThat(window.add(late, BucketKey.extract(late, keys), closed::add)).isFalse();

        window.drainAll(closed::add);
        assertThat(window.openBucketCount()).isZero();
        assertThat(window.openEntryCount()).isZero();
        assertThat(closed).hasSize(3);
    }

    @Test
    void extendsBucketCloseTimeWhenNewerEntryArrivesBeforeWatermark() {
        WatermarkWindow window = new WatermarkWindow(Duration.ofSeconds(10));
        List<List<ReconEntry>> closed = new ArrayList<>();
        List<String> keys = List.of("ref");

        ReconEntry a1 = at("L1", Side.LEFT, "A", 0);
        ReconEntry a2 = at("R1", Side.RIGHT, "A", 8);
        ReconEntry b = at("L2", Side.LEFT, "B", 15);

        window.add(a1, BucketKey.extract(a1, keys), closed::add);
        window.add(a2, BucketKey.extract(a2, keys), closed::add);
        window.add(b, BucketKey.extract(b, keys), closed::add);

        assertThat(closed).isEmpty();
        assertThat(window.openBucketCount()).isEqualTo(2);
    }

    @Test
    void closesTiedBucketsInDeterministicKeyOrder() {
        WatermarkWindow w1 = new WatermarkWindow(Duration.ofSeconds(5));
        WatermarkWindow w2 = new WatermarkWindow(Duration.ofSeconds(5));
        List<String> keys = List.of("ref");
        ReconEntry kB = at("1", Side.LEFT, "B", 0);
        ReconEntry kA = at("2", Side.LEFT, "A", 0);
        ReconEntry trigger = at("3", Side.LEFT, "Z", 10);

        List<String> order1 = new ArrayList<>();
        w1.add(kB, BucketKey.extract(kB, keys), entries -> order1.add(entries.get(0).attributes().get("ref")));
        w1.add(kA, BucketKey.extract(kA, keys), entries -> order1.add(entries.get(0).attributes().get("ref")));
        w1.add(trigger, BucketKey.extract(trigger, keys), entries -> order1.add(entries.get(0).attributes().get("ref")));

        List<String> order2 = new ArrayList<>();
        w2.add(kA, BucketKey.extract(kA, keys), entries -> order2.add(entries.get(0).attributes().get("ref")));
        w2.add(kB, BucketKey.extract(kB, keys), entries -> order2.add(entries.get(0).attributes().get("ref")));
        w2.add(trigger, BucketKey.extract(trigger, keys), entries -> order2.add(entries.get(0).attributes().get("ref")));

        assertThat(order1).containsExactly("A", "B");
        assertThat(order2).containsExactly("A", "B");
    }

    @Test
    void handlesLargeWindowDurationWithoutUnderflow() {
        WatermarkWindow window = new WatermarkWindow(Duration.ofDays(365_000));
        List<List<ReconEntry>> closed = new ArrayList<>();
        ReconEntry a = at("L1", Side.LEFT, "A", 0);
        assertThat(window.add(a, BucketKey.extract(a, List.of("ref")), closed::add)).isTrue();
        assertThat(window.watermark()).isNotNull();
    }
}
