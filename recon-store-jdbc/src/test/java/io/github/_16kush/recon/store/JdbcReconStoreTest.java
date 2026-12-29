package io.github._16kush.recon.store;

import static org.assertj.core.api.Assertions.assertThat;

import io.github._16kush.recon.core.ConservationChecker;
import io.github._16kush.recon.core.Money;
import io.github._16kush.recon.core.ReconEngine;
import io.github._16kush.recon.core.ReconEntry;
import io.github._16kush.recon.core.ReconEvent;
import io.github._16kush.recon.core.ReconPolicy;
import io.github._16kush.recon.core.Redactor;
import io.github._16kush.recon.core.Side;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Tag("docker")
class JdbcReconStoreTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    private static DataSource dataSource;

    @BeforeAll
    static void start() {
        POSTGRES.start();
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        dataSource = ds;
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @Test
    void rerunningSameRunDigestSkipsWithoutDuplicateBreaksAndRedactsPayload() throws Exception {
        JdbcReconStore store = new JdbcReconStore(dataSource, new Redactor(List.of("iban")));
        store.migrate();

        LocalDate day = LocalDate.of(2026, 12, 24);
        ReconEntry l1 = ReconEntry.of(
                "L1", Side.LEFT, day, Money.ofMinor(1000L, "USD"), Map.of("ref", "A", "iban", "DE89370400440532013000"));
        ReconEntry l2 = ReconEntry.of(
                "L2", Side.LEFT, day, Money.ofMinor(500L, "USD"), Map.of("ref", "B", "iban", "DE00000000000000000002"));
        ReconEntry r1 = ReconEntry.of("R1", Side.RIGHT, day, Money.ofMinor(1000L, "USD"), Map.of("ref", "A"));

        List<ReconEvent> events = new ArrayList<>();
        ConservationChecker.Report report = ReconEngine.reconcile(
                List.of(l1, l2).stream(),
                List.of(r1).stream(),
                ReconPolicy.exact(List.of("ref"), Duration.ofDays(1)),
                events::add);

        Instant checkpoint = Instant.parse("2026-12-24T12:00:00Z");
        String runDigest = "a".repeat(64);
        String otherDigest = "b".repeat(64);

        JdbcReconStore.SaveOutcome first = store.saveRun(
                runDigest, "1".repeat(64), "2".repeat(64), "3".repeat(64), report, checkpoint, events);
        JdbcReconStore.SaveOutcome rerun = store.saveRun(
                runDigest, "1".repeat(64), "2".repeat(64), "3".repeat(64), report, checkpoint, events);
        JdbcReconStore.SaveOutcome secondRun = store.saveRun(
                otherDigest, "4".repeat(64), "2".repeat(64), "3".repeat(64), report, checkpoint, events);

        assertThat(first).isEqualTo(JdbcReconStore.SaveOutcome.SAVED);
        assertThat(rerun).isEqualTo(JdbcReconStore.SaveOutcome.SKIPPED_DUPLICATE);
        assertThat(secondRun).isEqualTo(JdbcReconStore.SaveOutcome.SAVED);

        assertThat(store.countBreaks(runDigest)).isEqualTo(1L);
        assertThat(store.countBreaks(otherDigest)).isEqualTo(1L);

        JdbcReconStore.RunRecord loaded = store.findRun(runDigest).orElseThrow();
        assertThat(loaded.status()).isEqualTo("BREAKS");
        assertThat(loaded.matchedCount()).isEqualTo(1L);
        assertThat(loaded.breakCount()).isEqualTo(1L);
        assertThat(loaded.conservationOk()).isTrue();
        assertThat(loaded.checkpointEventTime()).isEqualTo(checkpoint);

        Instant advanced = checkpoint.plusSeconds(3600);
        store.updateCheckpoint(runDigest, advanced);
        assertThat(store.findRun(runDigest).orElseThrow().checkpointEventTime()).isEqualTo(advanced);

        try (Connection c = dataSource.getConnection();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT payload FROM recon_break WHERE run_digest = '" + runDigest + "'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).doesNotContain("DE00000000000000000002").contains("[REDACTED]");
        }
    }
}
