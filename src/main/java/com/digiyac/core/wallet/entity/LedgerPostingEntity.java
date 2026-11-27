package com.digiyac.core.wallet.entity;

import com.digiyac.core.wallet.PostingDirection;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_postings")
public class LedgerPostingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "ledger_entry_id", nullable = false)
    private UUID ledgerEntryId;

    @Column(name = "wallet_account_id", nullable = false)
    private UUID walletAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, length = 6)
    private PostingDirection direction;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerPostingEntity() {
    }

    public LedgerPostingEntity(
            UUID ledgerEntryId,
            UUID walletAccountId,
            PostingDirection direction,
            long amountMinor
    ) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("amountMinor must be positive");
        }
        this.ledgerEntryId = ledgerEntryId;
        this.walletAccountId = walletAccountId;
        this.direction = direction;
        this.amountMinor = amountMinor;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public UUID getLedgerEntryId() { return ledgerEntryId; }
    public UUID getWalletAccountId() { return walletAccountId; }
    public PostingDirection getDirection() { return direction; }
    public long getAmountMinor() { return amountMinor; }
    public Instant getCreatedAt() { return createdAt; }
}
