package io.github._16kush.recon.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Redacts configured PII field paths from {@link ReconEvent} entries before report serialization.
 */
public final class Redactor {

    public static final String REDACTED_VALUE = "[REDACTED]";

    private final Set<String> attributePaths;
    private final boolean redactEntryId;

    public Redactor(List<String> redactionPaths) {
        Objects.requireNonNull(redactionPaths, "redactionPaths must not be null");
        this.redactEntryId = redactionPaths.contains("entryId");
        this.attributePaths = redactionPaths.stream()
                .filter(p -> p != null && !p.isBlank() && !p.equals("entryId"))
                .map(p -> p.startsWith("attributes.") ? p.substring("attributes.".length()) : p)
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isNoOp() {
        return !redactEntryId && attributePaths.isEmpty();
    }

    public ReconEntry redact(ReconEntry entry) {
        Objects.requireNonNull(entry, "entry must not be null");
        if (isNoOp()) {
            return entry;
        }
        String entryId = redactEntryId ? REDACTED_VALUE : entry.entryId();
        Map<String, String> attrs = entry.attributes();
        if (!attributePaths.isEmpty() && !attrs.isEmpty()) {
            Map<String, String> copy = null;
            for (var e : attrs.entrySet()) {
                if (shouldRedactAttribute(e.getKey())) {
                    if (copy == null) {
                        copy = new HashMap<>(attrs);
                    }
                    copy.put(e.getKey(), REDACTED_VALUE);
                }
            }
            if (copy != null) {
                attrs = Map.copyOf(copy);
            }
        }
        if (entryId.equals(entry.entryId()) && attrs == entry.attributes()) {
            return entry;
        }
        return new ReconEntry(entryId, entry.side(), entry.eventTime(), entry.bookingDate(), entry.amount(), attrs);
    }

    public ReconEvent redact(ReconEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        if (isNoOp()) {
            return event;
        }
        return switch (event) {
            case ReconEvent.MatchedExact e -> new ReconEvent.MatchedExact(redact(e.left()), redact(e.right()));
            case ReconEvent.MatchedTolerance e ->
                    new ReconEvent.MatchedTolerance(redact(e.left()), redact(e.right()), e.deltaMinor());
            case ReconEvent.MatchedSplitOneToMany e ->
                    new ReconEvent.MatchedSplitOneToMany(redact(e.left()), redactAll(e.rights()), e.deltaMinor());
            case ReconEvent.MatchedSplitManyToOne e ->
                    new ReconEvent.MatchedSplitManyToOne(redactAll(e.lefts()), redact(e.right()), e.deltaMinor());
            case ReconEvent.BreakUnmatchedLeft e -> new ReconEvent.BreakUnmatchedLeft(redact(e.entry()));
            case ReconEvent.BreakUnmatchedRight e -> new ReconEvent.BreakUnmatchedRight(redact(e.entry()));
            case ReconEvent.BreakAmountMismatch e ->
                    new ReconEvent.BreakAmountMismatch(redact(e.left()), redact(e.right()), e.diffMinor());
            case ReconEvent.BreakDuplicateKey e -> new ReconEvent.BreakDuplicateKey(redact(e.entry()));
            case ReconEvent.BreakCurrencyMismatch e ->
                    new ReconEvent.BreakCurrencyMismatch(redact(e.entry()), e.counterpartCurrencies());
            case ReconEvent.BreakLateEvicted e -> new ReconEvent.BreakLateEvicted(redact(e.entry()));
        };
    }

    private List<ReconEntry> redactAll(List<ReconEntry> entries) {
        List<ReconEntry> out = new ArrayList<>(entries.size());
        for (ReconEntry entry : entries) {
            out.add(redact(entry));
        }
        return out;
    }

    private boolean shouldRedactAttribute(String key) {
        if (attributePaths.contains(key)) {
            return true;
        }
        for (String path : attributePaths) {
            if (key.startsWith(path + ".")) {
                return true;
            }
        }
        return false;
    }
}
