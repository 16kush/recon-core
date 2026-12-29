package io.github._16kush.recon.core;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;

/**
 * Deterministic capped subset-sum matcher for 1:N and N:1 splits inside a single key bucket and
 * currency partition.
 *
 * <p>Searches subset sizes {@code 2..maxSplitCardinality} in canonical {@link ReconEntry#BUCKET_ORDER}
 * with min/max suffix pruning and a deterministic node budget so adversarial buckets cannot explode
 * latency or depend on arrival order.
 */
final class SplitMatcher {

    static final int MAX_SEARCH_NODES = 10_000;

    private SplitMatcher() {}

    record Match(int[] candidatePositions, long signedDiffFromTarget) {}

    /**
     * Finds the best subset of {@code candidates} matching {@code targetMinor} within
     * {@code toleranceMinor}.
     *
     * <p>Returns {@code signedDiffFromTarget = sum(subset) - targetMinor}. Callers negate it for
     * 1:N matches so {@code deltaMinor} always equals {@code sum(left) - sum(right)}.
     */
    static Match findBest(
            long targetMinor,
            List<ReconEntry> candidates,
            long toleranceMinor,
            int maxSplitCardinality) {
        int n = candidates.size();
        int maxK = Math.min(maxSplitCardinality, n);
        if (maxK < 2) {
            return null;
        }

        BigInteger[] values = new BigInteger[n];
        for (int i = 0; i < n; i++) {
            values[i] = BigInteger.valueOf(candidates.get(i).amount().minorUnits());
        }

        BigInteger[] suffixMin = new BigInteger[n];
        BigInteger[] suffixMax = new BigInteger[n];
        suffixMin[n - 1] = values[n - 1];
        suffixMax[n - 1] = values[n - 1];
        for (int i = n - 2; i >= 0; i--) {
            suffixMin[i] = values[i].min(suffixMin[i + 1]);
            suffixMax[i] = values[i].max(suffixMax[i + 1]);
        }

        BigInteger target = BigInteger.valueOf(targetMinor);
        BigInteger tol = BigInteger.valueOf(toleranceMinor);
        BigInteger lowBound = target.subtract(tol);
        BigInteger highBound = target.add(tol);

        SearchState state = new SearchState(values, suffixMin, suffixMax, target, tol, lowBound, highBound);
        for (int k = 2; k <= maxK && !state.foundExact && !state.budgetExhausted(); k++) {
            state.current = new int[k];
            state.dfs(0, 0, k, BigInteger.ZERO);
        }

        if (state.best == null) {
            return null;
        }
        return new Match(state.best, state.bestSignedDiff.longValueExact());
    }

    private static final class SearchState {
        final BigInteger[] values;
        final BigInteger[] suffixMin;
        final BigInteger[] suffixMax;
        final BigInteger target;
        final BigInteger tol;
        final BigInteger lowBound;
        final BigInteger highBound;

        int[] current;
        int[] best;
        BigInteger bestAbsDiff;
        BigInteger bestSignedDiff;
        boolean foundExact;
        int visitedNodes;

        SearchState(
                BigInteger[] values,
                BigInteger[] suffixMin,
                BigInteger[] suffixMax,
                BigInteger target,
                BigInteger tol,
                BigInteger lowBound,
                BigInteger highBound) {
            this.values = values;
            this.suffixMin = suffixMin;
            this.suffixMax = suffixMax;
            this.target = target;
            this.tol = tol;
            this.lowBound = lowBound;
            this.highBound = highBound;
        }

        boolean budgetExhausted() {
            return visitedNodes >= MAX_SEARCH_NODES;
        }

        void dfs(int startIdx, int depth, int remaining, BigInteger sum) {
            if (foundExact || budgetExhausted()) {
                return;
            }
            if (remaining == 0) {
                BigInteger diff = sum.subtract(target);
                BigInteger absDiff = diff.abs();
                if (absDiff.compareTo(tol) <= 0
                        && (best == null || absDiff.compareTo(bestAbsDiff) < 0)) {
                    best = Arrays.copyOf(current, current.length);
                    bestAbsDiff = absDiff;
                    bestSignedDiff = diff;
                    if (absDiff.signum() == 0) {
                        foundExact = true;
                    }
                }
                return;
            }

            int limit = values.length - remaining;
            if (startIdx > limit) {
                return;
            }

            BigInteger rem = BigInteger.valueOf(remaining);
            BigInteger minPossible = sum.add(suffixMin[startIdx].multiply(rem));
            BigInteger maxPossible = sum.add(suffixMax[startIdx].multiply(rem));
            if (maxPossible.compareTo(lowBound) < 0 || minPossible.compareTo(highBound) > 0) {
                return;
            }

            for (int i = startIdx; i <= limit; i++) {
                visitedNodes++;
                if (visitedNodes > MAX_SEARCH_NODES) {
                    return;
                }
                current[depth] = i;
                dfs(i + 1, depth + 1, remaining - 1, sum.add(values[i]));
                if (foundExact) {
                    return;
                }
            }
        }
    }
}
