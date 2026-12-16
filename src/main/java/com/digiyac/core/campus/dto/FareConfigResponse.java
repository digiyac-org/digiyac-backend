package com.digiyac.core.campus.dto;

import com.digiyac.core.campus.entity.UniversityFareConfigEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FareConfigResponse(
        UUID id,
        UUID universityId,
        String currency,
        long baseFeeMinor,
        long includedDistanceMeters,
        long additionalFeeMinor,
        long minimumFeeMinor,
        int commissionBps,
        BigDecimal surgeMultiplier,
        boolean active,
        Instant createdAt,
        Instant updatedAt
) {
    public static FareConfigResponse from(UniversityFareConfigEntity entity) {
        return new FareConfigResponse(
                entity.getId(),
                entity.getUniversityId(),
                entity.getCurrency(),
                entity.getBaseFeeMinor(),
                entity.getIncludedDistanceMeters(),
                entity.getAdditionalFeeMinor(),
                entity.getMinimumFeeMinor(),
                entity.getCommissionBps(),
                entity.getSurgeMultiplier(),
                entity.isActive(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
