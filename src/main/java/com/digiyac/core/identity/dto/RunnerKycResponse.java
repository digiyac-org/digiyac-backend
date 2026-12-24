package com.digiyac.core.identity.dto;

import com.digiyac.core.identity.RunnerKycStatus;
import com.digiyac.core.identity.TransportMode;
import com.digiyac.core.identity.entity.RunnerProfileEntity;

import java.math.BigDecimal;
import java.util.UUID;

public record RunnerKycResponse(
        UUID userId,
        UUID universityId,
        String nationalIdNumber,
        TransportMode transportMode,
        RunnerKycStatus kycStatus,
        int trustTier,
        BigDecimal ratingAvg,
        boolean online
) {
    public static RunnerKycResponse from(RunnerProfileEntity entity) {
        return new RunnerKycResponse(
                entity.getUserId(),
                entity.getUniversityId(),
                entity.getNationalIdNumber(),
                entity.getTransportMode(),
                entity.getKycStatus(),
                entity.getTrustTier(),
                entity.getRatingAvg(),
                entity.isOnline()
        );
    }
}
