# ADR 0001: Watermark-close bucket matching over eager matching

- Status: Accepted
- Date: 2026-12-29

## Context

Two-stream financial reconciliation receives records from independent systems (for example, an internal ledger and a bank settlement feed) whose arrival order can shift across retries, network partitions, or parallel partitions.

An eager matcher tries to pair each record as soon as it arrives. With exact 1:1 keys that is mostly harmless, because only one partner has the exact same key and amount. Once tolerances, value-date lags, duplicate entries, or 1:N / N:1 splits are enabled, eager matching becomes order-dependent:

- If `L1 = 100` arrives before `R1 = 98` (within tolerance `5`) and `R2 = 100` (exact) arrives slightly later, an eager matcher consumes `L1` against `R1` and leaves `R2` as an unmatched break. Replaying the same two files in a different order pairs `L1` with `R2` and leaves `R1` unmatched.
- If `L1 = 100` arrives before `R1 = 60`, `R2 = 40`, and `R3 = 99`, the emitted split vs tolerance decision depends on which right-hand record hit the matcher first.

## Decision

Buffer incoming entries in an event-time `WatermarkWindow` grouped by length-prefixed `BucketKey`. Do not match a bucket until the event-time watermark (`maxEventTimeSeen - maxWindowDuration`) advances strictly past the bucket's latest `eventTime`, or when the stream closes.

At close time:

1. Sort the bucket by canonical `ReconEntry.BUCKET_ORDER`: `(bookingDate, entryId, side, eventTime, currencyCode, minorUnits, sortedAttributes)`.
2. Extract duplicate `(side, entryId)` entries as `BREAK_DUPLICATE_KEY` before matching.
3. Partition strictly by ISO 4217 currency code and run deterministic passes (exact 1:1, exact splits, tolerance 1:1, tolerance splits).
4. Emit expired buckets in deterministic `(maxEventTime, bucketKey)` order and remove them from heap immediately.

Entries arriving with `eventTime < watermark` are never silently dropped or merged into closed state; they emit `BREAK_LATE_EVICTED`.

## Tradeoffs

- Longer `maxWindowDuration` reduces false `BREAK_LATE_EVICTED` breaks at the cost of higher heap usage (`O(windowSize)`) and delayed bucket close.
- Shorter `maxWindowDuration` keeps heap tightly bounded and lowers latency, at the cost of more late-evicted breaks when one feed lags behind the other.
- Duplicate-`entryId` detection is scoped to the active bucket so memory stays bounded to the open window rather than growing with total stream length.

## Consequences

- Inside any watermark window, arbitrary permutations of input arrival order produce byte-identical event lists, enforced continuously by `jqwik` property tests in `ReconPropertiesTest`.
- Every closed bucket is immediately eligible for GC, keeping long streams inside `-Xmx256m`.
