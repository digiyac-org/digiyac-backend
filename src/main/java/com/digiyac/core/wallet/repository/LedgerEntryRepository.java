package com.digiyac.core.wallet.repository;

import com.digiyac.core.wallet.LedgerReferenceType;
import com.digiyac.core.wallet.entity.LedgerEntryEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntryEntity, UUID> {

    Optional<LedgerEntryEntity> findByIdempotencyKey(String idempotencyKey);

    boolean existsByReferenceTypeAndReferenceId(LedgerReferenceType referenceType, UUID referenceId);
}
