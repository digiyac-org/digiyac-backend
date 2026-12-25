package com.digiyac.core.payment.repository;

import com.digiyac.core.payment.entity.PaymentWebhookEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEventEntity, UUID> {

    Optional<PaymentWebhookEventEntity> findByEventKey(String eventKey);
}
