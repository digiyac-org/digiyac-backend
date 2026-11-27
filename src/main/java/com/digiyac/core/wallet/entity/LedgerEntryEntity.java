package com.digiyac.core.wallet.entity;

import com.digiyac.core.wallet.LedgerReferenceType;
import com.digiyac.core.wallet.dto.LedgerReceipt;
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
@Table(name = "ledger_entries")
public class LedgerEntryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "reference_type", nullable = false, length = 40)
    private LedgerReferenceType referenceType;

    @Column(name = "reference_id", nullable = false)
    private UUID referenceId;

    @Column(name = "description", nullable = false, length = 255)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntryEntity() {
    }

    public LedgerEntryEntity(
            String idempotencyKey,
            LedgerReferenceType referenceType,
            UUID referenceId,
            String description
    ) {
        this.idempotencyKey = idempotencyKey;
        this.referenceType = referenceType;
        this.referenceId = referenceId;
        this.description = description;
        this.createdAt = Instant.now();
    }

    public LedgerReceipt toReceipt() {
        return new LedgerReceipt(id, idempotencyKey, referenceType, referenceId, createdAt);
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public LedgerReferenceType getReferenceType() { return referenceType; }
    public UUID getReferenceId() { return referenceId; }
    public String getDescription() { return description; }
    public Instant getCreatedAt() { return createdAt; }
}
