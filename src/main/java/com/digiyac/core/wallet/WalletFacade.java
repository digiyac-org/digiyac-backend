package com.digiyac.core.wallet;

import com.digiyac.core.common.Money;
import com.digiyac.core.wallet.dto.LedgerReceipt;
import com.digiyac.core.wallet.dto.PlatformFinanceSnapshot;
import com.digiyac.core.wallet.dto.WalletSummaryResponse;

import java.util.UUID;

/**
 * Public cross-module facade exposed by {@code wallet} to {@code payment}, {@code dispatch}, and {@code admin}.
 */
public interface WalletFacade {

    WalletSummaryResponse getOrCreateUserWallet(UUID userId, String currency);

    boolean isCourierBlockedFromCashOrders(UUID runnerId, String currency);

    LedgerReceipt lockOrderEscrow(String idempotencyKey, UUID orderId, Money deliveryFee);

    LedgerReceipt refundOrderEscrowToSender(String idempotencyKey, UUID orderId, UUID senderUserId, Money deliveryFee);

    LedgerReceipt creditWalletTopUp(String idempotencyKey, UUID referenceId, UUID userId, Money amount);

    LedgerReceipt initiateWithdrawalHold(String idempotencyKey, UUID payoutId, UUID userId, Money amount);

    LedgerReceipt finalizeWithdrawal(String idempotencyKey, UUID payoutId, UUID userId, Money amount);

    LedgerReceipt reverseFailedWithdrawal(String idempotencyKey, UUID payoutId, UUID userId, Money amount);

    LedgerReceipt reverseSettledWithdrawal(UUID withdrawalId, UUID userId, Money amount, String withdrawalReference);

    PlatformFinanceSnapshot getPlatformFinanceSnapshot(String currency);
}
