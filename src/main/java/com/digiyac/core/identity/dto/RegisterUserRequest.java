package com.digiyac.core.identity.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record RegisterUserRequest(
        @NotBlank String fullName,
        @NotBlank String phone,
        @NotBlank @Email String email,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotNull UUID universityId,
        @Size(max = 256) String otpVerificationToken
) {
    @JsonCreator
    public RegisterUserRequest {
    }

    @JsonIgnore
    public RegisterUserRequest(
            String fullName,
            String phone,
            String email,
            String password,
            UUID universityId
    ) {
        this(fullName, phone, email, password, universityId, null);
    }
}
