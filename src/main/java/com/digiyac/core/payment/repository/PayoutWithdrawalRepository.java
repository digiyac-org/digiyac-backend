package com.digiyac.core.payment.repository;

import com.digiyac.core.payment.entity.PayoutWithdrawalEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayoutWithdrawalRepository extends JpaRepository<PayoutWithdrawalEntity, UUID> {

    Optional<PayoutWithdrawalEntity> findByReference(String reference);

    List<PayoutWithdrawalEntity> findTop50ByUserIdOrderByCreatedAtDesc(UUID userId);
}
