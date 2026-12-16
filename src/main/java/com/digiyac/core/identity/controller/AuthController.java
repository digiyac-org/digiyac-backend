package com.digiyac.core.identity.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.dto.GuestCheckoutRequest;
import com.digiyac.core.identity.dto.LoginRequest;
import com.digiyac.core.identity.dto.RegisterStudentRequest;
import com.digiyac.core.identity.service.IdentityService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final IdentityService identityService;

    public AuthController(IdentityService identityService) {
        this.identityService = identityService;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<AuthTokenResponse>> register(@Valid @RequestBody RegisterStudentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Student registered", identityService.registerStudent(request)));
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
    public ApiResponse<AuthTokenResponse> refresh(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok("Session refreshed", identityService.refreshSession(currentUser.userId()));
    }
}
