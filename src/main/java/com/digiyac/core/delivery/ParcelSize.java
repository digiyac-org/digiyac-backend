package com.digiyac.core.delivery;

/**
 * Inter-city corridor parcel size tiers with ±30% suggested GHS pesewa price bands (ADR-0001).
 */
public enum ParcelSize {
    ENVELOPE(1, 2_500L),
    SMALL_BOX(2, 4_000L),
    MEDIUM_BAG(3, 6_000L);

    private final int rank;
    private final long suggestedFeeMinor;

    ParcelSize(int rank, long suggestedFeeMinor) {
        this.rank = rank;
        this.suggestedFeeMinor = suggestedFeeMinor;
    }

    public int rank() {
        return rank;
    }

    public long suggestedFeeMinor() {
        return suggestedFeeMinor;
    }

    public long minAllowedFeeMinor() {
        return Math.round(suggestedFeeMinor * 0.70);
    }

    public long maxAllowedFeeMinor() {
        return Math.round(suggestedFeeMinor * 1.30);
    }

    public boolean fitsInside(ParcelSize maxAllowed) {
        return this.rank <= maxAllowed.rank;
    }

    public boolean isFeeWithinBand(long feeMinor) {
        return feeMinor >= minAllowedFeeMinor() && feeMinor <= maxAllowedFeeMinor();
    }
}
