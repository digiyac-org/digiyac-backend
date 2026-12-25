package com.digiyac.core.payment.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record RequestWithdrawalRequest(
        @NotNull UUID recipientId,
        @Min(100) long amountMinor,
        @Size(max = 200) String reason
) {}
