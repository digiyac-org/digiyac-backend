package com.digiyac.core.wallet.repository;

import com.digiyac.core.wallet.entity.LedgerPostingEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LedgerPostingRepository extends JpaRepository<LedgerPostingEntity, UUID> {

    List<LedgerPostingEntity> findTop50ByWalletAccountIdOrderByCreatedAtDesc(UUID walletAccountId);
}
