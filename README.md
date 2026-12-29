# recon-core

A pure Java 21 streaming two-stream reconciliation library and CLI. It buffers entries inside a bounded event-time window, closes each key bucket at the watermark, sorts the bucket canonically, and runs exact, tolerance, and capped 1:N / N:1 split matching so arrival order inside the window cannot change the result.

## Modules

- `recon-core`: `Money`, `ReconEntry`, `ReconPolicy`, sealed `ReconEvent`, `WatermarkWindow`, `BucketMatcher`, `SplitMatcher`, `ConservationChecker`, `Redactor`, `ReconEngine`. Zero runtime dependencies.
- `recon-cli`: Picocli CLI (`recon run`), streaming CSV/JSONL readers, SnakeYAML `SafeConstructor` policy loader, pre-serialization PII redaction, streaming JSON/CSV reports, SHA-256 input/policy/run/output digests, Dockerfile.
- `recon-store-jdbc`: PostgreSQL + Flyway (2 tables: `recon_run`, `recon_break`) checkpoint and break store with atomic `ON CONFLICT (run_digest) DO NOTHING` idempotency.
- `recon-otel`: Micrometer and OpenTelemetry `Meter` event recorders (`recon.events`, `recon.matched`, `recon.breaks`, `recon.late_evicted`).
- `recon-bench`: JMH benchmark streaming 1,000,000 synthetic entries under `-Xmx256m`.

## Invariants

1. **Per-currency conservation:** `sum(L) - sum(R) == sum(toleranceDelta) + sum(unmatchedL) - sum(unmatchedR)`, where `toleranceDelta = sum(matchedL) - sum(matchedR)` includes residual deltas from 1:N and N:1 splits, and every break type (unmatched, amount mismatch, duplicate key, currency mismatch, late evicted) counts into `unmatchedL` / `unmatchedR`.
2. **Completeness:** every input entry appears in exactly one emitted `ReconEvent`.
3. **Watermark-close determinism:** inside any watermark window, buckets are sorted by `(bookingDate, entryId, side, eventTime, currencyCode, minorUnits, sortedAttributes)` before matching, so arrival-order permutations produce identical events.
4. **Bounded memory:** `O(windowSize)` heap via event-time eviction; late arrivals strictly before the watermark emit `BREAK_LATE_EVICTED`.
5. **Strict currency isolation & capped splits:** entries are never netted across currencies, and subset-sum runs only inside a key bucket and currency partition with `maxSplitCardinality` (default `4`) and a deterministic DFS node budget.
6. **Pre-serialization redaction:** configured `redactionPaths` mask entry attributes (and optionally `entryId`) before writing JSON, CSV, or database break payloads.

## Inputs and outputs

- Inputs: CSV (`entry_id,booking_date,currency,amount|amount_minor[,event_time,<attrs>]`) or JSONL streams, plus a YAML policy (`keyFields`, `amountToleranceMinor`, `valueDateLagDays`, `maxWindowDuration`, `maxSplitCardinality`, `redactionPaths`). Amounts use ISO 4217 minor units (`long`) or scaled `BigDecimal` with `RoundingMode.HALF_EVEN` — no `float` or `double`.
- Outputs: sealed `ReconEvent` stream (`MATCHED_EXACT`, `MATCHED_TOLERANCE`, `MATCHED_SPLIT_1_TO_N`, `MATCHED_SPLIT_N_TO_1`, `BREAK_UNMATCHED_LEFT`, `BREAK_UNMATCHED_RIGHT`, `BREAK_AMOUNT_MISMATCH`, `BREAK_DUPLICATE_KEY`, `BREAK_CURRENCY_MISMATCH`, `BREAK_LATE_EVICTED`), JSON/CSV report, SHA-256 digests (`leftSha256`, `rightSha256`, `policySha256`, `runDigest`, `outputSha256`).
- CLI exit codes: `0` clean, `2` breaks found (conserved), `1` error (invalid inputs/policy/I/O or failed conservation).

## Usage

```bash
mvn verify
java -jar recon-cli/target/recon-cli.jar run \
  --left ledger.csv \
  --right bank.jsonl \
  --policy policy.yaml \
  --format json \
  --out report.json \
  --digest-out digests.txt
```

Integration tests (PostgreSQL via Testcontainers, needs Docker):

```bash
mvn -Pit verify
```

Docker image:

```bash
docker build -t recon-cli .
docker run --rm -v "$PWD:/data:ro" recon-cli run \
  --left /data/left.csv --right /data/right.csv --policy /data/policy.yaml
```

## JMH benchmark (1M synthetic entries, `-Xmx256m`)

Captured on:
- CPU: 11th Gen Intel Core i5-1145G7 @ 2.60GHz (4 cores / 8 threads)
- JVM: OpenJDK `21.0.13.1+2-1-24.04.1-Ubuntu`
- Flags: `java -Xmx256m -XX:+UseG1GC -jar recon-bench/target/benchmarks.jar -prof gc`
- JMH 1.37, 1 fork, 2 warmup iterations (1 s), 5 measurement iterations (1 s), 1 thread, `pairsPerRun=500000` (500k left + 500k right streamed on the fly, 10-minute watermark window, alternating USD/INR). Generator allocation is included in the measurement.

| Benchmark | Score (ms/op) | Throughput (~entries/s) | Alloc (B/op) | GC count (5 iters) | GC time (5 iters) |
| --- | ---: | ---: | ---: | ---: | ---: |
| `reconcileExactStreaming` | 664.196 ± 93.359 | ~1.51M | 1,436,263,477 | 96 | 320 ms |
| `reconcileToleranceAndSplitsStreaming` | 771.119 ± 203.826 | ~1.30M | 1,706,014,818 | 114 | 314 ms |

## Design notes

- [ADR 0001: Watermark-close bucket matching over eager matching](docs/adr/0001-watermark-close-bucket-matching.md)
- [ADR 0002: Keyed, capped subset-sum matching for splits](docs/adr/0002-keyed-capped-split-matching.md)

## Non-goals

- Zero Spring dependency in `recon-core`.
- No FX conversion or cross-currency netting.
- No unkeyed subset-sum matching.
- No `camt.053` reader, disk spill (SQLite/RocksDB), or GraalVM native binary in MVP.

## Credits

Uses JUnit 5, jqwik, AssertJ, Picocli, Jackson, SnakeYAML, Flyway, PostgreSQL JDBC, Testcontainers, Micrometer, OpenTelemetry API, and JMH.

## Licence

MIT
