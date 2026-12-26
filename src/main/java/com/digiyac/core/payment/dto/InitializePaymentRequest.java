package com.digiyac.core.payment.dto;

import com.digiyac.core.payment.PaymentChannel;
import com.digiyac.core.payment.PaymentPurpose;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record InitializePaymentRequest(
        @NotNull PaymentPurpose purpose,
        @NotNull PaymentChannel channel,
        @Min(100) Long amountMinor,
        UUID deliveryOrderId,
        @Email @Size(max = 160) String email,
        @Size(max = 24) String phoneNumber
) {}
