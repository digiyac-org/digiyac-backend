package com.digiyac.core.wallet.repository;

import com.digiyac.core.wallet.AccountType;
import com.digiyac.core.wallet.entity.WalletAccountEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface WalletAccountRepository extends JpaRepository<WalletAccountEntity, UUID> {

    Optional<WalletAccountEntity> findByOwnerUserIdAndAccountTypeAndCurrency(
            UUID ownerUserId,
            AccountType accountType,
            String currency
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM WalletAccountEntity a WHERE a.ownerUserId = :ownerUserId AND a.accountType = :accountType AND a.currency = :currency")
    Optional<WalletAccountEntity> findForUpdateByOwnerUserIdAndAccountTypeAndCurrency(
            @Param("ownerUserId") UUID ownerUserId,
            @Param("accountType") AccountType accountType,
            @Param("currency") String currency
    );

    Optional<WalletAccountEntity> findByOwnerUserIdIsNullAndAccountTypeAndCurrency(
            AccountType accountType,
            String currency
    );
}
