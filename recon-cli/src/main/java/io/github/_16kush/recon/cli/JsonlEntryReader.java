package io.github._16kush.recon.cli;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github._16kush.recon.core.Money;
import io.github._16kush.recon.core.ReconEntry;
import io.github._16kush.recon.core.Side;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Streaming JSONL reader over reconciliation entries (one JSON object per non-blank line).
 */
public final class JsonlEntryReader implements EntryReader {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final Path path;
    private final Side side;
    private final BufferedReader reader;
    private int lineNumber;
    private ReconEntry nextEntry;
    private boolean finished;

    public JsonlEntryReader(Path path, Side side) throws IOException {
        this.path = path;
        this.side = side;
        this.reader = Files.newBufferedReader(path, StandardCharsets.UTF_8);
        advance();
    }

    @Override
    public boolean hasNext() {
        return nextEntry != null;
    }

    @Override
    public ReconEntry next() {
        if (nextEntry == null) {
            throw new NoSuchElementException();
        }
        ReconEntry current = nextEntry;
        advance();
        return current;
    }

    @Override
    public void close() throws IOException {
        finished = true;
        nextEntry = null;
        reader.close();
    }

    private void advance() {
        if (finished) {
            return;
        }
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (!line.isBlank()) {
                    nextEntry = parseLine(line, lineNumber);
                    return;
                }
            }
            finished = true;
            nextEntry = null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ReconEntry parseLine(String line, int rowLine) throws IOException {
        try {
            JsonNode node = MAPPER.readTree(line);
            if (!node.isObject()) {
                throw new IllegalArgumentException("Expected JSON object");
            }
            String entryId = requiredText(node, "entry_id", "entryId");
            LocalDate bookingDate = LocalDate.parse(requiredText(node, "booking_date", "bookingDate"));
            String currency = requiredText(node, "currency", "currency");

            Money amount;
            JsonNode minorNode = firstPresent(node, "amount_minor", "amountMinor");
            JsonNode decNode = node.get("amount");
            if (minorNode != null && !minorNode.isNull()) {
                if (!minorNode.isIntegralNumber()) {
                    throw new IllegalArgumentException("amount_minor must be an integer");
                }
                amount = Money.ofMinor(minorNode.longValue(), currency);
            } else if (decNode != null && !decNode.isNull()) {
                amount = decNode.isNumber()
                        ? Money.ofDecimal(decNode.decimalValue(), currency)
                        : Money.parse(decNode.asText(), currency);
            } else {
                throw new IllegalArgumentException("Missing 'amount_minor' or 'amount'");
            }

            JsonNode eventTimeNode = firstPresent(node, "event_time", "eventTime");
            Instant eventTime = eventTimeNode != null && !eventTimeNode.isNull()
                    ? Instant.parse(eventTimeNode.asText())
                    : bookingDate.atStartOfDay(ZoneOffset.UTC).toInstant();

            Map<String, String> attrs = new HashMap<>();
            JsonNode attrNode = node.get("attributes");
            if (attrNode != null && attrNode.isObject()) {
                attrNode.properties().forEach(entry -> {
                    if (!entry.getValue().isNull()) {
                        attrs.put(entry.getKey(), entry.getValue().asText());
                    }
                });
            }
            return new ReconEntry(entryId, side, eventTime, bookingDate, amount, attrs);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(path + ":" + rowLine + " invalid JSONL row: " + e.getMessage(), e);
        }
    }

    private static JsonNode firstPresent(JsonNode node, String snake, String camel) {
        JsonNode a = node.get(snake);
        return a != null ? a : node.get(camel);
    }

    private static String requiredText(JsonNode node, String snake, String camel) {
        JsonNode value = firstPresent(node, snake, camel);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            throw new IllegalArgumentException("Missing required field '" + snake + "'");
        }
        return value.asText();
    }
}
