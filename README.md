# recon-core

A pure Java 21 streaming two-stream reconciliation library and CLI. It matches two streams of financial entries inside bounded event-time windows and closes each key bucket at the watermark so results stay deterministic regardless of arrival order inside the window.

Status: skeleton.

## Inputs

- Two `Stream<ReconEntry>` streams (CSV and JSONL readers planned in `recon-cli`). Amounts use exact ISO 4217 minor units (`long`) or scaled `BigDecimal` with `RoundingMode.HALF_EVEN` — no `float` or `double`.
- A policy: `keyFields`, `amountToleranceMinor`, `valueDateLagDays`, `maxWindowDuration`, `maxSplitCardinality` (default `4`), and optional PII redaction paths.

## Outputs

- Streaming sealed `ReconEvent` values: `MATCHED_EXACT`, `MATCHED_TOLERANCE`, `MATCHED_SPLIT_1_TO_N`, `MATCHED_SPLIT_N_TO_1`, `BREAK_UNMATCHED_LEFT`, `BREAK_UNMATCHED_RIGHT`, `BREAK_AMOUNT_MISMATCH`, `BREAK_DUPLICATE_KEY`, `BREAK_CURRENCY_MISMATCH`, `BREAK_LATE_EVICTED`.
- Per-currency conservation check: `sum(L) - sum(R) == sum(toleranceDelta) + sum(unmatchedL) - sum(unmatchedR)`, including residual deltas on 1:N and N:1 splits.

## Non-goals

- Zero Spring dependency in `recon-core`.
- No FX conversion or cross-currency netting.
- No unkeyed subset-sum matching.
- No `camt.053` reader, disk spill, or GraalVM native image in MVP.

## Build

Java 21 and Maven. `mvn verify`.

## Credits

Uses JUnit 5, jqwik, AssertJ, and JMH.

## Licence

MIT
