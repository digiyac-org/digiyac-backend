package com.digiyac.core.dispatch.repository;

import com.digiyac.core.dispatch.OfferStatus;
import com.digiyac.core.dispatch.entity.DispatchOfferEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchOfferRepository extends JpaRepository<DispatchOfferEntity, UUID> {
    List<DispatchOfferEntity> findByCourierIdAndStatusOrderByCreatedAtDesc(UUID courierId, OfferStatus status);

    List<DispatchOfferEntity> findByCourierIdOrderByCreatedAtDesc(UUID courierId);

    List<DispatchOfferEntity> findByDeliveryIdAndStatus(UUID deliveryId, OfferStatus status);

    List<DispatchOfferEntity> findByStatusAndExpiresAtBefore(OfferStatus status, Instant expiresAt);

    boolean existsByDeliveryIdAndCourierIdAndStatus(UUID deliveryId, UUID courierId, OfferStatus status);

    Optional<DispatchOfferEntity> findByDeliveryIdAndCourierIdAndStatus(
            UUID deliveryId, UUID courierId, OfferStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from DispatchOfferEntity o where o.id = :offerId")
    Optional<DispatchOfferEntity> findByIdForUpdate(@Param("offerId") UUID offerId);
}
