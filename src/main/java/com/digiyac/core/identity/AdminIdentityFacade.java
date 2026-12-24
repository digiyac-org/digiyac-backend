package com.digiyac.core.identity;

import java.util.List;
import java.util.UUID;

/**
 * Public cross-module contract exposed by {@code identity} to {@code admin} for courier KYC review and bootstrap.
 */
public interface AdminIdentityFacade {

    List<AdminRunnerKycView> listRunnerKycApplications(RunnerKycStatus status);

    AdminRunnerKycView reviewRunnerKyc(UUID runnerUserId, RunnerKycStatus targetStatus);

    boolean bootstrapSuperAdminIfConfigured(String email, String phone, String rawPassword, String fullName);
}
