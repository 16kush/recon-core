package io.github._16kush.recon.core;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Deterministic matcher invoked when a key bucket closes at the watermark.
 *
 * <p>Entries are sorted by {@link ReconEntry#BUCKET_ORDER} before any matching rule executes so
 * arrival order inside the window cannot change match selection or emitted events.
 */
final class BucketMatcher {

    private final ReconPolicy policy;

    BucketMatcher(ReconPolicy policy) {
        this.policy = policy;
    }

    void match(List<ReconEntry> rawEntries, Consumer<ReconEvent> sink) {
        List<ReconEntry> sorted = new ArrayList<>(rawEntries);
        sorted.sort(ReconEntry.BUCKET_ORDER);

        Set<String> seenLeftIds = new HashSet<>();
        Set<String> seenRightIds = new HashSet<>();
        TreeMap<String, CurrencyPartition> partitions = new TreeMap<>();

        for (ReconEntry entry : sorted) {
            Set<String> seen = entry.side() == Side.LEFT ? seenLeftIds : seenRightIds;
            if (!seen.add(entry.entryId())) {
                sink.accept(new ReconEvent.BreakDuplicateKey(entry));
                continue;
            }
            CurrencyPartition partition = partitions.computeIfAbsent(
                    entry.amount().currencyCode(), ignored -> new CurrencyPartition());
            if (entry.side() == Side.LEFT) {
                partition.lefts.add(entry);
            } else {
                partition.rights.add(entry);
            }
        }

        List<ReconEntry> heldUnmatchedLefts = new ArrayList<>();
        List<ReconEntry> heldUnmatchedRights = new ArrayList<>();

        for (CurrencyPartition partition : partitions.values()) {
            matchPartition(partition, heldUnmatchedLefts, heldUnmatchedRights, sink);
        }

        emitUnmatchedAndCurrencyMismatches(heldUnmatchedLefts, heldUnmatchedRights, sink);
    }

    private void matchPartition(
            CurrencyPartition partition,
            List<ReconEntry> heldUnmatchedLefts,
            List<ReconEntry> heldUnmatchedRights,
            Consumer<ReconEvent> sink) {
        List<ReconEntry> lefts = partition.lefts;
        List<ReconEntry> rights = partition.rights;
        boolean[] leftMatched = new boolean[lefts.size()];
        boolean[] rightMatched = new boolean[rights.size()];
        int maxLagDays = policy.valueDateLagDays();

        matchExact(lefts, rights, leftMatched, rightMatched, maxLagDays, sink);

        if (policy.maxSplitCardinality() >= 2) {
            matchSplitsOneToMany(
                    lefts, rights, leftMatched, rightMatched, 0L, maxLagDays, policy.maxSplitCardinality(), sink);
            matchSplitsManyToOne(
                    lefts, rights, leftMatched, rightMatched, 0L, maxLagDays, policy.maxSplitCardinality(), sink);
        }

        if (policy.amountToleranceMinor() > 0L) {
            matchTolerance(
                    lefts, rights, leftMatched, rightMatched, policy.amountToleranceMinor(), maxLagDays, sink);
            if (policy.maxSplitCardinality() >= 2) {
                matchSplitsOneToMany(
                        lefts,
                        rights,
                        leftMatched,
                        rightMatched,
                        policy.amountToleranceMinor(),
                        maxLagDays,
                        policy.maxSplitCardinality(),
                        sink);
                matchSplitsManyToOne(
                        lefts,
                        rights,
                        leftMatched,
                        rightMatched,
                        policy.amountToleranceMinor(),
                        maxLagDays,
                        policy.maxSplitCardinality(),
                        sink);
            }
        }

        List<ReconEntry> remLeft = unmatched(lefts, leftMatched);
        List<ReconEntry> remRight = unmatched(rights, rightMatched);

        if (remLeft.size() == 1 && remRight.size() == 1) {
            ReconEntry left = remLeft.get(0);
            ReconEntry right = remRight.get(0);
            if (left.amount().minorUnits() != right.amount().minorUnits()) {
                long diff = Math.subtractExact(left.amount().minorUnits(), right.amount().minorUnits());
                sink.accept(new ReconEvent.BreakAmountMismatch(left, right, diff));
                return;
            }
        }

        heldUnmatchedLefts.addAll(remLeft);
        heldUnmatchedRights.addAll(remRight);
    }

    private static void matchExact(
            List<ReconEntry> lefts,
            List<ReconEntry> rights,
            boolean[] leftMatched,
            boolean[] rightMatched,
            int maxLagDays,
            Consumer<ReconEvent> sink) {
        Map<Long, List<Integer>> rightsByAmount = new HashMap<>();
        for (int r = 0; r < rights.size(); r++) {
            rightsByAmount.computeIfAbsent(rights.get(r).amount().minorUnits(), ignored -> new ArrayList<>(1))
                    .add(r);
        }
        for (int l = 0; l < lefts.size(); l++) {
            ReconEntry left = lefts.get(l);
            List<Integer> candidates = rightsByAmount.get(left.amount().minorUnits());
            if (candidates == null || candidates.isEmpty()) {
                continue;
            }
            int bestPos = -1;
            long bestLag = Long.MAX_VALUE;
            for (int i = 0; i < candidates.size(); i++) {
                int r = candidates.get(i);
                long lag = dateLagDays(left.bookingDate(), rights.get(r).bookingDate());
                if (lag <= maxLagDays && lag < bestLag) {
                    bestLag = lag;
                    bestPos = i;
                    if (lag == 0L) {
                        break;
                    }
                }
            }
            if (bestPos >= 0) {
                int r = candidates.remove(bestPos);
                leftMatched[l] = true;
                rightMatched[r] = true;
                sink.accept(new ReconEvent.MatchedExact(left, rights.get(r)));
            }
        }
    }

    private static void matchTolerance(
            List<ReconEntry> lefts,
            List<ReconEntry> rights,
            boolean[] leftMatched,
            boolean[] rightMatched,
            long toleranceMinor,
            int maxLagDays,
            Consumer<ReconEvent> sink) {
        TreeMap<Long, List<Integer>> rightsByAmount = new TreeMap<>();
        for (int r = 0; r < rights.size(); r++) {
            if (!rightMatched[r]) {
                rightsByAmount.computeIfAbsent(rights.get(r).amount().minorUnits(), ignored -> new ArrayList<>(1))
                        .add(r);
            }
        }
        if (rightsByAmount.isEmpty()) {
            return;
        }
        BigInteger tol = BigInteger.valueOf(toleranceMinor);
        BigInteger minLong = BigInteger.valueOf(Long.MIN_VALUE);
        BigInteger maxLong = BigInteger.valueOf(Long.MAX_VALUE);

        for (int l = 0; l < lefts.size(); l++) {
            if (leftMatched[l] || rightsByAmount.isEmpty()) {
                continue;
            }
            ReconEntry left = lefts.get(l);
            long leftAmt = left.amount().minorUnits();
            BigInteger leftBig = BigInteger.valueOf(leftAmt);
            long low = leftBig.subtract(tol).max(minLong).longValueExact();
            long high = leftBig.add(tol).min(maxLong).longValueExact();

            int bestRight = -1;
            long bestRightAmt = 0L;
            int bestPos = -1;
            long bestAbsDelta = Long.MAX_VALUE;
            long bestLag = Long.MAX_VALUE;

            for (Map.Entry<Long, List<Integer>> slot : rightsByAmount.subMap(low, true, high, true).entrySet()) {
                long rightAmt = slot.getKey();
                BigInteger deltaBig = leftBig.subtract(BigInteger.valueOf(rightAmt));
                long absDelta = deltaBig.abs().longValueExact();
                if (absDelta > bestAbsDelta) {
                    continue;
                }
                List<Integer> idxs = slot.getValue();
                for (int i = 0; i < idxs.size(); i++) {
                    int r = idxs.get(i);
                    long lag = dateLagDays(left.bookingDate(), rights.get(r).bookingDate());
                    if (lag > maxLagDays) {
                        continue;
                    }
                    boolean better = bestRight < 0
                            || absDelta < bestAbsDelta
                            || (absDelta == bestAbsDelta && lag < bestLag)
                            || (absDelta == bestAbsDelta
                                    && lag == bestLag
                                    && ReconEntry.BUCKET_ORDER.compare(rights.get(r), rights.get(bestRight)) < 0);
                    if (better) {
                        bestAbsDelta = absDelta;
                        bestLag = lag;
                        bestRight = r;
                        bestRightAmt = rightAmt;
                        bestPos = i;
                    }
                }
            }

            if (bestRight >= 0) {
                List<Integer> slot = rightsByAmount.get(bestRightAmt);
                slot.remove(bestPos);
                if (slot.isEmpty()) {
                    rightsByAmount.remove(bestRightAmt);
                }
                leftMatched[l] = true;
                rightMatched[bestRight] = true;
                long signedDelta = Math.subtractExact(leftAmt, bestRightAmt);
                if (signedDelta == 0L) {
                    sink.accept(new ReconEvent.MatchedExact(left, rights.get(bestRight)));
                } else {
                    sink.accept(new ReconEvent.MatchedTolerance(left, rights.get(bestRight), signedDelta));
                }
            }
        }
    }

    private static void matchSplitsOneToMany(
            List<ReconEntry> lefts,
            List<ReconEntry> rights,
            boolean[] leftMatched,
            boolean[] rightMatched,
            long toleranceMinor,
            int maxLagDays,
            int maxSplitCardinality,
            Consumer<ReconEvent> sink) {
        for (int l = 0; l < lefts.size(); l++) {
            if (leftMatched[l]) {
                continue;
            }
            ReconEntry left = lefts.get(l);
            List<Integer> candIndices = new ArrayList<>();
            List<ReconEntry> candEntries = new ArrayList<>();
            for (int r = 0; r < rights.size(); r++) {
                if (!rightMatched[r] && dateLagDays(left.bookingDate(), rights.get(r).bookingDate()) <= maxLagDays) {
                    candIndices.add(r);
                    candEntries.add(rights.get(r));
                }
            }
            if (candEntries.size() < 2) {
                continue;
            }
            SplitMatcher.Match match = SplitMatcher.findBest(
                    left.amount().minorUnits(), candEntries, toleranceMinor, maxSplitCardinality);
            if (match == null) {
                continue;
            }
            leftMatched[l] = true;
            List<ReconEntry> chosen = new ArrayList<>(match.candidatePositions().length);
            for (int pos : match.candidatePositions()) {
                int rIdx = candIndices.get(pos);
                rightMatched[rIdx] = true;
                chosen.add(rights.get(rIdx));
            }
            long deltaMinor = Math.negateExact(match.signedDiffFromTarget());
            sink.accept(new ReconEvent.MatchedSplitOneToMany(left, chosen, deltaMinor));
        }
    }

    private static void matchSplitsManyToOne(
            List<ReconEntry> lefts,
            List<ReconEntry> rights,
            boolean[] leftMatched,
            boolean[] rightMatched,
            long toleranceMinor,
            int maxLagDays,
            int maxSplitCardinality,
            Consumer<ReconEvent> sink) {
        for (int r = 0; r < rights.size(); r++) {
            if (rightMatched[r]) {
                continue;
            }
            ReconEntry right = rights.get(r);
            List<Integer> candIndices = new ArrayList<>();
            List<ReconEntry> candEntries = new ArrayList<>();
            for (int l = 0; l < lefts.size(); l++) {
                if (!leftMatched[l] && dateLagDays(lefts.get(l).bookingDate(), right.bookingDate()) <= maxLagDays) {
                    candIndices.add(l);
                    candEntries.add(lefts.get(l));
                }
            }
            if (candEntries.size() < 2) {
                continue;
            }
            SplitMatcher.Match match = SplitMatcher.findBest(
                    right.amount().minorUnits(), candEntries, toleranceMinor, maxSplitCardinality);
            if (match == null) {
                continue;
            }
            rightMatched[r] = true;
            List<ReconEntry> chosen = new ArrayList<>(match.candidatePositions().length);
            for (int pos : match.candidatePositions()) {
                int lIdx = candIndices.get(pos);
                leftMatched[lIdx] = true;
                chosen.add(lefts.get(lIdx));
            }
            long deltaMinor = match.signedDiffFromTarget();
            sink.accept(new ReconEvent.MatchedSplitManyToOne(chosen, right, deltaMinor));
        }
    }

    static long dateLagDays(LocalDate a, LocalDate b) {
        return Math.abs(ChronoUnit.DAYS.between(a, b));
    }

    private static void emitUnmatchedAndCurrencyMismatches(
            List<ReconEntry> unmatchedLefts,
            List<ReconEntry> unmatchedRights,
            Consumer<ReconEvent> sink) {
        if (unmatchedLefts.isEmpty() && unmatchedRights.isEmpty()) {
            return;
        }
        TreeSet<String> leftCurrencies = new TreeSet<>();
        for (ReconEntry e : unmatchedLefts) {
            leftCurrencies.add(e.amount().currencyCode());
        }
        TreeSet<String> rightCurrencies = new TreeSet<>();
        for (ReconEntry e : unmatchedRights) {
            rightCurrencies.add(e.amount().currencyCode());
        }

        for (ReconEntry left : unmatchedLefts) {
            List<String> others = otherCurrencies(rightCurrencies, left.amount().currencyCode());
            if (!others.isEmpty()) {
                sink.accept(new ReconEvent.BreakCurrencyMismatch(left, others));
            } else {
                sink.accept(new ReconEvent.BreakUnmatchedLeft(left));
            }
        }
        for (ReconEntry right : unmatchedRights) {
            List<String> others = otherCurrencies(leftCurrencies, right.amount().currencyCode());
            if (!others.isEmpty()) {
                sink.accept(new ReconEvent.BreakCurrencyMismatch(right, others));
            } else {
                sink.accept(new ReconEvent.BreakUnmatchedRight(right));
            }
        }
    }

    private static List<String> otherCurrencies(TreeSet<String> opposite, String selfCurrency) {
        if (opposite.isEmpty()) {
            return List.of();
        }
        List<String> others = null;
        for (String code : opposite) {
            if (!code.equals(selfCurrency)) {
                if (others == null) {
                    others = new ArrayList<>(2);
                }
                others.add(code);
            }
        }
        return others == null ? List.of() : others;
    }

    private static List<ReconEntry> unmatched(List<ReconEntry> entries, boolean[] matched) {
        List<ReconEntry> out = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            if (!matched[i]) {
                out.add(entries.get(i));
            }
        }
        return out;
    }

    private static final class CurrencyPartition {
        final List<ReconEntry> lefts = new ArrayList<>();
        final List<ReconEntry> rights = new ArrayList<>();
    }
}
