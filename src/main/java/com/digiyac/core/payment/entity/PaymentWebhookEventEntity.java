package com.digiyac.core.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_webhook_events")
public class PaymentWebhookEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_key", nullable = false, unique = true, length = 160)
    private String eventKey;

    @Column(name = "event_type", nullable = false, length = 80)
    private String eventType;

    @Column(name = "reference", length = 80)
    private String reference;

    @Column(name = "signature_valid", nullable = false)
    private boolean signatureValid;

    @Column(name = "processing_status", nullable = false, length = 24)
    private String processingStatus;

    @Column(name = "error_message", length = 240)
    private String errorMessage;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    protected PaymentWebhookEventEntity() {
    }

    public PaymentWebhookEventEntity(String eventKey, String eventType, String reference, boolean signatureValid, String processingStatus) {
        this.eventKey = eventKey;
        this.eventType = eventType;
        this.reference = reference;
        this.signatureValid = signatureValid;
        this.processingStatus = processingStatus;
        this.receivedAt = Instant.now();
    }

    public void markProcessed(String status, String errorMessage) {
        this.processingStatus = status;
        this.errorMessage = errorMessage == null || errorMessage.length() <= 240 ? errorMessage : errorMessage.substring(0, 240);
        this.processedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getEventKey() { return eventKey; }
    public String getEventType() { return eventType; }
    public String getReference() { return reference; }
    public boolean isSignatureValid() { return signatureValid; }
    public String getProcessingStatus() { return processingStatus; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getProcessedAt() { return processedAt; }
}
