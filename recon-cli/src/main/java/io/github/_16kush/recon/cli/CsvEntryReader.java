package io.github._16kush.recon.cli;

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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Streaming RFC 4180 CSV reader over reconciliation entries.
 *
 * <p>Required headers: {@code entry_id}, {@code booking_date}, {@code currency}, and either
 * {@code amount_minor} or {@code amount}. Optional: {@code event_time}. Extra columns are kept as
 * entry attributes.
 */
public final class CsvEntryReader implements EntryReader {

    private final Path path;
    private final Side side;
    private final BufferedReader reader;
    private final List<String> headers;
    private final Map<String, Integer> headerIndex;
    private int lineNumber;
    private ReconEntry nextEntry;
    private boolean finished;

    public CsvEntryReader(Path path, Side side) throws IOException {
        this.path = path;
        this.side = side;
        this.reader = Files.newBufferedReader(path, StandardCharsets.UTF_8);
        String headerLine = readNonBlankLine();
        if (headerLine == null) {
            throw new IllegalArgumentException("CSV file is empty: " + path);
        }
        this.headers = parseRow(headerLine, lineNumber);
        this.headerIndex = new HashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i).trim();
            if (headerIndex.put(h, i) != null) {
                throw new IllegalArgumentException("Duplicate CSV header '" + h + "' in " + path);
            }
        }
        requireHeader("entry_id");
        requireHeader("booking_date");
        requireHeader("currency");
        if (!headerIndex.containsKey("amount_minor") && !headerIndex.containsKey("amount")) {
            throw new IllegalArgumentException("CSV must contain 'amount_minor' or 'amount' header: " + path);
        }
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
            String line = readNonBlankLine();
            if (line == null) {
                finished = true;
                nextEntry = null;
                return;
            }
            List<String> fields = parseRow(line, lineNumber);
            if (fields.size() != headers.size()) {
                throw new IllegalArgumentException(
                        path + ":" + lineNumber + " expected " + headers.size() + " columns, got " + fields.size());
            }
            nextEntry = toEntry(fields, lineNumber);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ReconEntry toEntry(List<String> fields, int rowLine) {
        try {
            String entryId = fields.get(headerIndex.get("entry_id")).trim();
            LocalDate bookingDate = LocalDate.parse(fields.get(headerIndex.get("booking_date")).trim());
            String currency = fields.get(headerIndex.get("currency")).trim();

            Money amount;
            Integer minorIdx = headerIndex.get("amount_minor");
            Integer decIdx = headerIndex.get("amount");
            if (minorIdx != null && !fields.get(minorIdx).isBlank()) {
                amount = Money.ofMinor(Long.parseLong(fields.get(minorIdx).trim()), currency);
            } else if (decIdx != null && !fields.get(decIdx).isBlank()) {
                amount = Money.parse(fields.get(decIdx), currency);
            } else {
                throw new IllegalArgumentException("Missing amount value");
            }

            Instant eventTime;
            Integer eventTimeIdx = headerIndex.get("event_time");
            if (eventTimeIdx != null && !fields.get(eventTimeIdx).isBlank()) {
                eventTime = Instant.parse(fields.get(eventTimeIdx).trim());
            } else {
                eventTime = bookingDate.atStartOfDay(ZoneOffset.UTC).toInstant();
            }

            Map<String, String> attrs = new HashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                String h = headers.get(i).trim();
                if (!h.equals("entry_id")
                        && !h.equals("booking_date")
                        && !h.equals("currency")
                        && !h.equals("amount")
                        && !h.equals("amount_minor")
                        && !h.equals("event_time")) {
                    attrs.put(h, fields.get(i));
                }
            }
            return new ReconEntry(entryId, side, eventTime, bookingDate, amount, attrs);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(path + ":" + rowLine + " invalid CSV row: " + e.getMessage(), e);
        }
    }

    private String readNonBlankLine() throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            lineNumber++;
            if (!line.isBlank()) {
                return line;
            }
        }
        return null;
    }

    private void requireHeader(String name) {
        if (!headerIndex.containsKey(name)) {
            throw new IllegalArgumentException("CSV missing required header '" + name + "': " + path);
        }
    }

    static List<String> parseRow(String line, int rowLine) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(c);
                }
            } else if (c == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else if (c == '"') {
                if (current.length() > 0) {
                    throw new IllegalArgumentException("Unexpected quote inside unquoted CSV field at line " + rowLine);
                }
                inQuotes = true;
            } else {
                current.append(c);
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException("Unterminated quoted CSV field at line " + rowLine);
        }
        fields.add(current.toString());
        return fields;
    }
}
