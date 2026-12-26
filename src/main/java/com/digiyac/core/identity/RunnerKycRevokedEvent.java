package com.digiyac.core.identity;

import java.util.UUID;

/**
 * Published when an admin rejects or suspends a courier's KYC so dispatch evicts presence and offers immediately.
 */
public record RunnerKycRevokedEvent(UUID runnerUserId, UUID universityId) {
}
