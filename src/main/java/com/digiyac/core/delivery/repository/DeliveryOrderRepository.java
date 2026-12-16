package com.digiyac.core.delivery.repository;

import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryOrderRepository extends JpaRepository<DeliveryOrderEntity, UUID> {

    Optional<DeliveryOrderEntity> findByTrackingCode(String trackingCode);

    List<DeliveryOrderEntity> findByRequesterIdOrderByCreatedAtDesc(UUID requesterId);

    List<DeliveryOrderEntity> findByRunnerIdAndStatusInOrderByCreatedAtDesc(UUID runnerId, Collection<OrderStatus> statuses);

    List<DeliveryOrderEntity> findByUniversityIdAndStatusOrderByCreatedAtAsc(UUID universityId, OrderStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DeliveryOrderEntity d where d.id = :orderId")
    Optional<DeliveryOrderEntity> findByIdForUpdate(@Param("orderId") UUID orderId);
}
