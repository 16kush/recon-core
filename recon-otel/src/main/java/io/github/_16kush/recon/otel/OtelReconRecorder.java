package io.github._16kush.recon.otel;

import io.github._16kush.recon.core.ReconEvent;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Records reconciliation event outcomes directly to an OpenTelemetry {@link Meter}.
 */
public final class OtelReconRecorder implements Consumer<ReconEvent> {

    private static final AttributeKey<String> ATTR_TYPE = AttributeKey.stringKey("recon.event.type");
    private static final AttributeKey<String> ATTR_CURRENCY = AttributeKey.stringKey("recon.currency");

    private final LongCounter events;
    private final LongCounter matched;
    private final LongCounter breaks;
    private final LongCounter lateEvicted;

    public OtelReconRecorder(Meter meter) {
        Objects.requireNonNull(meter, "meter must not be null");
        this.events = meter.counterBuilder("recon.events")
                .setDescription("Reconciliation events by type and currency")
                .build();
        this.matched = meter.counterBuilder("recon.matched")
                .setDescription("Matched reconciliation events")
                .build();
        this.breaks = meter.counterBuilder("recon.breaks")
                .setDescription("Break reconciliation events")
                .build();
        this.lateEvicted = meter.counterBuilder("recon.late_evicted")
                .setDescription("Entries evicted as late past watermark")
                .build();
    }

    @Override
    public void accept(ReconEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        Attributes attrs = Attributes.of(
                ATTR_TYPE, event.type().name(),
                ATTR_CURRENCY, event.currency().getCurrencyCode());
        events.add(1L, attrs);
        if (event.isBreak()) {
            breaks.add(1L, Attributes.of(ATTR_CURRENCY, event.currency().getCurrencyCode()));
            if (event.type() == ReconEvent.EventType.BREAK_LATE_EVICTED) {
                lateEvicted.add(1L, Attributes.of(ATTR_CURRENCY, event.currency().getCurrencyCode()));
            }
        } else {
            matched.add(1L, Attributes.of(ATTR_CURRENCY, event.currency().getCurrencyCode()));
        }
    }
}
