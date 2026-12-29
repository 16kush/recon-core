package io.github._16kush.recon.core;

import java.util.ArrayDeque;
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

        // Pass 1: exact 1:1 on equal minor-unit amount and booking date.
        Map<ExactKey, ArrayDeque<Integer>> rightsByKey = new HashMap<>();
        for (int r = 0; r < rights.size(); r++) {
            ReconEntry right = rights.get(r);
            ExactKey key = new ExactKey(right.amount().minorUnits(), right.bookingDate());
            rightsByKey.computeIfAbsent(key, ignored -> new ArrayDeque<>()).addLast(r);
        }
        for (int l = 0; l < lefts.size(); l++) {
            ReconEntry left = lefts.get(l);
            ExactKey key = new ExactKey(left.amount().minorUnits(), left.bookingDate());
            ArrayDeque<Integer> candidates = rightsByKey.get(key);
            if (candidates != null && !candidates.isEmpty()) {
                int r = candidates.removeFirst();
                leftMatched[l] = true;
                rightMatched[r] = true;
                sink.accept(new ReconEvent.MatchedExact(left, rights.get(r)));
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

    private record ExactKey(long minorUnits, java.time.LocalDate bookingDate) {}

    private static final class CurrencyPartition {
        final List<ReconEntry> lefts = new ArrayList<>();
        final List<ReconEntry> rights = new ArrayList<>();
    }
}
