package com.digiyac.core.identity.dto;

import com.digiyac.core.identity.TransportMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record SubmitRunnerKycRequest(
        @NotNull UUID universityId,
        @NotBlank String nationalIdNumber,
        @NotBlank String bankCode,
        @NotBlank String accountNumber,
        @NotBlank String idDocumentUrl,
        @NotBlank String liveSelfieUrl,
        @NotBlank String guarantorPhone,
        @NotNull TransportMode transportMode
) {
}
