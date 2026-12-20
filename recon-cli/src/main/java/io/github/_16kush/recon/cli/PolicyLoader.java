package io.github._16kush.recon.cli;

import io.github._16kush.recon.core.ReconPolicy;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Loads {@link ReconPolicy} from YAML using SnakeYAML's {@link SafeConstructor}.
 */
public final class PolicyLoader {

    private static final Set<String> KNOWN_KEYS = Set.of(
            "keyFields",
            "amountToleranceMinor",
            "valueDateLagDays",
            "maxWindowDuration",
            "maxSplitCardinality",
            "redactionPaths");

    private PolicyLoader() {}

    public static ReconPolicy load(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
            Object raw = yaml.load(in);
            if (!(raw instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Policy YAML must be a mapping: " + path);
            }
            for (Object key : map.keySet()) {
                if (!KNOWN_KEYS.contains(String.valueOf(key))) {
                    throw new IllegalArgumentException("Unknown policy field: " + key);
                }
            }
            List<String> keyFields = readStringList(map.get("keyFields"), "keyFields", true);
            long tolerance = readLong(map.get("amountToleranceMinor"), 0L, "amountToleranceMinor");
            int lagDays = (int) readLong(map.get("valueDateLagDays"), 0L, "valueDateLagDays");
            Duration maxWindow = readDuration(map.get("maxWindowDuration"), Duration.ofDays(2));
            int maxSplit = (int) readLong(
                    map.get("maxSplitCardinality"),
                    ReconPolicy.DEFAULT_MAX_SPLIT_CARDINALITY,
                    "maxSplitCardinality");
            List<String> redactionPaths = readStringList(map.get("redactionPaths"), "redactionPaths", false);
            return new ReconPolicy(keyFields, tolerance, lagDays, maxWindow, maxSplit, redactionPaths);
        }
    }

    private static List<String> readStringList(Object value, String field, boolean required) {
        if (value == null) {
            if (required) {
                throw new IllegalArgumentException("Missing required policy field: " + field);
            }
            return List.of();
        }
        if (!(value instanceof List<?> rawList)) {
            throw new IllegalArgumentException("Policy field '" + field + "' must be a list");
        }
        List<String> out = new ArrayList<>(rawList.size());
        for (Object item : rawList) {
            if (item == null) {
                throw new IllegalArgumentException("Policy field '" + field + "' must not contain null");
            }
            out.add(item.toString());
        }
        return out;
    }

    private static long readLong(Object value, long defaultValue, String field) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        if (value instanceof java.math.BigInteger bi) {
            return bi.longValueExact();
        }
        if (value instanceof Number) {
            throw new IllegalArgumentException("Policy field '" + field + "' must be an integer: " + value);
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Policy field '" + field + "' must be an integer: " + value, e);
        }
    }

    private static Duration readDuration(Object value, Duration defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return Duration.parse(value.toString().trim());
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Policy field 'maxWindowDuration' must be ISO-8601 duration (e.g. PT24H or P2D): " + value, e);
        }
    }
}
