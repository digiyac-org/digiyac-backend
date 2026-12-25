package com.digiyac.core.payment.dto;

import com.digiyac.core.payment.PaymentChannel;
import com.digiyac.core.payment.PaymentPurpose;
import com.digiyac.core.payment.PaymentStatus;
import com.digiyac.core.payment.entity.PaymentTransactionEntity;

import java.time.Instant;
import java.util.UUID;

public record PaymentTransactionResponse(
        UUID id,
        String reference,
        PaymentPurpose purpose,
        String provider,
        PaymentChannel channel,
        UUID deliveryOrderId,
        long amountMinor,
        String currency,
        PaymentStatus status,
        String authorizationUrl,
        String accessCode,
        String providerReference,
        String displayText,
        String gatewayResponse,
        String failureReason,
        UUID ledgerEntryId,
        Instant verifiedAt,
        Instant settledAt,
        Instant createdAt
) {
    public static PaymentTransactionResponse from(PaymentTransactionEntity e) {
        return new PaymentTransactionResponse(
                e.getId(),
                e.getReference(),
                e.getPurpose(),
                e.getProvider(),
                e.getChannel(),
                e.getDeliveryOrderId(),
                e.getAmountMinor(),
                e.getCurrency(),
                e.getStatus(),
                e.getAuthorizationUrl(),
                e.getAccessCode(),
                e.getProviderReference(),
                e.getDisplayText(),
                e.getGatewayResponse(),
                e.getFailureReason(),
                e.getLedgerEntryId(),
                e.getVerifiedAt(),
                e.getSettledAt(),
                e.getCreatedAt()
        );
    }
}
