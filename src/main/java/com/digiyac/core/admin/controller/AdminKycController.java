package com.digiyac.core.admin.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.identity.AdminIdentityFacade;
import com.digiyac.core.identity.AdminRunnerKycView;
import com.digiyac.core.identity.RunnerKycStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/runners/kyc")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminKycController {

    private final AdminIdentityFacade adminIdentityFacade;

    public AdminKycController(AdminIdentityFacade adminIdentityFacade) {
        this.adminIdentityFacade = adminIdentityFacade;
    }

    @GetMapping
    public ApiResponse<List<AdminRunnerKycView>> listApplications(
            @RequestParam(required = false) RunnerKycStatus status
    ) {
        return ApiResponse.ok(adminIdentityFacade.listRunnerKycApplications(status));
    }

    @PostMapping("/{userId}/approve")
    public ApiResponse<AdminRunnerKycView> approve(@PathVariable UUID userId) {
        return ApiResponse.ok(
                "Courier KYC approved",
                adminIdentityFacade.reviewRunnerKyc(userId, RunnerKycStatus.APPROVED)
        );
    }

    @PostMapping("/{userId}/reject")
    public ApiResponse<AdminRunnerKycView> reject(@PathVariable UUID userId) {
        return ApiResponse.ok(
                "Courier KYC rejected",
                adminIdentityFacade.reviewRunnerKyc(userId, RunnerKycStatus.REJECTED)
        );
    }

    @PostMapping("/{userId}/suspend")
    public ApiResponse<AdminRunnerKycView> suspend(@PathVariable UUID userId) {
        return ApiResponse.ok(
                "Courier suspended",
                adminIdentityFacade.reviewRunnerKyc(userId, RunnerKycStatus.SUSPENDED)
        );
    }
}
