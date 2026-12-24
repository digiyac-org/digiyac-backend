package com.digiyac.core.delivery.dto;

import com.digiyac.core.delivery.ParcelSize;
import com.digiyac.core.delivery.TravelerTripStatus;
import com.digiyac.core.delivery.entity.TravelerTripEntity;

import java.time.Instant;
import java.util.UUID;

public record TravelerTripResponse(
        UUID id,
        UUID travelerUserId,
        String travelerName,
        UUID universityId,
        String originCity,
        String destinationCity,
        String meetingPoint,
        String dropoffPoint,
        Instant departureAt,
        ParcelSize maxParcelSize,
        int totalSlots,
        int availableSlots,
        long askingFeeMinor,
        String currency,
        String transportNote,
        TravelerTripStatus status,
        Instant createdAt
) {
    public static TravelerTripResponse from(TravelerTripEntity entity, String travelerName) {
        return new TravelerTripResponse(
                entity.getId(),
                entity.getTravelerUserId(),
                travelerName,
                entity.getUniversityId(),
                entity.getOriginCity(),
                entity.getDestinationCity(),
                entity.getMeetingPoint(),
                entity.getDropoffPoint(),
                entity.getDepartureAt(),
                entity.getMaxParcelSize(),
                entity.getTotalSlots(),
                entity.getAvailableSlots(),
                entity.getAskingFeeMinor(),
                entity.getCurrency(),
                entity.getTransportNote(),
                entity.getStatus(),
                entity.getCreatedAt()
        );
    }
}
