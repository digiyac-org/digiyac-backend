package com.digiyac.core.delivery;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface DeliveryOrderRepository extends JpaRepository<DeliveryOrderEntity, UUID> {

    Optional<DeliveryOrderEntity> findByTrackingCode(String trackingCode);

    List<DeliveryOrderEntity> findByRequesterIdOrderByCreatedAtDesc(UUID requesterId);

    List<DeliveryOrderEntity> findByRunnerIdAndStatusInOrderByCreatedAtDesc(UUID runnerId, Collection<OrderStatus> statuses);

    List<DeliveryOrderEntity> findByUniversityIdAndStatusOrderByCreatedAtAsc(UUID universityId, OrderStatus status);
}
