package com.digiyac.core.dispatch.entity;

import com.digiyac.core.dispatch.OfferStatus;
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
@Table(name = "dispatch_offers")
public class DispatchOfferEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "delivery_id", nullable = false)
    private UUID deliveryId;

    @Column(name = "courier_id", nullable = false)
    private UUID courierId;

    @Column(name = "attempt_id", nullable = false)
    private UUID attemptId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private OfferStatus status;

    @Column(name = "wave_number", nullable = false)
    private int waveNumber;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    protected DispatchOfferEntity() {
    }

    public DispatchOfferEntity(UUID deliveryId, UUID courierId, UUID attemptId,
                               int waveNumber, int attemptNumber, Instant expiresAt) {
        this.deliveryId = deliveryId;
        this.courierId = courierId;
        this.attemptId = attemptId;
        this.waveNumber = waveNumber;
        this.attemptNumber = attemptNumber;
        this.status = OfferStatus.PENDING;
        this.createdAt = Instant.now();
        this.expiresAt = expiresAt;
    }

    public boolean isPending() {
        return status == OfferStatus.PENDING;
    }

    public void reject() {
        if (!isPending()) throw new IllegalStateException("Only pending offers can be rejected");
        this.status = OfferStatus.REJECTED;
        this.respondedAt = Instant.now();
    }

    public void expire() {
        if (!isPending()) return;
        this.status = OfferStatus.EXPIRED;
        this.respondedAt = Instant.now();
    }

    public void accept() {
        if (!isPending()) throw new IllegalStateException("Only pending offers can be accepted");
        this.status = OfferStatus.ACCEPTED;
        this.respondedAt = Instant.now();
    }

    public void cancel() {
        if (!isPending()) return;
        this.status = OfferStatus.CANCELLED;
        this.respondedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public UUID getDeliveryId() { return deliveryId; }
    public UUID getCourierId() { return courierId; }
    public UUID getAttemptId() { return attemptId; }
    public OfferStatus getStatus() { return status; }
    public int getWaveNumber() { return waveNumber; }
    public int getAttemptNumber() { return attemptNumber; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRespondedAt() { return respondedAt; }
}
