# ADR 0002: Keyed, capped subset-sum matching for splits

- Status: Accepted
- Date: 2026-12-29

## Context

Batch bank settlements often collapse multiple payouts into one credit (N:1) or split one ledger transfer into partial legs (1:N), sometimes with a small fee or rounding residual.

Unkeyed subset-sum across an entire stream or day has two severe problems:

1. **False positives:** With enough unrelated entries in the same currency, almost any target amount can be reconstructed from two to four coincidental legs from unrelated counterparties.
2. **Combinatorial cost:** Searching subsets of size `k` across `n` unmatched entries grows as `O(n^k)`. Even `k = 4` over `n = 200` unmatched items creates `64,684,950` combinations, turning a single messy day into a timeout or CPU spike.

## Decision

1. **Key-bucket isolation:** Split matching only runs inside a single `BucketKey` (configured via `policy.keyFields`) and a single ISO 4217 currency partition. Legs from different keys or currencies can never be combined.
2. **Cardinality cap:** `maxSplitCardinality` defaults to `4` and bounds subset sizes to `2..maxSplitCardinality`.
3. **Pass priority:** Exact 1:1 runs first, then exact 1:N and N:1 splits (`delta == 0`), then tolerance 1:1, and finally tolerance 1:N and N:1 splits. Exact splits beat fuzzy tolerance 1:1 matches so a true split is not masked by a nearby wrong leg.
4. **Pruning and deterministic node budget:** `SplitMatcher` uses iterative deepening by `k` with `BigInteger` min/max suffix bounds (handling negative reversal legs safely without overflow) and stops deterministically after `10,000` DFS node visits per anchor. Because candidates are pre-sorted in `ReconEntry.BUCKET_ORDER`, hitting the budget still produces deterministic output.
5. **Explicit residual accounting:** Every split event stores `deltaMinor = sum(left) - sum(right)`. `ConservationChecker` sums `toleranceDelta` across all matched events including 1:N and N:1 splits so the per-currency conservation identity holds unconditionally.

## Tradeoffs

- Legitimate splits whose legs lack a shared key field (or exceed `maxSplitCardinality`) emit explicit breaks for manual investigation instead of risking false auto-matches.
- A deterministic node budget caps tail latency on degenerate key buckets (for example, thousands of entries sharing a blank or catch-all key) at the cost of leaving rare deep combinations unmatched as breaks.

## Consequences

- Worst-case cost per unmatched anchor is bounded regardless of stream size.
- Residual deltas on tolerance splits cannot silently disappear from conservation totals.
