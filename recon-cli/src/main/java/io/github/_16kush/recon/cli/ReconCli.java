package io.github._16kush.recon.cli;

import io.github._16kush.recon.core.ConservationChecker;
import io.github._16kush.recon.core.ReconEngine;
import io.github._16kush.recon.core.ReconPolicy;
import io.github._16kush.recon.core.Redactor;
import io.github._16kush.recon.core.Side;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Picocli entry point for {@code recon-cli}.
 *
 * <p>Exit codes: {@code 0} clean (zero breaks, conserved), {@code 2} breaks found (conserved),
 * {@code 1} error (invalid args/inputs/policy or conservation failure).
 */
@Command(
        name = "recon",
        mixinStandardHelpOptions = true,
        version = "0.1.0",
        description = "Streaming two-stream financial reconciliation CLI.",
        subcommands = ReconCli.RunCommand.class)
public final class ReconCli {

    public static final int EXIT_CLEAN = 0;
    public static final int EXIT_ERROR = 1;
    public static final int EXIT_BREAKS = 2;

    public static void main(String[] args) {
        int code = new CommandLine(new ReconCli()).execute(args);
        System.exit(code);
    }

    @Command(
            name = "run",
            mixinStandardHelpOptions = true,
            description = "Reconcile two streaming CSV/JSONL inputs under a YAML policy.")
    public static final class RunCommand implements Callable<Integer> {

        @Option(names = "--left", required = true, description = "Path to the left input file.")
        private Path left;

        @Option(names = "--right", required = true, description = "Path to the right input file.")
        private Path right;

        @Option(names = "--policy", required = true, description = "Path to the YAML policy file.")
        private Path policyPath;

        @Option(names = "--left-format", description = "Input format for --left: csv or jsonl.")
        private String leftFormat;

        @Option(names = "--right-format", description = "Input format for --right: csv or jsonl.")
        private String rightFormat;

        @Option(names = "--format", defaultValue = "json", description = "Report format: json or csv.")
        private String reportFormat;

        @Option(names = "--out", description = "Output report path (defaults to stdout).")
        private Path outPath;

        @Option(names = "--digest-out", description = "Optional path to write SHA-256 digests.")
        private Path digestOutPath;

        @Override
        public Integer call() {
            try {
                ReconPolicy policy = PolicyLoader.load(policyPath);
                EntryReader.Format lFmt = leftFormat != null
                        ? EntryReader.Format.parse(leftFormat)
                        : EntryReader.Format.detect(left);
                EntryReader.Format rFmt = rightFormat != null
                        ? EntryReader.Format.parse(rightFormat)
                        : EntryReader.Format.detect(right);
                ReportWriter.Format outFmt = ReportWriter.Format.parse(reportFormat);

                String leftDigest = Digests.sha256File(left);
                String rightDigest = Digests.sha256File(right);
                String policyDigest = Digests.sha256Policy(policy);
                String runDigest = Digests.combine(leftDigest, rightDigest, policyDigest);

                Redactor redactor = new Redactor(policy.redactionPaths());
                boolean closeOut = outPath != null;
                OutputStream out = closeOut ? Files.newOutputStream(outPath) : System.out;

                String outputDigest;
                ConservationChecker.Report report;
                try (EntryReader leftReader = openReader(left, Side.LEFT, lFmt);
                        EntryReader rightReader = openReader(right, Side.RIGHT, rFmt);
                        ReportWriter writer = openWriter(
                                out, closeOut, outFmt, redactor, leftDigest, rightDigest, policyDigest, runDigest)) {
                    report = ReconEngine.reconcile(leftReader, rightReader, policy, event -> {
                        try {
                            writer.writeEvent(event);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    });
                    outputDigest = writer.finish(report);
                }

                String summaryLine = String.format(
                        "runDigest=%s outputSha256=%s matched=%d breaks=%d balanced=%s complete=%s",
                        runDigest,
                        outputDigest,
                        report.matchedCount(),
                        report.breakCount(),
                        report.balanced(),
                        report.complete());
                if (digestOutPath != null) {
                    String digestText = String.join(
                            "\n",
                            "leftSha256=" + leftDigest,
                            "rightSha256=" + rightDigest,
                            "policySha256=" + policyDigest,
                            "runDigest=" + runDigest,
                            "outputSha256=" + outputDigest,
                            "");
                    Files.writeString(digestOutPath, digestText, StandardCharsets.UTF_8);
                }
                System.err.println(summaryLine);

                if (!report.ok()) {
                    System.err.println("ERROR: conservation or completeness check failed");
                    return EXIT_ERROR;
                }
                return report.breakCount() > 0L ? EXIT_BREAKS : EXIT_CLEAN;
            } catch (Exception e) {
                System.err.println("ERROR: " + e.getMessage());
                return EXIT_ERROR;
            }
        }

        private static EntryReader openReader(Path path, Side side, EntryReader.Format format) throws IOException {
            return switch (format) {
                case CSV -> new CsvEntryReader(path, side);
                case JSONL -> new JsonlEntryReader(path, side);
            };
        }

        private static ReportWriter openWriter(
                OutputStream out,
                boolean closeOut,
                ReportWriter.Format format,
                Redactor redactor,
                String leftDigest,
                String rightDigest,
                String policyDigest,
                String runDigest)
                throws IOException {
            return switch (format) {
                case JSON -> new JsonReportWriter(
                        out, closeOut, redactor, leftDigest, rightDigest, policyDigest, runDigest);
                case CSV -> new CsvReportWriter(out, closeOut, redactor);
            };
        }
    }
}
