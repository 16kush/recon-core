package io.github._16kush.recon.store;

import io.github._16kush.recon.core.ConservationChecker;
import io.github._16kush.recon.core.ReconEntry;
import io.github._16kush.recon.core.ReconEvent;
import io.github._16kush.recon.core.Redactor;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/**
 * PostgreSQL checkpoint and break store using Flyway migrations.
 *
 * <p>Re-running with an existing {@code runDigest} returns {@link SaveOutcome#SKIPPED_DUPLICATE}
 * atomically via {@code INSERT ... ON CONFLICT (run_digest) DO NOTHING} without duplicating breaks.
 */
public final class JdbcReconStore {

    public enum SaveOutcome {
        SAVED,
        SKIPPED_DUPLICATE
    }

    public record RunRecord(
            String runDigest,
            String status,
            long matchedCount,
            long breakCount,
            boolean conservationOk,
            Instant checkpointEventTime) {}

    private static final String INSERT_RUN = """
            INSERT INTO recon_run (
                run_digest, left_digest, right_digest, policy_digest,
                status, matched_count, break_count, conservation_ok, checkpoint_event_time
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (run_digest) DO NOTHING
            """;

    private static final String INSERT_BREAK = """
            INSERT INTO recon_break (
                run_digest, event_index, event_type, currency, delta_minor, entry_ids, payload
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (run_digest, event_index) DO NOTHING
            """;

    private static final String UPDATE_CHECKPOINT = """
            UPDATE recon_run SET checkpoint_event_time = ? WHERE run_digest = ?
            """;

    private static final String SELECT_RUN = """
            SELECT run_digest, status, matched_count, break_count, conservation_ok, checkpoint_event_time
            FROM recon_run WHERE run_digest = ?
            """;

    private static final String COUNT_BREAKS = """
            SELECT COUNT(*) FROM recon_break WHERE run_digest = ?
            """;

    private final DataSource dataSource;
    private final Redactor redactor;

    public JdbcReconStore(DataSource dataSource, Redactor redactor) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
        this.redactor = Objects.requireNonNull(redactor, "redactor must not be null");
    }

    public void migrate() {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    public SaveOutcome saveRun(
            String runDigest,
            String leftDigest,
            String rightDigest,
            String policyDigest,
            ConservationChecker.Report report,
            Instant checkpointEventTime,
            List<ReconEvent> breakEvents)
            throws SQLException {
        Objects.requireNonNull(runDigest, "runDigest must not be null");
        Objects.requireNonNull(report, "report must not be null");
        Objects.requireNonNull(breakEvents, "breakEvents must not be null");

        String status = !report.ok() ? "ERROR" : (report.breakCount() > 0L ? "BREAKS" : "CLEAN");
        try (Connection conn = dataSource.getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                int inserted;
                try (PreparedStatement ps = conn.prepareStatement(INSERT_RUN)) {
                    ps.setString(1, runDigest);
                    ps.setString(2, leftDigest);
                    ps.setString(3, rightDigest);
                    ps.setString(4, policyDigest);
                    ps.setString(5, status);
                    ps.setLong(6, report.matchedCount());
                    ps.setLong(7, report.breakCount());
                    ps.setBoolean(8, report.ok());
                    if (checkpointEventTime == null) {
                        ps.setNull(9, Types.TIMESTAMP_WITH_TIMEZONE);
                    } else {
                        ps.setTimestamp(9, Timestamp.from(checkpointEventTime));
                    }
                    inserted = ps.executeUpdate();
                }

                if (inserted == 0) {
                    conn.commit();
                    return SaveOutcome.SKIPPED_DUPLICATE;
                }

                try (PreparedStatement ps = conn.prepareStatement(INSERT_BREAK)) {
                    long index = 0L;
                    for (ReconEvent event : breakEvents) {
                        if (!event.isBreak()) {
                            continue;
                        }
                        ReconEvent safe = redactor.redact(event);
                        ps.setString(1, runDigest);
                        ps.setLong(2, index++);
                        ps.setString(3, safe.type().name());
                        ps.setString(4, safe.currency().getCurrencyCode());
                        ps.setLong(5, safe.deltaMinor());
                        ps.setString(6, joinEntryIds(safe));
                        ps.setString(7, formatPayload(safe));
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                conn.commit();
                return SaveOutcome.SAVED;
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }
    }

    public void updateCheckpoint(String runDigest, Instant checkpointEventTime) throws SQLException {
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(UPDATE_CHECKPOINT)) {
            ps.setTimestamp(1, Timestamp.from(Objects.requireNonNull(checkpointEventTime)));
            ps.setString(2, Objects.requireNonNull(runDigest));
            ps.executeUpdate();
        }
    }

    public Optional<RunRecord> findRun(String runDigest) throws SQLException {
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(SELECT_RUN)) {
            ps.setString(1, runDigest);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                Timestamp ts = rs.getTimestamp("checkpoint_event_time");
                return Optional.of(new RunRecord(
                        rs.getString("run_digest"),
                        rs.getString("status"),
                        rs.getLong("matched_count"),
                        rs.getLong("break_count"),
                        rs.getBoolean("conservation_ok"),
                        ts == null ? null : ts.toInstant()));
            }
        }
    }

    public long countBreaks(String runDigest) throws SQLException {
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(COUNT_BREAKS)) {
            ps.setString(1, runDigest);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static String joinEntryIds(ReconEvent event) {
        return Stream.concat(event.leftEntries().stream(), event.rightEntries().stream())
                .map(ReconEntry::entryId)
                .collect(Collectors.joining(","));
    }

    private static String formatPayload(ReconEvent event) {
        StringBuilder sb = new StringBuilder(128);
        sb.append("{\"type\":").append(quote(event.type().name()));
        sb.append(",\"currency\":").append(quote(event.currency().getCurrencyCode()));
        sb.append(",\"deltaMinor\":").append(event.deltaMinor());
        sb.append(",\"left\":").append(formatEntries(event.leftEntries()));
        sb.append(",\"right\":").append(formatEntries(event.rightEntries()));
        sb.append('}');
        return sb.toString();
    }

    private static String formatEntries(List<ReconEntry> entries) {
        return entries.stream()
                .map(e -> "{\"entryId\":" + quote(e.entryId())
                        + ",\"amountMinor\":" + e.amount().minorUnits()
                        + ",\"attributes\":" + formatAttrs(e) + "}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static String formatAttrs(ReconEntry entry) {
        TreeMap<String, String> sorted = new TreeMap<>(entry.attributes());
        return sorted.entrySet().stream()
                .map(e -> quote(e.getKey()) + ":" + quote(e.getValue()))
                .collect(Collectors.joining(",", "{", "}"));
    }

    private static String quote(String s) {
        StringBuilder out = new StringBuilder(s.length() + 2);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
        return out.toString();
    }
}
