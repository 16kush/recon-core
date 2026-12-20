package io.github._16kush.recon.cli;

import io.github._16kush.recon.core.ReconPolicy;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Deterministic SHA-256 digest helpers for inputs, canonical policy, combined run id, and output.
 */
public final class Digests {

    private static final HexFormat HEX = HexFormat.of();

    private Digests() {}

    public static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", e);
        }
    }

    public static String sha256File(Path path) throws IOException {
        MessageDigest digest = newSha256();
        byte[] buffer = new byte[8192];
        try (InputStream in = new DigestInputStream(Files.newInputStream(path), digest)) {
            while (in.read(buffer) != -1) {
                // Streaming digest update only.
            }
        }
        return HEX.formatHex(digest.digest());
    }

    public static String sha256Policy(ReconPolicy policy) {
        String canonical = String.join(
                "\n",
                "keyFields=" + String.join(",", policy.keyFields()),
                "amountToleranceMinor=" + policy.amountToleranceMinor(),
                "valueDateLagDays=" + policy.valueDateLagDays(),
                "maxWindowDuration=" + policy.maxWindowDuration(),
                "maxSplitCardinality=" + policy.maxSplitCardinality(),
                "redactionPaths=" + String.join(",", policy.redactionPaths()));
        return sha256Text(canonical);
    }

    public static String combine(String leftSha256, String rightSha256, String policySha256) {
        return sha256Text(leftSha256 + ":" + rightSha256 + ":" + policySha256);
    }

    public static String sha256Text(String text) {
        MessageDigest digest = newSha256();
        return HEX.formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    public static String toHex(MessageDigest digest) {
        return HEX.formatHex(digest.digest());
    }
}
