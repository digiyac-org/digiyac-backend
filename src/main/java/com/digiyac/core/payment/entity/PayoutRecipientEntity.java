package com.digiyac.core.payment.entity;

import com.digiyac.core.payment.PayoutChannel;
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
@Table(name = "payout_recipients")
public class PayoutRecipientEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 24)
    private PayoutChannel channel;

    @Column(name = "bank_code", nullable = false, length = 16)
    private String bankCode;

    @Column(name = "account_number", nullable = false, length = 32)
    private String accountNumber;

    @Column(name = "account_name", nullable = false, length = 160)
    private String accountName;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "paystack_recipient_code", nullable = false, unique = true, length = 80)
    private String paystackRecipientCode;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PayoutRecipientEntity() {
    }

    public PayoutRecipientEntity(
            UUID userId,
            PayoutChannel channel,
            String bankCode,
            String accountNumber,
            String accountName,
            String currency,
            String paystackRecipientCode
    ) {
        this.userId = userId;
        this.channel = channel;
        this.bankCode = bankCode;
        this.accountNumber = accountNumber;
        this.accountName = accountName;
        this.currency = currency.toUpperCase();
        this.paystackRecipientCode = paystackRecipientCode;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public PayoutChannel getChannel() { return channel; }
    public String getBankCode() { return bankCode; }
    public String getAccountNumber() { return accountNumber; }
    public String getAccountName() { return accountName; }
    public String getCurrency() { return currency; }
    public String getPaystackRecipientCode() { return paystackRecipientCode; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
