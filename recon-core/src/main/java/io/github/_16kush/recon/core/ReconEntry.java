package io.github._16kush.recon.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable input record from either the left or right stream.
 *
 * <p>{@code eventTime} drives watermark eviction; {@code bookingDate} drives value-date lag checks
 * and canonical tie-break sorting inside a key bucket.
 */
public record ReconEntry(
        String entryId,
        Side side,
        Instant eventTime,
        LocalDate bookingDate,
        Money amount,
        Map<String, String> attributes) {

    /**
     * Canonical ordering used inside watermark-close buckets: {@code (bookingDate, entryId, side)}.
     */
    public static final Comparator<ReconEntry> BUCKET_ORDER = Comparator
            .comparing(ReconEntry::bookingDate)
            .thenComparing(ReconEntry::entryId)
            .thenComparing(ReconEntry::side);

    public ReconEntry {
        Objects.requireNonNull(entryId, "entryId must not be null");
        if (entryId.isBlank()) {
            throw new IllegalArgumentException("entryId must not be blank");
        }
        Objects.requireNonNull(side, "side must not be null");
        Objects.requireNonNull(eventTime, "eventTime must not be null");
        Objects.requireNonNull(bookingDate, "bookingDate must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    public static ReconEntry of(
            String entryId, Side side, LocalDate bookingDate, Money amount, Map<String, String> attributes) {
        Objects.requireNonNull(bookingDate, "bookingDate must not be null");
        return new ReconEntry(
                entryId,
                side,
                bookingDate.atStartOfDay(ZoneOffset.UTC).toInstant(),
                bookingDate,
                amount,
                attributes);
    }

    public ReconEntry withAttributes(Map<String, String> newAttributes) {
        return new ReconEntry(entryId, side, eventTime, bookingDate, amount, newAttributes);
    }
}
