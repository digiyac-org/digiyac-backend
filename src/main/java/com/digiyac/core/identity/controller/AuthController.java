package com.digiyac.core.identity.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.dto.GuestCheckoutRequest;
import com.digiyac.core.identity.dto.LoginRequest;
import com.digiyac.core.identity.dto.LogoutRequest;
import com.digiyac.core.identity.dto.OtpChallengeResponse;
import com.digiyac.core.identity.dto.OtpRequestDto;
import com.digiyac.core.identity.dto.OtpVerifyRequest;
import com.digiyac.core.identity.dto.OtpVerifyResponse;
import com.digiyac.core.identity.dto.PasswordResetConfirmRequest;
import com.digiyac.core.identity.dto.PasswordResetRequest;
import com.digiyac.core.identity.dto.RefreshTokenRequest;
import com.digiyac.core.identity.dto.RegisterUserRequest;
import com.digiyac.core.identity.service.AuthSessionService;
import com.digiyac.core.identity.service.IdentityService;
import com.digiyac.core.identity.service.OtpVerificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final int MAX_OPTIONAL_AUTH_BODY_BYTES = 4096;
    private static final int MAX_REFRESH_TOKEN_LENGTH = 256;

    private final IdentityService identityService;
    private final AuthSessionService authSessionService;
    private final ObjectMapper objectMapper;
    private final java.util.function.Supplier<OtpVerificationService> otpVerificationServiceSupplier;

    public AuthController(
            IdentityService identityService,
            AuthSessionService authSessionService,
            ObjectMapper objectMapper
    ) {
        this(identityService, authSessionService, objectMapper, (OtpVerificationService) null);
    }

    public AuthController(
            IdentityService identityService,
            AuthSessionService authSessionService,
            ObjectMapper objectMapper,
            OtpVerificationService otpVerificationService
    ) {
        this.identityService = identityService;
        this.authSessionService = authSessionService;
        this.objectMapper = objectMapper;
        this.otpVerificationServiceSupplier = () -> otpVerificationService;
    }

    @Autowired
    public AuthController(
            IdentityService identityService,
            AuthSessionService authSessionService,
            ObjectMapper objectMapper,
            ObjectProvider<OtpVerificationService> otpVerificationServiceProvider
    ) {
        this.identityService = identityService;
        this.authSessionService = authSessionService;
        this.objectMapper = objectMapper;
        this.otpVerificationServiceSupplier = () ->
                otpVerificationServiceProvider != null ? otpVerificationServiceProvider.getIfAvailable() : null;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<AuthTokenResponse>> register(@Valid @RequestBody RegisterUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Account registered", identityService.registerCustomer(request)));
    }

    @PostMapping("/login")
    public ApiResponse<AuthTokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return ApiResponse.ok("Authenticated", identityService.login(request));
    }

    @PostMapping("/guest")
    public ApiResponse<AuthTokenResponse> guestCheckout(@Valid @RequestBody GuestCheckoutRequest request) {
        return ApiResponse.ok("Guest session issued", identityService.guestCheckoutAuth(request));
    }

    @GetMapping("/me")
    public ApiResponse<UserSummary> me(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(identityService.requireActiveUser(currentUser.userId()));
    }

    @PostMapping("/refresh")
    public ApiResponse<AuthTokenResponse> refresh(
            HttpServletRequest httpRequest,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        RefreshTokenRequest request = readOptionalJsonBody(httpRequest, RefreshTokenRequest.class);
        if (request != null && request.refreshToken() != null && !request.refreshToken().isBlank()) {
            String rawRefresh = request.refreshToken().trim();
            if (rawRefresh.length() > MAX_REFRESH_TOKEN_LENGTH) {
                throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid refresh token");
            }
            return ApiResponse.ok("Session refreshed", authSessionService.refreshWithToken(rawRefresh));
        }
        if (currentUser != null) {
            return ApiResponse.ok("Session refreshed", identityService.refreshSession(currentUser.userId()));
        }
        throw DomainException.unauthorized("Refresh token or active session is required");
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            HttpServletRequest httpRequest
    ) {
        if (currentUser == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        LogoutRequest request = readOptionalJsonBody(httpRequest, LogoutRequest.class);
        String rawRefresh = request != null && request.refreshToken() != null ? request.refreshToken().trim() : null;
        if (rawRefresh != null && rawRefresh.length() > MAX_REFRESH_TOKEN_LENGTH) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid refresh token");
        }
        authSessionService.logout(currentUser.userId(), extractBearerToken(authHeader), rawRefresh);
        return ApiResponse.ok("Logged out", null);
    }

    @PostMapping("/logout-all")
    public ApiResponse<Void> logoutAll(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        if (currentUser == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        authSessionService.logoutAll(currentUser.userId(), extractBearerToken(authHeader));
        return ApiResponse.ok("All sessions revoked", null);
    }

    @PostMapping("/password-reset/request")
    public ApiResponse<Void> requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        authSessionService.requestPasswordReset(request.identifier());
        return ApiResponse.ok(
                "If an account matches those details, password reset instructions have been sent.",
                null
        );
    }

    @PostMapping("/password-reset/confirm")
    public ApiResponse<Void> confirmPasswordReset(@Valid @RequestBody PasswordResetConfirmRequest request) {
        authSessionService.confirmPasswordReset(request.token(), request.newPassword());
        return ApiResponse.ok("Password has been reset; please sign in with your new password.", null);
    }

    @PostMapping("/otp/request")
    public ApiResponse<OtpChallengeResponse> requestOtp(@Valid @RequestBody OtpRequestDto request) {
        OtpVerificationService otpService = requireOtpService();
        return ApiResponse.ok("Verification code sent", otpService.requestOtp(request));
    }

    @PostMapping("/otp/verify")
    public ApiResponse<OtpVerifyResponse> verifyOtp(@Valid @RequestBody OtpVerifyRequest request) {
        OtpVerificationService otpService = requireOtpService();
        return ApiResponse.ok("Verification successful", otpService.verifyOtp(request));
    }

    private OtpVerificationService requireOtpService() {
        OtpVerificationService service = otpVerificationServiceSupplier.get();
        if (service == null) {
            throw new DomainException(HttpStatus.SERVICE_UNAVAILABLE, "OTP verification service is unavailable");
        }
        return service;
    }

    private <T> T readOptionalJsonBody(HttpServletRequest request, Class<T> targetType) {
        if (request == null) {
            return null;
        }
        if (request.getContentLengthLong() > MAX_OPTIONAL_AUTH_BODY_BYTES) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Request payload too large");
        }
        try {
            InputStream in = request.getInputStream();
            byte[] raw = in.readNBytes(MAX_OPTIONAL_AUTH_BODY_BYTES + 1);
            if (raw.length > MAX_OPTIONAL_AUTH_BODY_BYTES) {
                throw new DomainException(HttpStatus.BAD_REQUEST, "Request payload too large");
            }
            if (raw.length == 0) {
                return null;
            }
            String body = new String(raw, StandardCharsets.UTF_8).trim();
            if (body.isEmpty()) {
                return null;
            }
            return objectMapper.readValue(body, targetType);
        } catch (DomainException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid JSON request body");
        }
    }

    private static String extractBearerToken(String authHeader) {
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }
}
