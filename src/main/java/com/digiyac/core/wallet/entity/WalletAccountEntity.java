package com.digiyac.core.wallet.entity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.wallet.AccountType;
import com.digiyac.core.wallet.PostingDirection;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wallet_accounts")
public class WalletAccountEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_user_id")
    private UUID ownerUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 40)
    private AccountType accountType;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Column(name = "debt_limit_minor", nullable = false)
    private long debtLimitMinor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected WalletAccountEntity() {
    }

    public WalletAccountEntity(UUID ownerUserId, AccountType accountType, String currency, long debtLimitMinor) {
        if (debtLimitMinor < 0) {
            throw new IllegalArgumentException("debtLimitMinor must be non-negative");
        }
        this.ownerUserId = ownerUserId;
        this.accountType = accountType;
        this.currency = currency.toUpperCase();
        this.balanceMinor = 0L;
        this.debtLimitMinor = debtLimitMinor;
        this.createdAt = Instant.now();
    }

    public long applyPosting(PostingDirection direction, long amountMinor) {
        long delta = this.accountType.signedDelta(direction, amountMinor);
        long nextBalance = Math.addExact(this.balanceMinor, delta);

        if ((this.accountType == AccountType.SYSTEM_ESCROW_LIABILITY || this.accountType == AccountType.USER_LOCKED)
                && nextBalance < 0) {
            throw DomainException.conflict("Insufficient balance in " + this.accountType);
        }

        this.balanceMinor = nextBalance;
        return delta;
    }

    public boolean isCashDeliveriesLocked() {
        return this.accountType == AccountType.USER_AVAILABLE
                && this.balanceMinor <= -this.debtLimitMinor;
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public UUID getOwnerUserId() { return ownerUserId; }
    public AccountType getAccountType() { return accountType; }
    public String getCurrency() { return currency; }
    public long getBalanceMinor() { return balanceMinor; }
    public long getDebtLimitMinor() { return debtLimitMinor; }
    public Instant getCreatedAt() { return createdAt; }
    public long getVersion() { return version; }
}
