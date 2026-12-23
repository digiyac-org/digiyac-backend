package com.digiyac.core.delivery.repository;

import com.digiyac.core.delivery.TravelerTripStatus;
import com.digiyac.core.delivery.entity.TravelerTripEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TravelerTripRepository extends JpaRepository<TravelerTripEntity, UUID> {

    List<TravelerTripEntity> findByStatusAndAvailableSlotsGreaterThanAndDepartureAtAfterOrderByDepartureAtAsc(
            TravelerTripStatus status,
            int minSlots,
            Instant now
    );

    List<TravelerTripEntity> findByOriginCityIgnoreCaseAndDestinationCityIgnoreCaseAndStatusAndAvailableSlotsGreaterThanAndDepartureAtAfterOrderByDepartureAtAsc(
            String originCity,
            String destinationCity,
            TravelerTripStatus status,
            int minSlots,
            Instant now
    );

    List<TravelerTripEntity> findByTravelerUserIdOrderByDepartureAtDesc(UUID travelerUserId);
}
