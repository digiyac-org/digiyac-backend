package com.digiyac.core.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Immutable monetary value strictly represented in minor currency units (e.g., kobo, pesewas, cents).
 */
public record Money(long amountMinor, String currency) {

    private static final BigDecimal BASIS_POINTS_DIVISOR = BigDecimal.valueOf(10_000);

    public Money {
        Objects.requireNonNull(currency, "currency must not be null");
        if (currency.isBlank() || currency.length() != 3) {
            throw new IllegalArgumentException("currency must be a 3-letter ISO code");
        }
        currency = currency.toUpperCase();
    }

    public static Money ofMinor(long amountMinor, String currency) {
        return new Money(amountMinor, currency);
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(this.amountMinor, other.amountMinor), this.currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(this.amountMinor, other.amountMinor), this.currency);
    }

    /**
     * Calculates exact basis-point share (e.g. 2000 bps = 20.00%) using HALF_UP rounding.
     */
    public Money percentageBps(int basisPoints) {
        if (basisPoints < 0 || basisPoints > 10_000) {
            throw new IllegalArgumentException("basisPoints must be between 0 and 10000");
        }
        long result = BigDecimal.valueOf(this.amountMinor)
                .multiply(BigDecimal.valueOf(basisPoints))
                .divide(BASIS_POINTS_DIVISOR, 0, RoundingMode.HALF_UP)
                .longValueExact();
        return new Money(result, this.currency);
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other money must not be null");
        if (!this.currency.equals(other.currency)) {
            throw new IllegalArgumentException("Currency mismatch: " + this.currency + " vs " + other.currency);
        }
    }
}
