package com.digiyac.core.delivery.repository;

import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryOrderRepository extends JpaRepository<DeliveryOrderEntity, UUID> {

    Optional<DeliveryOrderEntity> findByTrackingCode(String trackingCode);

    List<DeliveryOrderEntity> findByRequesterIdOrderByCreatedAtDesc(UUID requesterId);

    List<DeliveryOrderEntity> findByRunnerIdAndStatusInOrderByCreatedAtDesc(UUID runnerId, Collection<OrderStatus> statuses);

    List<DeliveryOrderEntity> findByRunnerIdAndFulfillmentModeAndStatusInOrderByCreatedAtDesc(
            UUID runnerId, FulfillmentMode fulfillmentMode, Collection<OrderStatus> statuses);

    List<DeliveryOrderEntity> findByUniversityIdAndStatusOrderByCreatedAtAsc(UUID universityId, OrderStatus status);

    List<DeliveryOrderEntity> findByStatusOrderByCreatedAtAsc(OrderStatus status);

    List<DeliveryOrderEntity> findByFulfillmentModeAndStatusAndUpdatedAtBefore(
            FulfillmentMode fulfillmentMode, OrderStatus status, Instant cutoff);

    List<DeliveryOrderEntity> findByFulfillmentModeAndStatusAndCreatedAtBefore(
            FulfillmentMode fulfillmentMode, OrderStatus status, Instant cutoff);
}
