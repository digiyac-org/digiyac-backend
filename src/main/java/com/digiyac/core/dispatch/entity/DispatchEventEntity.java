package com.digiyac.core.dispatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_events")
public class DispatchEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "delivery_id", nullable = false)
    private UUID deliveryId;

    @Column(name = "courier_id")
    private UUID courierId;

    @Column(name = "offer_id")
    private UUID offerId;

    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;

    @Column(columnDefinition = "text")
    private String details;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DispatchEventEntity() {
    }

    public DispatchEventEntity(UUID deliveryId, UUID courierId, UUID offerId,
                               String eventType, String details) {
        this.deliveryId = deliveryId;
        this.courierId = courierId;
        this.offerId = offerId;
        this.eventType = eventType;
        this.details = details;
        this.createdAt = Instant.now();
    }
}
