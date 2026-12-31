package com.digiyac.core.identity;

import java.util.UUID;

/**
 * Public cross-module contract exposed by {@code identity} to {@code delivery}, {@code dispatch}, and {@code wallet}.
 */
public interface IdentityFacade {

    UserSummary requireActiveUser(UUID userId);

    /**
     * Verifies both that the user is active (not suspended) and that the JWT's {@code ver} claim
     * still matches the user's persisted {@code token_version}.
     */
    default UserSummary requireActiveUserForSession(UUID userId, long tokenVersion) {
        return requireActiveUser(userId);
    }

    RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId);
}
