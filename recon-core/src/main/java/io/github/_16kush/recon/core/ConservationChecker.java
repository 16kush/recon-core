package io.github._16kush.recon.core;

import java.math.BigInteger;
import java.util.Collections;
import java.util.Currency;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Streaming verifier for per-currency conservation and completeness.
 *
 * <p>Conservation formula per currency:
 * <pre>
 * sum(L) - sum(R) == sum(toleranceDelta) + sum(unmatchedL) - sum(unmatchedR)
 * </pre>
 * where {@code toleranceDelta = sum(matchedL) - sum(matchedR)} covers every matched event including
 * 1:N and N:1 splits, and {@code unmatchedL} / {@code unmatchedR} cover every break event (including
 * amount mismatches, duplicates, currency mismatches, and late evictions).
 */
public final class ConservationChecker {

    public record CurrencyTotals(
            String currency,
            BigInteger inputLeft,
            BigInteger inputRight,
            BigInteger matchedLeft,
            BigInteger matchedRight,
            BigInteger toleranceDelta,
            BigInteger unmatchedLeft,
            BigInteger unmatchedRight,
            long inputLeftCount,
            long inputRightCount,
            long eventLeftCount,
            long eventRightCount) {

        public boolean isConserved() {
            BigInteger lhs = inputLeft.subtract(inputRight);
            BigInteger rhs = toleranceDelta.add(unmatchedLeft).subtract(unmatchedRight);
            BigInteger eventLhs = matchedLeft.add(unmatchedLeft)
                    .subtract(matchedRight.add(unmatchedRight));
            return lhs.equals(rhs) && lhs.equals(eventLhs);
        }

        public boolean isComplete() {
            return inputLeftCount == eventLeftCount && inputRightCount == eventRightCount;
        }
    }

    public record Report(
            boolean balanced,
            boolean complete,
            Map<String, CurrencyTotals> byCurrency,
            Map<ReconEvent.EventType, Long> eventCounts) {

        public boolean ok() {
            return balanced && complete;
        }

        public long matchedCount() {
            long total = 0L;
            for (var e : eventCounts.entrySet()) {
                if (!e.getKey().name().startsWith("BREAK_")) {
                    total += e.getValue();
                }
            }
            return total;
        }

        public long breakCount() {
            long total = 0L;
            for (var e : eventCounts.entrySet()) {
                if (e.getKey().name().startsWith("BREAK_")) {
                    total += e.getValue();
                }
            }
            return total;
        }
    }

    private static final class MutableTotals {
        BigInteger inputLeft = BigInteger.ZERO;
        BigInteger inputRight = BigInteger.ZERO;
        BigInteger matchedLeft = BigInteger.ZERO;
        BigInteger matchedRight = BigInteger.ZERO;
        BigInteger toleranceDelta = BigInteger.ZERO;
        BigInteger unmatchedLeft = BigInteger.ZERO;
        BigInteger unmatchedRight = BigInteger.ZERO;
        long inputLeftCount;
        long inputRightCount;
        long eventLeftCount;
        long eventRightCount;
    }

    private final Map<String, MutableTotals> totalsByCurrency = new TreeMap<>();
    private final Map<ReconEvent.EventType, Long> eventCounts = new EnumMap<>(ReconEvent.EventType.class);

    public void recordInput(ReconEntry entry) {
        Objects.requireNonNull(entry, "entry must not be null");
        MutableTotals totals = bucket(entry.amount().currency());
        BigInteger amount = BigInteger.valueOf(entry.amount().minorUnits());
        if (entry.side() == Side.LEFT) {
            totals.inputLeft = totals.inputLeft.add(amount);
            totals.inputLeftCount++;
        } else {
            totals.inputRight = totals.inputRight.add(amount);
            totals.inputRightCount++;
        }
    }

    public void recordEvent(ReconEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        eventCounts.merge(event.type(), 1L, Long::sum);

        BigInteger leftSum = BigInteger.ZERO;
        BigInteger rightSum = BigInteger.ZERO;
        int leftCount = 0;
        int rightCount = 0;
        for (ReconEntry entry : event.leftEntries()) {
            leftSum = leftSum.add(BigInteger.valueOf(entry.amount().minorUnits()));
            leftCount++;
        }
        for (ReconEntry entry : event.rightEntries()) {
            rightSum = rightSum.add(BigInteger.valueOf(entry.amount().minorUnits()));
            rightCount++;
        }

        MutableTotals totals = bucket(event.currency());
        totals.eventLeftCount += leftCount;
        totals.eventRightCount += rightCount;

        if (event.isBreak()) {
            totals.unmatchedLeft = totals.unmatchedLeft.add(leftSum);
            totals.unmatchedRight = totals.unmatchedRight.add(rightSum);
        } else {
            totals.matchedLeft = totals.matchedLeft.add(leftSum);
            totals.matchedRight = totals.matchedRight.add(rightSum);
            totals.toleranceDelta = totals.toleranceDelta.add(BigInteger.valueOf(event.deltaMinor()));
        }
    }

    public Report report() {
        Map<String, CurrencyTotals> snapshot = new TreeMap<>();
        boolean balanced = true;
        boolean complete = true;
        for (var entry : totalsByCurrency.entrySet()) {
            MutableTotals m = entry.getValue();
            CurrencyTotals t = new CurrencyTotals(
                    entry.getKey(),
                    m.inputLeft,
                    m.inputRight,
                    m.matchedLeft,
                    m.matchedRight,
                    m.toleranceDelta,
                    m.unmatchedLeft,
                    m.unmatchedRight,
                    m.inputLeftCount,
                    m.inputRightCount,
                    m.eventLeftCount,
                    m.eventRightCount);
            if (!t.isConserved()) {
                balanced = false;
            }
            if (!t.isComplete()) {
                complete = false;
            }
            snapshot.put(entry.getKey(), t);
        }
        return new Report(
                balanced,
                complete,
                Collections.unmodifiableMap(snapshot),
                Collections.unmodifiableMap(new EnumMap<>(eventCounts)));
    }

    private MutableTotals bucket(Currency currency) {
        return totalsByCurrency.computeIfAbsent(currency.getCurrencyCode(), ignored -> new MutableTotals());
    }
}
