package io.github._16kush.recon.core;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Bounded event-time window buffer that groups entries by {@link BucketKey} and closes expired
 * buckets in deterministic {@code (maxEventTime, bucketKey)} order once the watermark passes them.
 */
final class WatermarkWindow {

    private static final class Bucket {
        Instant maxEventTime;
        final List<ReconEntry> entries = new ArrayList<>(2);

        Bucket(Instant initialEventTime, ReconEntry first) {
            this.maxEventTime = initialEventTime;
            this.entries.add(first);
        }
    }

    private final Duration maxWindowDuration;
    private final Map<BucketKey, Bucket> buckets = new HashMap<>();
    private final TreeMap<Instant, TreeSet<BucketKey>> expiryIndex = new TreeMap<>();
    private Instant maxEventTimeSeen;
    private int openEntryCount;

    WatermarkWindow(Duration maxWindowDuration) {
        this.maxWindowDuration = maxWindowDuration;
    }

    /**
     * Buffers {@code entry} unless its {@code eventTime} is strictly before the current watermark.
     *
     * @return {@code true} if buffered; {@code false} if rejected as late
     */
    boolean add(ReconEntry entry, BucketKey key, Consumer<List<ReconEntry>> onClose) {
        Instant eventTime = entry.eventTime();
        Instant currentWatermark = watermark();
        if (currentWatermark != null && eventTime.isBefore(currentWatermark)) {
            return false;
        }

        if (maxEventTimeSeen == null || eventTime.isAfter(maxEventTimeSeen)) {
            maxEventTimeSeen = eventTime;
        }

        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            bucket = new Bucket(eventTime, entry);
            buckets.put(key, bucket);
            index(eventTime, key);
        } else {
            if (eventTime.isAfter(bucket.maxEventTime)) {
                unindex(bucket.maxEventTime, key);
                bucket.maxEventTime = eventTime;
                index(eventTime, key);
            }
            bucket.entries.add(entry);
        }
        openEntryCount++;

        evictBefore(watermark(), onClose);
        return true;
    }

    void drainAll(Consumer<List<ReconEntry>> onClose) {
        List<List<ReconEntry>> closing = new ArrayList<>(buckets.size());
        for (TreeSet<BucketKey> keys : expiryIndex.values()) {
            for (BucketKey key : keys) {
                Bucket bucket = buckets.remove(key);
                if (bucket != null) {
                    openEntryCount -= bucket.entries.size();
                    closing.add(bucket.entries);
                }
            }
        }
        expiryIndex.clear();
        for (List<ReconEntry> entries : closing) {
            onClose.accept(entries);
        }
    }

    Instant watermark() {
        if (maxEventTimeSeen == null) {
            return null;
        }
        return safeMinus(maxEventTimeSeen, maxWindowDuration);
    }

    int openBucketCount() {
        return buckets.size();
    }

    int openEntryCount() {
        return openEntryCount;
    }

    private void evictBefore(Instant newWatermark, Consumer<List<ReconEntry>> onClose) {
        if (newWatermark == null) {
            return;
        }
        List<List<ReconEntry>> closing = null;
        Iterator<Map.Entry<Instant, TreeSet<BucketKey>>> it =
                expiryIndex.headMap(newWatermark, false).entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Instant, TreeSet<BucketKey>> slot = it.next();
            for (BucketKey key : slot.getValue()) {
                Bucket bucket = buckets.remove(key);
                if (bucket != null) {
                    openEntryCount -= bucket.entries.size();
                    if (closing == null) {
                        closing = new ArrayList<>();
                    }
                    closing.add(bucket.entries);
                }
            }
            it.remove();
        }
        if (closing != null) {
            for (List<ReconEntry> entries : closing) {
                onClose.accept(entries);
            }
        }
    }

    private void index(Instant eventTime, BucketKey key) {
        expiryIndex.computeIfAbsent(eventTime, ignored -> new TreeSet<>()).add(key);
    }

    private void unindex(Instant eventTime, BucketKey key) {
        TreeSet<BucketKey> keys = expiryIndex.get(eventTime);
        if (keys != null) {
            keys.remove(key);
            if (keys.isEmpty()) {
                expiryIndex.remove(eventTime);
            }
        }
    }

    private static Instant safeMinus(Instant instant, Duration duration) {
        long durSec = duration.getSeconds();
        int durNano = duration.getNano();
        long epochSec = instant.getEpochSecond();
        if (durSec > 0 && epochSec < Instant.MIN.getEpochSecond() + durSec) {
            return Instant.MIN;
        }
        long targetSec = epochSec - durSec;
        int targetNano = instant.getNano() - durNano;
        if (targetNano < 0) {
            if (targetSec == Instant.MIN.getEpochSecond()) {
                return Instant.MIN;
            }
            targetSec -= 1;
            targetNano += 1_000_000_000;
        }
        return Instant.ofEpochSecond(targetSec, targetNano);
    }
}
