package io.github._16kush.recon.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * Exact monetary amount stored in ISO 4217 minor units.
 *
 * <p>No {@code float} or {@code double} constructors or helpers exist. Decimal conversions scale
 * strictly to the currency's ISO 4217 minor-unit exponent using {@link RoundingMode#HALF_EVEN}.
 */
public record Money(long minorUnits, Currency currency) implements Comparable<Money> {

    public Money {
        Objects.requireNonNull(currency, "currency must not be null");
        if (currency.getDefaultFractionDigits() < 0) {
            throw new IllegalArgumentException(
                    "Currency has no fixed ISO 4217 minor unit: " + currency.getCurrencyCode());
        }
    }

    public static Money ofMinor(long minorUnits, Currency currency) {
        return new Money(minorUnits, currency);
    }

    public static Money ofMinor(long minorUnits, String isoCurrencyCode) {
        Objects.requireNonNull(isoCurrencyCode, "isoCurrencyCode must not be null");
        return new Money(minorUnits, Currency.getInstance(isoCurrencyCode));
    }

    public static Money ofDecimal(BigDecimal amount, Currency currency) {
        Objects.requireNonNull(amount, "amount must not be null");
        Objects.requireNonNull(currency, "currency must not be null");
        int scale = requireScale(currency);
        long minor = amount.setScale(scale, RoundingMode.HALF_EVEN)
                .movePointRight(scale)
                .longValueExact();
        return new Money(minor, currency);
    }

    public static Money ofDecimal(BigDecimal amount, String isoCurrencyCode) {
        Objects.requireNonNull(isoCurrencyCode, "isoCurrencyCode must not be null");
        return ofDecimal(amount, Currency.getInstance(isoCurrencyCode));
    }

    public static Money parse(String decimalText, Currency currency) {
        Objects.requireNonNull(decimalText, "decimalText must not be null");
        String trimmed = decimalText.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("amount text must not be blank");
        }
        return ofDecimal(new BigDecimal(trimmed), currency);
    }

    public static Money parse(String decimalText, String isoCurrencyCode) {
        Objects.requireNonNull(isoCurrencyCode, "isoCurrencyCode must not be null");
        return parse(decimalText, Currency.getInstance(isoCurrencyCode));
    }

    public static Money zero(Currency currency) {
        return new Money(0L, currency);
    }

    public static Money zero(String isoCurrencyCode) {
        Objects.requireNonNull(isoCurrencyCode, "isoCurrencyCode must not be null");
        return new Money(0L, Currency.getInstance(isoCurrencyCode));
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(minorUnits, other.minorUnits), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(minorUnits, other.minorUnits), currency);
    }

    public Money negate() {
        return new Money(Math.negateExact(minorUnits), currency);
    }

    public Money abs() {
        return minorUnits < 0 ? negate() : this;
    }

    public boolean isZero() {
        return minorUnits == 0L;
    }

    public String currencyCode() {
        return currency.getCurrencyCode();
    }

    public int scale() {
        return currency.getDefaultFractionDigits();
    }

    public BigDecimal toBigDecimal() {
        return BigDecimal.valueOf(minorUnits, currency.getDefaultFractionDigits());
    }

    public String toPlainString() {
        return toBigDecimal().toPlainString();
    }

    public void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other must not be null");
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(
                    "Currency mismatch: " + currency.getCurrencyCode() + " vs " + other.currency.getCurrencyCode());
        }
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return Long.compare(minorUnits, other.minorUnits);
    }

    @Override
    public String toString() {
        return currency.getCurrencyCode() + " " + toPlainString();
    }

    private static int requireScale(Currency currency) {
        int scale = currency.getDefaultFractionDigits();
        if (scale < 0) {
            throw new IllegalArgumentException(
                    "Currency has no fixed ISO 4217 minor unit: " + currency.getCurrencyCode());
        }
        return scale;
    }
}
