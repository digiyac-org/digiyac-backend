package com.digiyac.core.payment.repository;

import com.digiyac.core.payment.PayoutChannel;
import com.digiyac.core.payment.entity.PayoutRecipientEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayoutRecipientRepository extends JpaRepository<PayoutRecipientEntity, UUID> {

    List<PayoutRecipientEntity> findByUserIdAndActiveTrueOrderByCreatedAtDesc(UUID userId);

    Optional<PayoutRecipientEntity> findByIdAndUserId(UUID id, UUID userId);

    Optional<PayoutRecipientEntity> findByUserIdAndChannelAndAccountNumber(
            UUID userId,
            PayoutChannel channel,
            String accountNumber
    );
}
