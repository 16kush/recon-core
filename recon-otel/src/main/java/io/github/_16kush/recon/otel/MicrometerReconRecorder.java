package io.github._16kush.recon.otel;

import io.github._16kush.recon.core.ReconEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Records reconciliation event outcomes as Micrometer counters.
 */
public final class MicrometerReconRecorder implements Consumer<ReconEvent> {

    private final MeterRegistry registry;
    private final Counter matchedCounter;
    private final Counter breakCounter;
    private final Counter lateEvictedCounter;

    public MicrometerReconRecorder(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.matchedCounter = Counter.builder("recon.matched")
                .description("Total matched reconciliation events")
                .register(registry);
        this.breakCounter = Counter.builder("recon.breaks")
                .description("Total break reconciliation events")
                .register(registry);
        this.lateEvictedCounter = Counter.builder("recon.late_evicted")
                .description("Total entries evicted as late past watermark")
                .register(registry);
    }

    @Override
    public void accept(ReconEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        registry.counter(
                        "recon.events",
                        "type", event.type().name(),
                        "currency", event.currency().getCurrencyCode())
                .increment();
        if (event.isBreak()) {
            breakCounter.increment();
            if (event.type() == ReconEvent.EventType.BREAK_LATE_EVICTED) {
                lateEvictedCounter.increment();
            }
        } else {
            matchedCounter.increment();
        }
    }
}
