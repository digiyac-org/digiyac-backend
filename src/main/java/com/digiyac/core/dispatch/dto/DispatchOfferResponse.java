package com.digiyac.core.dispatch.dto;

import com.digiyac.core.dispatch.OfferStatus;
import com.digiyac.core.dispatch.entity.DispatchOfferEntity;

import java.time.Instant;
import java.util.UUID;

public record DispatchOfferResponse(
        UUID id,
        UUID deliveryId,
        UUID courierId,
        OfferStatus status,
        int waveNumber,
        int attemptNumber,
        Instant createdAt,
        Instant expiresAt,
        Instant respondedAt
) {
    public static DispatchOfferResponse from(DispatchOfferEntity entity) {
        return new DispatchOfferResponse(
                entity.getId(),
                entity.getDeliveryId(),
                entity.getCourierId(),
                entity.getStatus(),
                entity.getWaveNumber(),
                entity.getAttemptNumber(),
                entity.getCreatedAt(),
                entity.getExpiresAt(),
                entity.getRespondedAt()
        );
    }
}
