package com.digiyac.core.payment.dto;

import com.digiyac.core.payment.PayoutChannel;
import com.digiyac.core.payment.entity.PayoutRecipientEntity;

import java.time.Instant;
import java.util.UUID;

public record PayoutRecipientResponse(
        UUID id,
        PayoutChannel channel,
        String bankCode,
        String accountNumber,
        String accountName,
        String currency,
        String paystackRecipientCode,
        boolean active,
        Instant createdAt
) {
    public static PayoutRecipientResponse from(PayoutRecipientEntity e) {
        return new PayoutRecipientResponse(
                e.getId(),
                e.getChannel(),
                e.getBankCode(),
                e.getAccountNumber(),
                e.getAccountName(),
                e.getCurrency(),
                e.getPaystackRecipientCode(),
                e.isActive(),
                e.getCreatedAt()
        );
    }
}
