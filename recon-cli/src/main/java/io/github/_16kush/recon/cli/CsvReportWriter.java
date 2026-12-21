package io.github._16kush.recon.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github._16kush.recon.core.ConservationChecker;
import io.github._16kush.recon.core.ReconEntry;
import io.github._16kush.recon.core.ReconEvent;
import io.github._16kush.recon.core.Redactor;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Single-pass streaming CSV report writer with pre-serialization PII redaction.
 */
public final class CsvReportWriter implements ReportWriter {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String HEADER =
            "event_type,currency,delta_minor,is_break,left_entry_ids,right_entry_ids,left_attributes,right_attributes\n";

    private final Redactor redactor;
    private final MessageDigest outputDigest;
    private final OutputStream underlying;
    private final boolean closeUnderlying;
    private final BufferedWriter writer;

    public CsvReportWriter(OutputStream out, boolean closeUnderlying, Redactor redactor) throws IOException {
        this.redactor = redactor;
        this.outputDigest = Digests.newSha256();
        this.underlying = out;
        this.closeUnderlying = closeUnderlying;
        this.writer = new BufferedWriter(
                new OutputStreamWriter(new DigestOutputStream(out, outputDigest), StandardCharsets.UTF_8));
        this.writer.write(HEADER);
    }

    @Override
    public void writeEvent(ReconEvent event) throws IOException {
        ReconEvent safe = redactor.redact(event);
        String leftIds = joinIds(safe.leftEntries());
        String rightIds = joinIds(safe.rightEntries());
        String leftAttrs = formatAttrs(safe.leftEntries());
        String rightAttrs = formatAttrs(safe.rightEntries());

        writer.write(safe.type().name());
        writer.write(',');
        writer.write(safe.currency().getCurrencyCode());
        writer.write(',');
        writer.write(Long.toString(safe.deltaMinor()));
        writer.write(',');
        writer.write(Boolean.toString(safe.isBreak()));
        writer.write(',');
        writer.write(escape(leftIds));
        writer.write(',');
        writer.write(escape(rightIds));
        writer.write(',');
        writer.write(escape(leftAttrs));
        writer.write(',');
        writer.write(escape(rightAttrs));
        writer.write('\n');
    }

    @Override
    public String finish(ConservationChecker.Report report) throws IOException {
        writer.flush();
        return Digests.toHex(outputDigest);
    }

    @Override
    public void close() throws IOException {
        writer.flush();
        if (closeUnderlying) {
            writer.close();
        }
    }

    private static String joinIds(List<ReconEntry> entries) {
        return entries.stream().map(ReconEntry::entryId).collect(Collectors.joining(";"));
    }

    private static String formatAttrs(List<ReconEntry> entries) throws IOException {
        if (entries.isEmpty()) {
            return "";
        }
        List<Map<String, String>> list = entries.stream()
                .map(e -> (Map<String, String>) new TreeMap<>(e.attributes()))
                .toList();
        return MAPPER.writeValueAsString(list);
    }

    static String escape(String value) {
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0 && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
