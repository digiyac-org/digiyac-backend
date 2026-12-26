package com.digiyac.core.payment;

public enum PaymentStatus {
    INITIALIZED,
    PENDING,
    SUCCESS,
    CREDITED_TO_WALLET,
    FAILED,
    ABANDONED
}
