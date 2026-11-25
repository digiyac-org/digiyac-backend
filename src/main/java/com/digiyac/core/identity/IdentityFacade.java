package com.digiyac.core.identity;

import java.util.UUID;

/**
 * Public cross-module contract exposed by {@code identity} to {@code delivery}, {@code dispatch}, and {@code wallet}.
 */
public interface IdentityFacade {

    UserSummary requireActiveUser(UUID userId);

    RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId);
}
