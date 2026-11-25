package com.digiyac.core.delivery;

import com.digiyac.core.common.Money;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@ConditionalOnMissingBean(DeliverySettlementPort.class)
class NoOpDeliverySettlementAdapter implements DeliverySettlementPort {

    @Override
    public void settleCompletedOrder(
            UUID orderId,
            UUID sellerId,
            UUID runnerId,
            PaymentMode paymentMode,
            Money itemAmount,
            Money deliveryFee,
            int commissionBps
    ) {
        // Replaced by wallet module's transactional double-entry LedgerService bean.
    }
}
