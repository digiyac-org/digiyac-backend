package com.digiyac.core.wallet;

public enum AccountType {
    USER_AVAILABLE(false),
    USER_LOCKED(false),
    SYSTEM_ESCROW_LIABILITY(false),
    SYSTEM_PLATFORM_REVENUE(false),
    SYSTEM_GATEWAY_CLEARING(true);

    private final boolean debitNormal;

    AccountType(boolean debitNormal) {
        this.debitNormal = debitNormal;
    }

    public boolean isDebitNormal() {
        return debitNormal;
    }

    public long signedDelta(PostingDirection direction, long amountMinor) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("Posting amountMinor must be positive");
        }
        boolean increases = (debitNormal && direction == PostingDirection.DEBIT)
                || (!debitNormal && direction == PostingDirection.CREDIT);
        return increases ? amountMinor : Math.negateExact(amountMinor);
    }
}
