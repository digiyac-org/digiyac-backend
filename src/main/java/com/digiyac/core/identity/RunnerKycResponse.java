package com.digiyac.core.identity;

import java.math.BigDecimal;
import java.util.UUID;

public record RunnerKycResponse(
        UUID userId,
        UUID universityId,
        String matricNumber,
        TransportMode transportMode,
        RunnerKycStatus kycStatus,
        int trustTier,
        BigDecimal ratingAvg,
        boolean online
) {
    static RunnerKycResponse from(RunnerProfileEntity entity) {
        return new RunnerKycResponse(
                entity.getUserId(),
                entity.getUniversityId(),
                entity.getMatricNumber(),
                entity.getTransportMode(),
                entity.getKycStatus(),
                entity.getTrustTier(),
                entity.getRatingAvg(),
                entity.isOnline()
        );
    }
}
