package io.github._16kush.recon.cli;

import io.github._16kush.recon.core.ConservationChecker;
import io.github._16kush.recon.core.ReconEvent;
import java.io.Closeable;
import java.io.IOException;
import java.util.Locale;

/**
 * Streaming report writer that redacts events before serializing and computes output SHA-256 on the
 * fly without buffering events in memory.
 */
public interface ReportWriter extends Closeable {

    enum Format {
        JSON,
        CSV;

        public static Format parse(String text) {
            return Format.valueOf(text.trim().toUpperCase(Locale.ROOT));
        }
    }

    void writeEvent(ReconEvent event) throws IOException;

    /**
     * Finalizes the report and returns the SHA-256 hex digest of the emitted bytes.
     */
    String finish(ConservationChecker.Report report) throws IOException;
}
