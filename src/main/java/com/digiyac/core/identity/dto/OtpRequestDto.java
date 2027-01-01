package com.digiyac.core.identity.dto;

import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record OtpRequestDto(
        @NotNull OtpChannel channel,
        @NotNull OtpPurpose purpose,
        @NotBlank @Size(max = 160) String destination
) {
}
