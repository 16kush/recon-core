package io.github._16kush.recon.cli;

import com.fasterxml.jackson.core.JsonEncoding;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import io.github._16kush.recon.core.ConservationChecker;
import io.github._16kush.recon.core.ReconEntry;
import io.github._16kush.recon.core.ReconEvent;
import io.github._16kush.recon.core.Redactor;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Single-pass streaming JSON report writer with pre-serialization PII redaction.
 */
public final class JsonReportWriter implements ReportWriter {

    private static final JsonFactory JSON_FACTORY = new JsonFactory();

    private final Redactor redactor;
    private final MessageDigest outputDigest;
    private final OutputStream underlying;
    private final boolean closeUnderlying;
    private final JsonGenerator gen;
    private boolean finished;

    public JsonReportWriter(
            OutputStream out,
            boolean closeUnderlying,
            Redactor redactor,
            String leftDigest,
            String rightDigest,
            String policyDigest,
            String runDigest)
            throws IOException {
        this.redactor = redactor;
        this.outputDigest = Digests.newSha256();
        this.underlying = out;
        this.closeUnderlying = closeUnderlying;
        DigestOutputStream digestStream = new DigestOutputStream(out, outputDigest);
        this.gen = JSON_FACTORY.createGenerator(digestStream, JsonEncoding.UTF8);
        this.gen.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);

        gen.writeStartObject();
        gen.writeObjectFieldStart("digest");
        gen.writeStringField("leftSha256", leftDigest);
        gen.writeStringField("rightSha256", rightDigest);
        gen.writeStringField("policySha256", policyDigest);
        gen.writeStringField("runDigest", runDigest);
        gen.writeEndObject();
        gen.writeArrayFieldStart("events");
    }

    @Override
    public void writeEvent(ReconEvent event) throws IOException {
        ReconEvent safe = redactor.redact(event);
        gen.writeStartObject();
        gen.writeStringField("type", safe.type().name());
        gen.writeStringField("currency", safe.currency().getCurrencyCode());
        gen.writeNumberField("deltaMinor", safe.deltaMinor());
        gen.writeBooleanField("isBreak", safe.isBreak());
        if (safe instanceof ReconEvent.BreakCurrencyMismatch cm) {
            gen.writeArrayFieldStart("counterpartCurrencies");
            for (String code : cm.counterpartCurrencies()) {
                gen.writeString(code);
            }
            gen.writeEndArray();
        }
        writeEntriesField("left", safe.leftEntries());
        writeEntriesField("right", safe.rightEntries());
        gen.writeEndObject();
    }

    @Override
    public String finish(ConservationChecker.Report report) throws IOException {
        if (finished) {
            return Digests.toHex(outputDigest);
        }
        finished = true;
        gen.writeEndArray();

        gen.writeObjectFieldStart("summary");
        gen.writeNumberField("matched", report.matchedCount());
        gen.writeNumberField("breaks", report.breakCount());
        gen.writeObjectFieldStart("byEventType");
        for (var e : report.eventCounts().entrySet()) {
            gen.writeNumberField(e.getKey().name(), e.getValue());
        }
        gen.writeEndObject();
        gen.writeEndObject();

        gen.writeObjectFieldStart("conservation");
        gen.writeBooleanField("balanced", report.balanced());
        gen.writeBooleanField("complete", report.complete());
        gen.writeObjectFieldStart("byCurrency");
        for (var entry : report.byCurrency().entrySet()) {
            ConservationChecker.CurrencyTotals t = entry.getValue();
            gen.writeObjectFieldStart(entry.getKey());
            gen.writeStringField("inputLeft", t.inputLeft().toString());
            gen.writeStringField("inputRight", t.inputRight().toString());
            gen.writeStringField("toleranceDelta", t.toleranceDelta().toString());
            gen.writeStringField("unmatchedLeft", t.unmatchedLeft().toString());
            gen.writeStringField("unmatchedRight", t.unmatchedRight().toString());
            gen.writeNumberField("inputLeftCount", t.inputLeftCount());
            gen.writeNumberField("inputRightCount", t.inputRightCount());
            gen.writeNumberField("eventLeftCount", t.eventLeftCount());
            gen.writeNumberField("eventRightCount", t.eventRightCount());
            gen.writeBooleanField("conserved", t.isConserved());
            gen.writeBooleanField("complete", t.isComplete());
            gen.writeEndObject();
        }
        gen.writeEndObject();
        gen.writeEndObject();

        gen.writeEndObject();
        gen.writeRaw('\n');
        gen.flush();
        return Digests.toHex(outputDigest);
    }

    @Override
    public void close() throws IOException {
        gen.close();
        if (closeUnderlying) {
            underlying.close();
        }
    }

    private void writeEntriesField(String fieldName, List<ReconEntry> entries) throws IOException {
        gen.writeArrayFieldStart(fieldName);
        for (ReconEntry entry : entries) {
            gen.writeStartObject();
            gen.writeStringField("entryId", entry.entryId());
            gen.writeStringField("bookingDate", entry.bookingDate().toString());
            gen.writeStringField("eventTime", entry.eventTime().toString());
            gen.writeNumberField("amountMinor", entry.amount().minorUnits());
            gen.writeStringField("amount", entry.amount().toPlainString());
            gen.writeStringField("currency", entry.amount().currencyCode());
            if (!entry.attributes().isEmpty()) {
                gen.writeObjectFieldStart("attributes");
                Map<String, String> sorted = new TreeMap<>(entry.attributes());
                for (var attr : sorted.entrySet()) {
                    gen.writeStringField(attr.getKey(), attr.getValue());
                }
                gen.writeEndObject();
            }
            gen.writeEndObject();
        }
        gen.writeEndArray();
    }
}
