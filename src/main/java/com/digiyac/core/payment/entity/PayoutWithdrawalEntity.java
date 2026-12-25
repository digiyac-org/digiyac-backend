package com.digiyac.core.payment.entity;

import com.digiyac.core.payment.WithdrawalStatus;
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
@Table(name = "payout_withdrawals")
public class PayoutWithdrawalEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reference", nullable = false, unique = true, length = 80)
    private String reference;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "recipient_id", nullable = false)
    private UUID recipientId;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private WithdrawalStatus status;

    @Column(name = "paystack_transfer_code", length = 80)
    private String paystackTransferCode;

    @Column(name = "provider_status", length = 40)
    private String providerStatus;

    @Column(name = "reason", length = 200)
    private String reason;

    @Column(name = "failure_reason", length = 240)
    private String failureReason;

    @Column(name = "ledger_hold_entry_id")
    private UUID ledgerHoldEntryId;

    @Column(name = "ledger_final_entry_id")
    private UUID ledgerFinalEntryId;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PayoutWithdrawalEntity() {
    }

    public PayoutWithdrawalEntity(
            String reference,
            UUID userId,
            UUID recipientId,
            long amountMinor,
            String currency,
            String reason
    ) {
        this.reference = reference;
        this.userId = userId;
        this.recipientId = recipientId;
        this.amountMinor = amountMinor;
        this.currency = currency.toUpperCase();
        this.status = WithdrawalStatus.PENDING;
        this.reason = reason;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void markHoldPlaced(UUID ledgerHoldEntryId) {
        this.ledgerHoldEntryId = ledgerHoldEntryId;
        this.updatedAt = Instant.now();
    }

    public void markProcessing(String transferCode, String providerStatus) {
        if (this.status == WithdrawalStatus.SUCCESS || this.status == WithdrawalStatus.FAILED || this.status == WithdrawalStatus.REVERSED) {
            return;
        }
        this.status = WithdrawalStatus.PROCESSING;
        this.paystackTransferCode = transferCode;
        this.providerStatus = providerStatus;
        this.updatedAt = Instant.now();
    }

    public void markSuccess(String providerStatus, UUID ledgerFinalEntryId) {
        this.status = WithdrawalStatus.SUCCESS;
        this.providerStatus = providerStatus;
        this.ledgerFinalEntryId = ledgerFinalEntryId;
        this.failureReason = null;
        Instant now = Instant.now();
        this.completedAt = now;
        this.updatedAt = now;
    }

    public void markFailed(String reason, String providerStatus, UUID ledgerFinalEntryId) {
        this.status = WithdrawalStatus.FAILED;
        this.failureReason = truncate(reason, 240);
        this.providerStatus = providerStatus;
        this.ledgerFinalEntryId = ledgerFinalEntryId;
        Instant now = Instant.now();
        this.completedAt = now;
        this.updatedAt = now;
    }

    public void markReversed(String reason, String providerStatus, UUID ledgerFinalEntryId) {
        this.status = WithdrawalStatus.REVERSED;
        this.failureReason = truncate(reason, 240);
        this.providerStatus = providerStatus;
        this.ledgerFinalEntryId = ledgerFinalEntryId;
        Instant now = Instant.now();
        this.completedAt = now;
        this.updatedAt = now;
    }

    private static String truncate(String val, int max) {
        if (val == null) return null;
        return val.length() <= max ? val : val.substring(0, max);
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public String getReference() { return reference; }
    public UUID getUserId() { return userId; }
    public UUID getRecipientId() { return recipientId; }
    public long getAmountMinor() { return amountMinor; }
    public String getCurrency() { return currency; }
    public WithdrawalStatus getStatus() { return status; }
    public String getPaystackTransferCode() { return paystackTransferCode; }
    public String getProviderStatus() { return providerStatus; }
    public String getReason() { return reason; }
    public String getFailureReason() { return failureReason; }
    public UUID getLedgerHoldEntryId() { return ledgerHoldEntryId; }
    public UUID getLedgerFinalEntryId() { return ledgerFinalEntryId; }
    public Instant getCompletedAt() { return completedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
