package com.digiyac.core.campus.dto;

import com.digiyac.core.campus.entity.UniversityEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record UniversityResponse(
        UUID id,
        String name,
        String slug,
        String currency,
        long baseFeeMinor,
        int commissionBps,
        long debtLimitMinor,
        BigDecimal surgeMultiplier,
        boolean active,
        boolean campusBoundaryConfigured,
        Instant createdAt,
        Instant updatedAt
) {
    public static UniversityResponse from(UniversityEntity entity) {
        return new UniversityResponse(
                entity.getId(),
                entity.getName(),
                entity.getSlug(),
                entity.getCurrency(),
                entity.getBaseFeeMinor(),
                entity.getCommissionBps(),
                entity.getDebtLimitMinor(),
                entity.getSurgeMultiplier(),
                entity.isActive(),
                entity.getCampusBoundary() != null,
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
