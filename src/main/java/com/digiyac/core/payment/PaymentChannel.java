package com.digiyac.core.payment;

/**
 * Customer payment channels supported on Ghana Paystack.
 * Official Paystack Ghana mobile_money provider codes: mtn, vod (Telecel Cash), atl (AT Money).
 */
public enum PaymentChannel {
    MTN_MOMO("mtn", true),
    TELECEL_CASH("vod", true),
    AT_MONEY("atl", true),
    CARD("card", false);

    private final String paystackCode;
    private final boolean mobileMoney;

    PaymentChannel(String paystackCode, boolean mobileMoney) {
        this.paystackCode = paystackCode;
        this.mobileMoney = mobileMoney;
    }

    public String getPaystackCode() {
        return paystackCode;
    }

    public boolean isMobileMoney() {
        return mobileMoney;
    }
}
