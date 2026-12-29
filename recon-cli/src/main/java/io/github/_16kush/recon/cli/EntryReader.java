package io.github._16kush.recon.cli;

import io.github._16kush.recon.core.ReconEntry;
import java.io.Closeable;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;

/**
 * Streaming reader over a single reconciliation input file.
 */
public interface EntryReader extends Iterator<ReconEntry>, Closeable {

    enum Format {
        CSV,
        JSONL;

        public static Format detect(Path path) {
            String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
            if (name.endsWith(".jsonl") || name.endsWith(".ndjson")) {
                return JSONL;
            }
            if (name.endsWith(".csv")) {
                return CSV;
            }
            throw new IllegalArgumentException("Cannot detect input format from extension: " + path);
        }

        public static Format parse(String text) {
            return Format.valueOf(text.trim().toUpperCase(Locale.ROOT));
        }
    }
}
