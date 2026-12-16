package com.digiyac.core.dispatch.entity;

import com.digiyac.core.dispatch.AttemptStatus;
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
@Table(name = "dispatch_attempts")
public class DispatchAttemptEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "delivery_id", nullable = false)
    private UUID deliveryId;

    @Column(name = "wave_number", nullable = false)
    private int waveNumber;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "search_radius_m", nullable = false)
    private double searchRadiusMeters;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private AttemptStatus status;

    @Column(length = 280)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected DispatchAttemptEntity() {
    }

    public DispatchAttemptEntity(UUID deliveryId, int waveNumber, int attemptNumber,
                                 double searchRadiusMeters) {
        this.deliveryId = deliveryId;
        this.waveNumber = waveNumber;
        this.attemptNumber = attemptNumber;
        this.searchRadiusMeters = searchRadiusMeters;
        this.status = AttemptStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public void complete(String reason) {
        this.status = AttemptStatus.COMPLETED;
        this.reason = reason;
        this.completedAt = Instant.now();
    }

    public void exhaust(String reason) {
        this.status = AttemptStatus.EXHAUSTED;
        this.reason = reason;
        this.completedAt = Instant.now();
    }

    public void cancel(String reason) {
        this.status = AttemptStatus.CANCELLED;
        this.reason = reason;
        this.completedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getDeliveryId() { return deliveryId; }
    public int getWaveNumber() { return waveNumber; }
    public int getAttemptNumber() { return attemptNumber; }
    public double getSearchRadiusMeters() { return searchRadiusMeters; }
    public AttemptStatus getStatus() { return status; }
    public String getReason() { return reason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
}
