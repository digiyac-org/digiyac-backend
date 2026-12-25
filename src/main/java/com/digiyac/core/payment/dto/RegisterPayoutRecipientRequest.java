package com.digiyac.core.payment.dto;

import com.digiyac.core.payment.PayoutChannel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RegisterPayoutRecipientRequest(
        @NotNull PayoutChannel channel,
        @NotBlank @Size(max = 32) String accountNumber,
        @NotBlank @Size(max = 160) String accountName
) {}
