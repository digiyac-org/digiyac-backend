package com.digiyac.core.payment;

/**
 * Ghana Mobile Money payout channels supported by Paystack Transfers.
 * Channel availability is subject to the merchant's Paystack account eligibility.
 */
public enum PayoutChannel {
    MTN_MOMO("MTN"),
    TELECEL_CASH("VOD"),
    AT_MONEY("ATL");

    private final String paystackBankCode;

    PayoutChannel(String paystackBankCode) {
        this.paystackBankCode = paystackBankCode;
    }

    public String getPaystackBankCode() {
        return paystackBankCode;
    }
}
