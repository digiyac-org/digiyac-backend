package com.digiyac.core.dispatch.repository;

import com.digiyac.core.dispatch.entity.DispatchAttemptEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchAttemptRepository extends JpaRepository<DispatchAttemptEntity, UUID> {
    Optional<DispatchAttemptEntity> findByDeliveryIdAndAttemptNumber(UUID deliveryId, int attemptNumber);
    List<DispatchAttemptEntity> findByDeliveryIdOrderByAttemptNumberDesc(UUID deliveryId);
}
