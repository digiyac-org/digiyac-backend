package com.digiyac.core.wallet.service;

import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Connects {@code delivery} completion directly to {@link LedgerService} inside the same ACID transaction.
 */
@Component
public class WalletDeliverySettlementAdapter implements DeliverySettlementPort {

    private final LedgerService ledgerService;

    public WalletDeliverySettlementAdapter(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @Override
    public void settleCompletedOrder(
            UUID orderId,
            UUID runnerId,
            PaymentMode paymentMode,
            Money deliveryFee,
            int commissionBps
    ) {
        ledgerService.settleOrderDelivery(orderId, runnerId, paymentMode, deliveryFee, commissionBps);
    }

    @Override
    public boolean refundEscrowIfLocked(UUID orderId, UUID requesterId, Money deliveryFee) {
        return ledgerService.refundEscrowIfLocked(orderId, requesterId, deliveryFee);
    }

    @Override
    public boolean isEscrowLocked(UUID orderId) {
        return ledgerService.isEscrowLocked(orderId);
    }

    @Override
    public boolean isCourierBlockedFromCashOrders(UUID runnerId, String currency) {
        return ledgerService.isCourierBlockedFromCashOrders(runnerId, currency);
    }
}
