package com.digiyac.core.payment.dto;

import com.digiyac.core.payment.WithdrawalStatus;
import com.digiyac.core.payment.entity.PayoutWithdrawalEntity;

import java.time.Instant;
import java.util.UUID;

public record PayoutWithdrawalResponse(
        UUID id,
        String reference,
        UUID recipientId,
        long amountMinor,
        String currency,
        WithdrawalStatus status,
        String paystackTransferCode,
        String providerStatus,
        String reason,
        String failureReason,
        UUID ledgerHoldEntryId,
        UUID ledgerFinalEntryId,
        Instant completedAt,
        Instant createdAt
) {
    public static PayoutWithdrawalResponse from(PayoutWithdrawalEntity e) {
        return new PayoutWithdrawalResponse(
                e.getId(),
                e.getReference(),
                e.getRecipientId(),
                e.getAmountMinor(),
                e.getCurrency(),
                e.getStatus(),
                e.getPaystackTransferCode(),
                e.getProviderStatus(),
                e.getReason(),
                e.getFailureReason(),
                e.getLedgerHoldEntryId(),
                e.getLedgerFinalEntryId(),
                e.getCompletedAt(),
                e.getCreatedAt()
        );
    }
}
