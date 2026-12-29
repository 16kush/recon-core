package io.github._16kush.recon.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class ReconCliTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void returnsZeroForCleanRunAndWritesDeterministicDigests() throws Exception {
        Path left = Files.writeString(
                tempDir.resolve("left.csv"),
                """
                entry_id,booking_date,event_time,amount,currency,ref,iban
                L1,2026-12-10,2026-12-10T09:00:00Z,100.00,USD,INV-1,DE89370400440532013000
                L2,2026-12-10,2026-12-10T09:01:00Z,"50.25",USD,INV-2,DE00000000000000000001
                """);
        Path right = Files.writeString(
                tempDir.resolve("right.jsonl"),
                """
                {"entry_id":"R1","booking_date":"2026-12-10","event_time":"2026-12-10T09:00:05Z","amount_minor":10000,"currency":"USD","attributes":{"ref":"INV-1","iban":"DE89370400440532013000"}}
                {"entry_id":"R2","booking_date":"2026-12-10","event_time":"2026-12-10T09:01:05Z","amount":50.25,"currency":"USD","attributes":{"ref":"INV-2"}}
                """);
        Path policy = Files.writeString(
                tempDir.resolve("policy.yaml"),
                """
                keyFields:
                  - ref
                amountToleranceMinor: 0
                valueDateLagDays: 0
                maxWindowDuration: PT1H
                maxSplitCardinality: 4
                redactionPaths:
                  - iban
                """);
        Path out1 = tempDir.resolve("out1.json");
        Path out2 = tempDir.resolve("out2.json");
        Path digest1 = tempDir.resolve("d1.txt");
        Path digest2 = tempDir.resolve("d2.txt");

        int code1 = execute(
                "run", "--left", left.toString(), "--right", right.toString(), "--policy", policy.toString(),
                "--out", out1.toString(), "--digest-out", digest1.toString());
        int code2 = execute(
                "run", "--left", left.toString(), "--right", right.toString(), "--policy", policy.toString(),
                "--out", out2.toString(), "--digest-out", digest2.toString());

        assertThat(code1).isEqualTo(ReconCli.EXIT_CLEAN);
        assertThat(code2).isEqualTo(ReconCli.EXIT_CLEAN);

        String json1 = Files.readString(out1);
        assertThat(json1).doesNotContain("DE89370400440532013000").contains("[REDACTED]");
        assertThat(Files.readString(out2)).isEqualTo(json1);
        assertThat(Files.readString(digest1)).isEqualTo(Files.readString(digest2));

        JsonNode tree = MAPPER.readTree(json1);
        assertThat(tree.get("summary").get("matched").asLong()).isEqualTo(2L);
        assertThat(tree.get("summary").get("breaks").asLong()).isZero();
        assertThat(tree.get("conservation").get("balanced").asBoolean()).isTrue();
        assertThat(tree.get("conservation").get("complete").asBoolean()).isTrue();
        assertThat(Files.readString(digest1)).contains("outputSha256=" + Digests.sha256File(out1));
    }

    @Test
    void returnsTwoWhenBreaksExistAndWritesCsvReport() throws Exception {
        Path left = Files.writeString(
                tempDir.resolve("left.csv"),
                """
                entry_id,booking_date,amount,currency,ref,iban
                L1,2026-12-10,100.00,USD,INV-1,SECRET-IBAN
                L2,2026-12-10,20.00,USD,INV-2,SECRET-IBAN-2
                """);
        Path right = Files.writeString(
                tempDir.resolve("right.csv"),
                """
                entry_id,booking_date,amount,currency,ref
                R1,2026-12-10,99.00,USD,INV-1
                """);
        Path policy = Files.writeString(
                tempDir.resolve("policy.yaml"),
                """
                keyFields: [ref]
                amountToleranceMinor: 0
                maxWindowDuration: P2D
                redactionPaths: [iban]
                """);
        Path outCsv = tempDir.resolve("report.csv");

        int code = execute(
                "run", "--left", left.toString(), "--right", right.toString(), "--policy", policy.toString(),
                "--format", "csv", "--out", outCsv.toString());

        assertThat(code).isEqualTo(ReconCli.EXIT_BREAKS);
        String csv = Files.readString(outCsv);
        assertThat(csv)
                .startsWith("event_type,currency,delta_minor,is_break,")
                .contains("BREAK_AMOUNT_MISMATCH,USD,100,true,L1,R1")
                .contains("BREAK_UNMATCHED_LEFT,USD,0,true,L2,")
                .doesNotContain("SECRET-IBAN")
                .contains("[REDACTED]");
    }

    @Test
    void returnsOneOnInvalidPolicyOrMissingFile() throws Exception {
        Path badPolicy = Files.writeString(
                tempDir.resolve("bad.yaml"),
                """
                keyFields: [ref]
                unknownOption: true
                """);
        Path left = Files.writeString(tempDir.resolve("left.csv"), "entry_id,booking_date,amount,currency,ref\n");
        Path right = Files.writeString(tempDir.resolve("right.csv"), "entry_id,booking_date,amount,currency,ref\n");

        assertThat(execute(
                "run", "--left", left.toString(), "--right", right.toString(), "--policy", badPolicy.toString()))
                .isEqualTo(ReconCli.EXIT_ERROR);

        assertThat(execute(
                "run", "--left", tempDir.resolve("missing.csv").toString(),
                "--right", right.toString(), "--policy", badPolicy.toString()))
                .isEqualTo(ReconCli.EXIT_ERROR);
    }

    @Test
    void rejectsFractionalToleranceInYaml() throws Exception {
        Path badTol = Files.writeString(
                tempDir.resolve("bad-tol.yaml"),
                """
                keyFields: [ref]
                amountToleranceMinor: 1.5
                """);
        assertThatThrownBy(() -> PolicyLoader.load(badTol))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("integer");
    }

    private static int execute(String... args) {
        PrintStream originalErr = System.err;
        System.setErr(new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
        try {
            return new CommandLine(new ReconCli()).execute(args);
        } finally {
            System.setErr(originalErr);
        }
    }
}
