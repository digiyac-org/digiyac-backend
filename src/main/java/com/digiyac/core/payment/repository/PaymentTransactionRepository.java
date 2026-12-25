package com.digiyac.core.payment.repository;

import com.digiyac.core.payment.PaymentPurpose;
import com.digiyac.core.payment.PaymentStatus;
import com.digiyac.core.payment.entity.PaymentTransactionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentTransactionRepository extends JpaRepository<PaymentTransactionEntity, UUID> {

    Optional<PaymentTransactionEntity> findByReference(String reference);

    List<PaymentTransactionEntity> findTop50ByUserIdOrderByCreatedAtDesc(UUID userId);

    boolean existsByDeliveryOrderIdAndPurposeAndStatus(
            UUID deliveryOrderId,
            PaymentPurpose purpose,
            PaymentStatus status
    );

    Optional<PaymentTransactionEntity> findTopByDeliveryOrderIdAndPurposeOrderByCreatedAtDesc(
            UUID deliveryOrderId,
            PaymentPurpose purpose
    );
}
