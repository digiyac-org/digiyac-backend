package com.digiyac.core.identity.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.dto.RunnerKycResponse;
import com.digiyac.core.identity.dto.SubmitRunnerKycRequest;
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
@RequestMapping("/api/v1/runners")
public class RunnerIdentityController {

    private final IdentityService identityService;

    public RunnerIdentityController(IdentityService identityService) {
        this.identityService = identityService;
    }

    @PostMapping("/kyc")
    public ResponseEntity<ApiResponse<RunnerKycResponse>> submitKyc(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody SubmitRunnerKycRequest request
    ) {
        RunnerKycResponse response = identityService.submitRunnerKyc(currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Runner KYC submitted for admin review", response));
    }

    @GetMapping("/kyc/me")
    public ApiResponse<RunnerKycResponse> myKyc(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(identityService.getMyRunnerKyc(currentUser.userId()));
    }
}
