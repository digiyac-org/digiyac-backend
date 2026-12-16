package com.digiyac.core.campus.dto;

import com.digiyac.core.campus.entity.CampusLandmarkEntity;

import java.time.Instant;
import java.util.UUID;

public record LandmarkResponse(
        UUID id,
        UUID universityId,
        String name,
        String zoneCode,
        double lat,
        double lng,
        boolean active,
        Instant createdAt
) {
    public static LandmarkResponse from(CampusLandmarkEntity entity) {
        return new LandmarkResponse(
                entity.getId(),
                entity.getUniversityId(),
                entity.getName(),
                entity.getZoneCode(),
                entity.getLocation().getY(),
                entity.getLocation().getX(),
                entity.isActive(),
                entity.getCreatedAt()
        );
    }
}
