package com.digiyac.core.delivery.service;

import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@ConditionalOnMissingBean(DeliverySettlementPort.class)
public class NoOpDeliverySettlementAdapter implements DeliverySettlementPort {

    @Override
    public void settleCompletedOrder(
            UUID orderId,
            UUID runnerId,
            PaymentMode paymentMode,
            Money deliveryFee,
            int commissionBps
    ) {
        // Replaced by wallet module's transactional double-entry LedgerService bean.
    }
}
