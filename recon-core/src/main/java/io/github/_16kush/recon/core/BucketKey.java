package io.github._16kush.recon.core;

import java.util.List;
import java.util.Map;

/**
 * Collision-free, deterministically ordered key extracted from {@link ReconPolicy#keyFields()}.
 *
 * <p>Uses length-prefixed encoding with distinct tags for missing vs present values so {@code ["a|b", "c"]}
 * never collides with {@code ["a", "b|c"]}, and missing attributes never collide with {@code ""}.
 */
final class BucketKey implements Comparable<BucketKey> {

    private final String encoded;

    private BucketKey(String encoded) {
        this.encoded = encoded;
    }

    static BucketKey extract(ReconEntry entry, List<String> keyFields) {
        Map<String, String> attrs = entry.attributes();
        StringBuilder sb = new StringBuilder(32);
        for (String field : keyFields) {
            String value = resolveField(entry, attrs, field);
            if (value == null) {
                sb.append("0:");
            } else {
                sb.append("1:").append(value.length()).append(':').append(value);
            }
            sb.append(';');
        }
        return new BucketKey(sb.toString());
    }

    private static String resolveField(ReconEntry entry, Map<String, String> attrs, String field) {
        return switch (field) {
            case "entryId" -> entry.entryId();
            case "bookingDate" -> entry.bookingDate().toString();
            case "currency" -> entry.amount().currencyCode();
            default -> attrs.get(field);
        };
    }

    @Override
    public int compareTo(BucketKey other) {
        return encoded.compareTo(other.encoded);
    }

    @Override
    public boolean equals(Object o) {
        return (this == o) || (o instanceof BucketKey other && encoded.equals(other.encoded));
    }

    @Override
    public int hashCode() {
        return encoded.hashCode();
    }

    @Override
    public String toString() {
        return encoded;
    }
}
