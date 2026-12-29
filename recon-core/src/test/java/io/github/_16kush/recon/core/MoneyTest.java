package io.github._16kush.recon.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Currency;
import org.junit.jupiter.api.Test;

class MoneyTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final Currency INR = Currency.getInstance("INR");
    private static final Currency JPY = Currency.getInstance("JPY");
    private static final Currency KWD = Currency.getInstance("KWD");

    @Test
    void parsesAndFormatsIsoMinorUnits() {
        assertThat(Money.parse("12.34", USD)).isEqualTo(Money.ofMinor(1234L, USD));
        assertThat(Money.parse("12.34", USD).toString()).isEqualTo("USD 12.34");
        assertThat(Money.parse("500", JPY)).isEqualTo(Money.ofMinor(500L, JPY));
        assertThat(Money.parse("500", JPY).toPlainString()).isEqualTo("500");
        assertThat(Money.parse("1.250", KWD)).isEqualTo(Money.ofMinor(1250L, KWD));
        assertThat(Money.parse("1.250", KWD).toPlainString()).isEqualTo("1.250");
        assertThat(Money.parse(" -99.05 ", "INR").minorUnits()).isEqualTo(-9905L);
    }

    @Test
    void appliesHalfEvenRoundingWhenScalingDecimals() {
        assertThat(Money.ofDecimal(new BigDecimal("1.005"), USD).minorUnits()).isEqualTo(100L);
        assertThat(Money.ofDecimal(new BigDecimal("1.015"), USD).minorUnits()).isEqualTo(102L);
        assertThat(Money.ofDecimal(new BigDecimal("1.025"), USD).minorUnits()).isEqualTo(102L);
        assertThat(Money.ofDecimal(new BigDecimal("1.035"), USD).minorUnits()).isEqualTo(104L);
        assertThat(Money.ofDecimal(new BigDecimal("2.5"), JPY).minorUnits()).isEqualTo(2L);
        assertThat(Money.ofDecimal(new BigDecimal("3.5"), JPY).minorUnits()).isEqualTo(4L);
    }

    @Test
    void rejectsNonFixedMinorUnitCurrenciesAndBlankText() {
        assertThatThrownBy(() -> Money.ofMinor(10L, "XXX"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("XXX");
        assertThatThrownBy(() -> Money.parse("   ", USD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exactArithmeticAndCurrencyIsolation() {
        Money a = Money.ofMinor(10050L, USD);
        Money b = Money.ofMinor(2550L, USD);

        assertThat(a.plus(b)).isEqualTo(Money.ofMinor(12600L, USD));
        assertThat(a.minus(b)).isEqualTo(Money.ofMinor(7500L, USD));
        assertThat(b.minus(a).abs()).isEqualTo(Money.ofMinor(7500L, USD));
        assertThat(Money.zero(USD).isZero()).isTrue();
        assertThat(a.compareTo(b)).isPositive();

        Money inr = Money.ofMinor(10050L, INR);
        assertThatThrownBy(() -> a.plus(inr)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> a.minus(inr)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> a.compareTo(inr)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void throwsOnOverflowInsteadOfWrapping() {
        Money max = Money.ofMinor(Long.MAX_VALUE, USD);
        Money min = Money.ofMinor(Long.MIN_VALUE, USD);

        assertThatThrownBy(() -> max.plus(Money.ofMinor(1L, USD)))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(min::negate).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(min::abs).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.ofDecimal(new BigDecimal("99999999999999999999"), USD))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void avoidsFloatingPointInPublicApi() {
        boolean hasFloatingPoint = Arrays.stream(Money.class.getDeclaredMethods())
                .flatMap(m -> Arrays.stream(m.getParameterTypes()))
                .anyMatch(t -> t == double.class || t == float.class || t == Double.class || t == Float.class);
        assertThat(hasFloatingPoint).isFalse();
    }
}
