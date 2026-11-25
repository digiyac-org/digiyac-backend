package com.digiyac.core.delivery;

import com.digiyac.core.common.Money;

import java.util.UUID;

/**
 * Port implemented by {@code wallet} to atomically post double-entry settlement on order completion.
 */
public interface DeliverySettlementPort {

    void settleCompletedOrder(
            UUID orderId,
            UUID sellerId,
            UUID runnerId,
            PaymentMode paymentMode,
            Money itemAmount,
            Money deliveryFee,
            int commissionBps
    );
}
