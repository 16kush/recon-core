package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RedactorTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 18);

    @Test
    void redactsConfiguredAttributePathsAndPrefixesBeforeSerialization() {
        Redactor redactor = new Redactor(List.of("attributes.iban", "payer", "accountNumber"));
        ReconEntry left = ReconEntry.of(
                "L1",
                Side.LEFT,
                DAY,
                Money.ofMinor(1000L, "EUR"),
                Map.of(
                        "ref", "INV-1",
                        "iban", "DE89370400440532013000",
                        "payer.name", "Alice",
                        "payer.email", "alice@example.com",
                        "channel", "SEPA"));
        ReconEntry right = ReconEntry.of(
                "R1",
                Side.RIGHT,
                DAY,
                Money.ofMinor(1000L, "EUR"),
                Map.of("ref", "INV-1", "accountNumber", "1234567890"));

        ReconEvent.MatchedExact redacted =
                (ReconEvent.MatchedExact) redactor.redact(new ReconEvent.MatchedExact(left, right));

        assertThat(redacted.left().attributes())
                .containsEntry("ref", "INV-1")
                .containsEntry("channel", "SEPA")
                .containsEntry("iban", Redactor.REDACTED_VALUE)
                .containsEntry("payer.name", Redactor.REDACTED_VALUE)
                .containsEntry("payer.email", Redactor.REDACTED_VALUE);
        assertThat(redacted.right().attributes())
                .containsEntry("ref", "INV-1")
                .containsEntry("accountNumber", Redactor.REDACTED_VALUE);
    }

    @Test
    void leavesEntryUntouchedWhenNoPathsMatch() {
        Redactor empty = new Redactor(List.of());
        ReconEntry entry = ReconEntry.of("L1", Side.LEFT, DAY, Money.ofMinor(50L, "USD"), Map.of("ref", "X"));
        assertThat(empty.isNoOp()).isTrue();
        assertThat(empty.redact(entry)).isSameAs(entry);
    }
}
