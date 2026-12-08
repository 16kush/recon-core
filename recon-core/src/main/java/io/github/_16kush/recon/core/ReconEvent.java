package io.github._16kush.recon.core;

import java.util.Currency;
import java.util.List;
import java.util.Objects;

/**
 * Terminal outcome emitted by {@link ReconEngine}. Every input entry lands in exactly one event.
 */
public sealed interface ReconEvent permits
        ReconEvent.MatchedExact,
        ReconEvent.MatchedTolerance,
        ReconEvent.MatchedSplitOneToMany,
        ReconEvent.MatchedSplitManyToOne,
        ReconEvent.BreakUnmatchedLeft,
        ReconEvent.BreakUnmatchedRight,
        ReconEvent.BreakAmountMismatch,
        ReconEvent.BreakDuplicateKey,
        ReconEvent.BreakCurrencyMismatch,
        ReconEvent.BreakLateEvicted {

    enum EventType {
        MATCHED_EXACT,
        MATCHED_TOLERANCE,
        MATCHED_SPLIT_1_TO_N,
        MATCHED_SPLIT_N_TO_1,
        BREAK_UNMATCHED_LEFT,
        BREAK_UNMATCHED_RIGHT,
        BREAK_AMOUNT_MISMATCH,
        BREAK_DUPLICATE_KEY,
        BREAK_CURRENCY_MISMATCH,
        BREAK_LATE_EVICTED
    }

    EventType type();

    Currency currency();

    boolean isBreak();

    List<ReconEntry> leftEntries();

    List<ReconEntry> rightEntries();

    /**
     * Exact minor-unit residual {@code sum(left) - sum(right)} for matched events and
     * {@link BreakAmountMismatch}; {@code 0} for single-entry breaks.
     */
    long deltaMinor();

    record MatchedExact(ReconEntry left, ReconEntry right) implements ReconEvent {
        public MatchedExact {
            Objects.requireNonNull(left, "left must not be null");
            Objects.requireNonNull(right, "right must not be null");
            requireSide(left, Side.LEFT);
            requireSide(right, Side.RIGHT);
            left.amount().requireSameCurrency(right.amount());
            if (left.amount().minorUnits() != right.amount().minorUnits()) {
                throw new IllegalArgumentException("MatchedExact amounts must be equal");
            }
        }

        @Override
        public EventType type() {
            return EventType.MATCHED_EXACT;
        }

        @Override
        public Currency currency() {
            return left.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return false;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return List.of(left);
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return List.of(right);
        }

        @Override
        public long deltaMinor() {
            return 0L;
        }
    }

    record MatchedTolerance(ReconEntry left, ReconEntry right, long deltaMinor) implements ReconEvent {
        public MatchedTolerance {
            Objects.requireNonNull(left, "left must not be null");
            Objects.requireNonNull(right, "right must not be null");
            requireSide(left, Side.LEFT);
            requireSide(right, Side.RIGHT);
            left.amount().requireSameCurrency(right.amount());
            long expectedDelta = Math.subtractExact(left.amount().minorUnits(), right.amount().minorUnits());
            if (deltaMinor != expectedDelta) {
                throw new IllegalArgumentException("deltaMinor does not match left - right");
            }
        }

        @Override
        public EventType type() {
            return EventType.MATCHED_TOLERANCE;
        }

        @Override
        public Currency currency() {
            return left.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return false;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return List.of(left);
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return List.of(right);
        }
    }

    record MatchedSplitOneToMany(ReconEntry left, List<ReconEntry> rights, long deltaMinor) implements ReconEvent {
        public MatchedSplitOneToMany {
            Objects.requireNonNull(left, "left must not be null");
            Objects.requireNonNull(rights, "rights must not be null");
            requireSide(left, Side.LEFT);
            rights = List.copyOf(rights);
            if (rights.size() < 2) {
                throw new IllegalArgumentException("1:N split requires at least 2 right entries");
            }
            long rightSum = 0L;
            for (ReconEntry right : rights) {
                requireSide(right, Side.RIGHT);
                left.amount().requireSameCurrency(right.amount());
                rightSum = Math.addExact(rightSum, right.amount().minorUnits());
            }
            long expectedDelta = Math.subtractExact(left.amount().minorUnits(), rightSum);
            if (deltaMinor != expectedDelta) {
                throw new IllegalArgumentException("deltaMinor does not match left - sum(rights)");
            }
        }

        @Override
        public EventType type() {
            return EventType.MATCHED_SPLIT_1_TO_N;
        }

        @Override
        public Currency currency() {
            return left.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return false;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return List.of(left);
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return rights;
        }
    }

    record MatchedSplitManyToOne(List<ReconEntry> lefts, ReconEntry right, long deltaMinor) implements ReconEvent {
        public MatchedSplitManyToOne {
            Objects.requireNonNull(lefts, "lefts must not be null");
            Objects.requireNonNull(right, "right must not be null");
            requireSide(right, Side.RIGHT);
            lefts = List.copyOf(lefts);
            if (lefts.size() < 2) {
                throw new IllegalArgumentException("N:1 split requires at least 2 left entries");
            }
            long leftSum = 0L;
            for (ReconEntry left : lefts) {
                requireSide(left, Side.LEFT);
                right.amount().requireSameCurrency(left.amount());
                leftSum = Math.addExact(leftSum, left.amount().minorUnits());
            }
            long expectedDelta = Math.subtractExact(leftSum, right.amount().minorUnits());
            if (deltaMinor != expectedDelta) {
                throw new IllegalArgumentException("deltaMinor does not match sum(lefts) - right");
            }
        }

        @Override
        public EventType type() {
            return EventType.MATCHED_SPLIT_N_TO_1;
        }

        @Override
        public Currency currency() {
            return right.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return false;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return lefts;
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return List.of(right);
        }
    }

    record BreakUnmatchedLeft(ReconEntry entry) implements ReconEvent {
        public BreakUnmatchedLeft {
            Objects.requireNonNull(entry, "entry must not be null");
            requireSide(entry, Side.LEFT);
        }

        @Override
        public EventType type() {
            return EventType.BREAK_UNMATCHED_LEFT;
        }

        @Override
        public Currency currency() {
            return entry.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return true;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return List.of(entry);
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return List.of();
        }

        @Override
        public long deltaMinor() {
            return 0L;
        }
    }

    record BreakUnmatchedRight(ReconEntry entry) implements ReconEvent {
        public BreakUnmatchedRight {
            Objects.requireNonNull(entry, "entry must not be null");
            requireSide(entry, Side.RIGHT);
        }

        @Override
        public EventType type() {
            return EventType.BREAK_UNMATCHED_RIGHT;
        }

        @Override
        public Currency currency() {
            return entry.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return true;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return List.of();
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return List.of(entry);
        }

        @Override
        public long deltaMinor() {
            return 0L;
        }
    }

    record BreakAmountMismatch(ReconEntry left, ReconEntry right, long diffMinor) implements ReconEvent {
        public BreakAmountMismatch {
            Objects.requireNonNull(left, "left must not be null");
            Objects.requireNonNull(right, "right must not be null");
            requireSide(left, Side.LEFT);
            requireSide(right, Side.RIGHT);
            left.amount().requireSameCurrency(right.amount());
            long expected = Math.subtractExact(left.amount().minorUnits(), right.amount().minorUnits());
            if (diffMinor != expected) {
                throw new IllegalArgumentException("diffMinor does not match left - right");
            }
        }

        @Override
        public EventType type() {
            return EventType.BREAK_AMOUNT_MISMATCH;
        }

        @Override
        public Currency currency() {
            return left.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return true;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return List.of(left);
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return List.of(right);
        }

        @Override
        public long deltaMinor() {
            return diffMinor;
        }
    }

    record BreakDuplicateKey(ReconEntry entry) implements ReconEvent {
        public BreakDuplicateKey {
            Objects.requireNonNull(entry, "entry must not be null");
        }

        @Override
        public EventType type() {
            return EventType.BREAK_DUPLICATE_KEY;
        }

        @Override
        public Currency currency() {
            return entry.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return true;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return entry.side() == Side.LEFT ? List.of(entry) : List.of();
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return entry.side() == Side.RIGHT ? List.of(entry) : List.of();
        }

        @Override
        public long deltaMinor() {
            return 0L;
        }
    }

    record BreakCurrencyMismatch(ReconEntry entry, List<String> counterpartCurrencies) implements ReconEvent {
        public BreakCurrencyMismatch {
            Objects.requireNonNull(entry, "entry must not be null");
            Objects.requireNonNull(counterpartCurrencies, "counterpartCurrencies must not be null");
            counterpartCurrencies = List.copyOf(counterpartCurrencies);
            if (counterpartCurrencies.isEmpty()) {
                throw new IllegalArgumentException("counterpartCurrencies must not be empty");
            }
        }

        @Override
        public EventType type() {
            return EventType.BREAK_CURRENCY_MISMATCH;
        }

        @Override
        public Currency currency() {
            return entry.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return true;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return entry.side() == Side.LEFT ? List.of(entry) : List.of();
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return entry.side() == Side.RIGHT ? List.of(entry) : List.of();
        }

        @Override
        public long deltaMinor() {
            return 0L;
        }
    }

    record BreakLateEvicted(ReconEntry entry) implements ReconEvent {
        public BreakLateEvicted {
            Objects.requireNonNull(entry, "entry must not be null");
        }

        @Override
        public EventType type() {
            return EventType.BREAK_LATE_EVICTED;
        }

        @Override
        public Currency currency() {
            return entry.amount().currency();
        }

        @Override
        public boolean isBreak() {
            return true;
        }

        @Override
        public List<ReconEntry> leftEntries() {
            return entry.side() == Side.LEFT ? List.of(entry) : List.of();
        }

        @Override
        public List<ReconEntry> rightEntries() {
            return entry.side() == Side.RIGHT ? List.of(entry) : List.of();
        }

        @Override
        public long deltaMinor() {
            return 0L;
        }
    }

    private static void requireSide(ReconEntry entry, Side expected) {
        if (entry.side() != expected) {
            throw new IllegalArgumentException(
                    "Expected side " + expected + " but got " + entry.side() + " for entry " + entry.entryId());
        }
    }
}
