package com.digiyac.core.wallet.dto;

public record PlatformFinanceSnapshot(
        String currency,
        long escrowHeldMinor,
        long platformRevenueMinor,
        long gatewayClearingMinor
) {
}
