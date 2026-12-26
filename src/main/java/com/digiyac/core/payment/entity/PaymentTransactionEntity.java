package com.digiyac.core.payment.entity;

import com.digiyac.core.payment.PaymentChannel;
import com.digiyac.core.payment.PaymentPurpose;
import com.digiyac.core.payment.PaymentStatus;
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
@Table(name = "payment_transactions")
public class PaymentTransactionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reference", nullable = false, unique = true, length = 80)
    private String reference;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 32)
    private PaymentPurpose purpose;

    @Column(name = "provider", nullable = false, length = 24)
    private String provider;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 24)
    private PaymentChannel channel;

    @Column(name = "delivery_order_id")
    private UUID deliveryOrderId;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private PaymentStatus status;

    @Column(name = "customer_email", nullable = false, length = 160)
    private String customerEmail;

    @Column(name = "phone_number", length = 24)
    private String phoneNumber;

    @Column(name = "authorization_url")
    private String authorizationUrl;

    @Column(name = "access_code", length = 120)
    private String accessCode;

    @Column(name = "provider_reference", length = 120)
    private String providerReference;

    @Column(name = "display_text", length = 240)
    private String displayText;

    @Column(name = "gateway_response", length = 240)
    private String gatewayResponse;

    @Column(name = "failure_reason", length = 240)
    private String failureReason;

    @Column(name = "ledger_entry_id")
    private UUID ledgerEntryId;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentTransactionEntity() {
    }

    public PaymentTransactionEntity(
            String reference,
            UUID userId,
            PaymentPurpose purpose,
            PaymentChannel channel,
            UUID deliveryOrderId,
            long amountMinor,
            String currency,
            String customerEmail,
            String phoneNumber
    ) {
        this.reference = reference;
        this.userId = userId;
        this.purpose = purpose;
        this.provider = "PAYSTACK";
        this.channel = channel;
        this.deliveryOrderId = deliveryOrderId;
        this.amountMinor = amountMinor;
        this.currency = currency.toUpperCase();
        this.status = PaymentStatus.INITIALIZED;
        this.customerEmail = customerEmail;
        this.phoneNumber = phoneNumber;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void markInitialized(String authorizationUrl, String accessCode, String providerReference, String displayText, boolean pendingPrompt) {
        this.authorizationUrl = authorizationUrl;
        this.accessCode = accessCode;
        this.providerReference = providerReference;
        this.displayText = displayText;
        this.status = pendingPrompt ? PaymentStatus.PENDING : PaymentStatus.INITIALIZED;
        this.updatedAt = Instant.now();
    }

    public boolean isSettled() {
        return this.status == PaymentStatus.SUCCESS || this.status == PaymentStatus.CREDITED_TO_WALLET;
    }

    public void markSuccess(String providerReference, String gatewayResponse, UUID ledgerEntryId) {
        this.status = PaymentStatus.SUCCESS;
        if (providerReference != null && !providerReference.isBlank()) {
            this.providerReference = providerReference;
        }
        this.gatewayResponse = truncate(gatewayResponse, 240);
        this.failureReason = null;
        this.ledgerEntryId = ledgerEntryId;
        Instant now = Instant.now();
        this.verifiedAt = now;
        this.settledAt = now;
        this.updatedAt = now;
    }

    public void markCreditedToWallet(String providerReference, String gatewayResponse, UUID ledgerEntryId) {
        this.status = PaymentStatus.CREDITED_TO_WALLET;
        if (providerReference != null && !providerReference.isBlank()) {
            this.providerReference = providerReference;
        }
        this.gatewayResponse = truncate(gatewayResponse, 240);
        this.failureReason = null;
        this.ledgerEntryId = ledgerEntryId;
        Instant now = Instant.now();
        this.verifiedAt = now;
        this.settledAt = now;
        this.updatedAt = now;
    }

    public void markPending(String gatewayResponse) {
        if (isSettled()) {
            return;
        }
        this.status = PaymentStatus.PENDING;
        this.gatewayResponse = truncate(gatewayResponse, 240);
        this.updatedAt = Instant.now();
    }

    public void markFailed(String reason, String gatewayResponse) {
        if (isSettled()) {
            return;
        }
        this.status = PaymentStatus.FAILED;
        this.failureReason = truncate(reason, 240);
        this.gatewayResponse = truncate(gatewayResponse, 240);
        this.verifiedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public void markAbandoned(String gatewayResponse) {
        if (isSettled()) {
            return;
        }
        this.status = PaymentStatus.ABANDONED;
        this.gatewayResponse = truncate(gatewayResponse, 240);
        this.verifiedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    private static String truncate(String val, int max) {
        if (val == null) return null;
        return val.length() <= max ? val : val.substring(0, max);
    }

    public UUID getId() { return id; }
    public String getReference() { return reference; }
    public UUID getUserId() { return userId; }
    public PaymentPurpose getPurpose() { return purpose; }
    public String getProvider() { return provider; }
    public PaymentChannel getChannel() { return channel; }
    public UUID getDeliveryOrderId() { return deliveryOrderId; }
    public long getAmountMinor() { return amountMinor; }
    public String getCurrency() { return currency; }
    public PaymentStatus getStatus() { return status; }
    public String getCustomerEmail() { return customerEmail; }
    public String getPhoneNumber() { return phoneNumber; }
    public String getAuthorizationUrl() { return authorizationUrl; }
    public String getAccessCode() { return accessCode; }
    public String getProviderReference() { return providerReference; }
    public String getDisplayText() { return displayText; }
    public String getGatewayResponse() { return gatewayResponse; }
    public String getFailureReason() { return failureReason; }
    public UUID getLedgerEntryId() { return ledgerEntryId; }
    public Instant getVerifiedAt() { return verifiedAt; }
    public Instant getSettledAt() { return settledAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
