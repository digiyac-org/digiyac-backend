package com.digiyac.core.campus.dto;

import com.digiyac.core.campus.entity.CampusLandmarkEntity;

import java.time.Instant;
import java.util.UUID;

public record CampusLandmarkResponse(
        UUID id,
        UUID universityId,
        String name,
        String zoneCode,
        double lat,
        double lng,
        boolean active,
        Instant createdAt
) {
    public static CampusLandmarkResponse from(CampusLandmarkEntity entity) {
        return new CampusLandmarkResponse(
                entity.getId(),
                entity.getUniversityId(),
                entity.getName(),
                entity.getZoneCode(),
                entity.getLat(),
                entity.getLng(),
                entity.isActive(),
                entity.getCreatedAt()
        );
    }
}
