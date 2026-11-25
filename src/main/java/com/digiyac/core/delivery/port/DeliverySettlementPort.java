package com.digiyac.core.delivery.port;

import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.PaymentMode;

import java.util.UUID;

/**
 * Port implemented by {@code wallet} to atomically post double-entry delivery-fee settlement on completion.
 */
public interface DeliverySettlementPort {

    void settleCompletedOrder(
            UUID orderId,
            UUID runnerId,
            PaymentMode paymentMode,
            Money deliveryFee,
            int commissionBps
    );
}
