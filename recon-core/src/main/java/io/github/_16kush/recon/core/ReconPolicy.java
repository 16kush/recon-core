package io.github._16kush.recon.core;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Matching, windowing, and redaction policy for a reconciliation run.
 */
public record ReconPolicy(
        List<String> keyFields,
        long amountToleranceMinor,
        int valueDateLagDays,
        Duration maxWindowDuration,
        int maxSplitCardinality,
        List<String> redactionPaths) {

    public static final int DEFAULT_MAX_SPLIT_CARDINALITY = 4;

    public ReconPolicy {
        Objects.requireNonNull(keyFields, "keyFields must not be null");
        keyFields = List.copyOf(keyFields);
        if (keyFields.isEmpty()) {
            throw new IllegalArgumentException("keyFields must not be empty");
        }
        if (keyFields.stream().anyMatch(k -> k == null || k.isBlank())) {
            throw new IllegalArgumentException("keyFields entries must not be blank");
        }
        if (amountToleranceMinor < 0L) {
            throw new IllegalArgumentException("amountToleranceMinor must be >= 0");
        }
        if (valueDateLagDays < 0) {
            throw new IllegalArgumentException("valueDateLagDays must be >= 0");
        }
        Objects.requireNonNull(maxWindowDuration, "maxWindowDuration must not be null");
        if (maxWindowDuration.isNegative()) {
            throw new IllegalArgumentException("maxWindowDuration must be >= 0");
        }
        if (maxSplitCardinality < 1) {
            throw new IllegalArgumentException("maxSplitCardinality must be >= 1");
        }
        redactionPaths = redactionPaths == null ? List.of() : List.copyOf(redactionPaths);
    }

    public static ReconPolicy exact(List<String> keyFields, Duration maxWindowDuration) {
        return new ReconPolicy(keyFields, 0L, 0, maxWindowDuration, DEFAULT_MAX_SPLIT_CARDINALITY, List.of());
    }

    public static ReconPolicy defaults(List<String> keyFields) {
        return new ReconPolicy(
                keyFields, 0L, 0, Duration.ofDays(2), DEFAULT_MAX_SPLIT_CARDINALITY, List.of());
    }
}
