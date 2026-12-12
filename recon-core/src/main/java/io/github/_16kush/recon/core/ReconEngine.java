package io.github._16kush.recon.core;

import java.time.Instant;
import java.util.Iterator;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Bounded-memory streaming two-stream reconciliation engine.
 *
 * <p>Entries are buffered by policy key inside an event-time {@link WatermarkWindow}. When the
 * watermark passes a bucket's latest event time (or on {@link #close()}), the bucket is sorted by
 * {@link ReconEntry#BUCKET_ORDER} and matched deterministically. Events are streamed directly to the
 * supplied sink without retaining emitted history in heap.
 */
public final class ReconEngine implements AutoCloseable {

    private final ReconPolicy policy;
    private final Consumer<ReconEvent> sink;
    private final WatermarkWindow window;
    private final BucketMatcher matcher;
    private final ConservationChecker conservation;
    private boolean closed;

    public ReconEngine(ReconPolicy policy, Consumer<ReconEvent> sink) {
        this.policy = Objects.requireNonNull(policy, "policy must not be null");
        Objects.requireNonNull(sink, "sink must not be null");
        this.conservation = new ConservationChecker();
        this.sink = event -> {
            conservation.recordEvent(event);
            sink.accept(event);
        };
        this.window = new WatermarkWindow(policy.maxWindowDuration());
        this.matcher = new BucketMatcher(policy);
    }

    public void accept(ReconEntry entry) {
        if (closed) {
            throw new IllegalStateException("ReconEngine is already closed");
        }
        Objects.requireNonNull(entry, "entry must not be null");
        conservation.recordInput(entry);
        BucketKey key = BucketKey.extract(entry, policy.keyFields());
        boolean accepted = window.add(entry, key, bucket -> matcher.match(bucket, sink));
        if (!accepted) {
            sink.accept(new ReconEvent.BreakLateEvicted(entry));
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        window.drainAll(bucket -> matcher.match(bucket, sink));
    }

    public ConservationChecker.Report conservationReport() {
        return conservation.report();
    }

    public int openBucketCount() {
        return window.openBucketCount();
    }

    public int openEntryCount() {
        return window.openEntryCount();
    }

    public Instant watermark() {
        return window.watermark();
    }

    /**
     * Streams two iterators through the engine by peeking one entry from each side and feeding the
     * earlier {@code eventTime} first ({@link Side#LEFT} before {@link Side#RIGHT} on ties).
     */
    public static ConservationChecker.Report reconcile(
            Iterator<ReconEntry> left,
            Iterator<ReconEntry> right,
            ReconPolicy policy,
            Consumer<ReconEvent> sink) {
        Objects.requireNonNull(left, "left must not be null");
        Objects.requireNonNull(right, "right must not be null");
        try (ReconEngine engine = new ReconEngine(policy, sink)) {
            ReconEntry nextLeft = left.hasNext() ? left.next() : null;
            ReconEntry nextRight = right.hasNext() ? right.next() : null;
            while (nextLeft != null || nextRight != null) {
                if (nextRight == null
                        || (nextLeft != null && !nextLeft.eventTime().isAfter(nextRight.eventTime()))) {
                    engine.accept(nextLeft);
                    nextLeft = left.hasNext() ? left.next() : null;
                } else {
                    engine.accept(nextRight);
                    nextRight = right.hasNext() ? right.next() : null;
                }
            }
            engine.close();
            return engine.conservationReport();
        }
    }

    public static ConservationChecker.Report reconcile(
            Stream<ReconEntry> left,
            Stream<ReconEntry> right,
            ReconPolicy policy,
            Consumer<ReconEvent> sink) {
        Objects.requireNonNull(left, "left must not be null");
        Objects.requireNonNull(right, "right must not be null");
        return reconcile(left.iterator(), right.iterator(), policy, sink);
    }
}
