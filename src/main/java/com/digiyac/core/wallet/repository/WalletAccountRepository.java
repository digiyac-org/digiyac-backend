package com.digiyac.core.wallet.repository;

import com.digiyac.core.wallet.AccountType;
import com.digiyac.core.wallet.entity.WalletAccountEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface WalletAccountRepository extends JpaRepository<WalletAccountEntity, UUID> {

    Optional<WalletAccountEntity> findByOwnerUserIdAndAccountTypeAndCurrency(
            UUID ownerUserId,
            AccountType accountType,
            String currency
    );

    Optional<WalletAccountEntity> findByOwnerUserIdIsNullAndAccountTypeAndCurrency(
            AccountType accountType,
            String currency
    );
}
