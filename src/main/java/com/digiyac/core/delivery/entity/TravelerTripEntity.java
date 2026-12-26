package com.digiyac.core.delivery.entity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.ParcelSize;
import com.digiyac.core.delivery.TravelerTripStatus;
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
@Table(name = "traveler_trips")
public class TravelerTripEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "traveler_user_id", nullable = false)
    private UUID travelerUserId;

    @Column(name = "university_id", nullable = false)
    private UUID universityId;

    @Column(name = "origin_city", nullable = false, length = 80)
    private String originCity;

    @Column(name = "destination_city", nullable = false, length = 80)
    private String destinationCity;

    @Column(name = "meeting_point", nullable = false, length = 160)
    private String meetingPoint;

    @Column(name = "dropoff_point", nullable = false, length = 160)
    private String dropoffPoint;

    @Column(name = "departure_at", nullable = false)
    private Instant departureAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "max_parcel_size", nullable = false, length = 24)
    private ParcelSize maxParcelSize;

    @Column(name = "total_slots", nullable = false)
    private int totalSlots;

    @Column(name = "available_slots", nullable = false)
    private int availableSlots;

    @Column(name = "asking_fee_minor", nullable = false)
    private long askingFeeMinor;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "GHS";

    @Column(name = "transport_note", length = 140)
    private String transportNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private TravelerTripStatus status = TravelerTripStatus.OPEN;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected TravelerTripEntity() {
    }

    public TravelerTripEntity(
            UUID travelerUserId,
            UUID universityId,
            String originCity,
            String destinationCity,
            String meetingPoint,
            String dropoffPoint,
            Instant departureAt,
            ParcelSize maxParcelSize,
            int totalSlots,
            long askingFeeMinor,
            String currency,
            String transportNote
    ) {
        this.travelerUserId = travelerUserId;
        this.universityId = universityId;
        this.originCity = originCity;
        this.destinationCity = destinationCity;
        this.meetingPoint = meetingPoint;
        this.dropoffPoint = dropoffPoint;
        this.departureAt = departureAt;
        this.maxParcelSize = maxParcelSize;
        this.totalSlots = totalSlots;
        this.availableSlots = totalSlots;
        this.askingFeeMinor = askingFeeMinor;
        this.currency = currency;
        this.transportNote = transportNote;
        this.status = TravelerTripStatus.OPEN;
        this.createdAt = Instant.now();
    }

    public void reserveSlot() {
        if (this.status != TravelerTripStatus.OPEN || this.availableSlots <= 0) {
            throw DomainException.conflict("This traveler trip has no available parcel slots");
        }
        this.availableSlots -= 1;
        if (this.availableSlots == 0) {
            this.status = TravelerTripStatus.FULL;
        }
    }

    public void releaseSlot() {
        if (this.status == TravelerTripStatus.CANCELLED || this.status == TravelerTripStatus.COMPLETED) {
            return;
        }
        if (this.availableSlots < this.totalSlots) {
            this.availableSlots += 1;
        }
        if (this.status == TravelerTripStatus.FULL && this.availableSlots > 0) {
            this.status = TravelerTripStatus.OPEN;
        }
    }

    public void cancel() {
        if (this.status == TravelerTripStatus.COMPLETED || this.status == TravelerTripStatus.CANCELLED) {
            throw DomainException.conflict("Trip is already " + this.status);
        }
        this.status = TravelerTripStatus.CANCELLED;
        this.availableSlots = 0;
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public UUID getTravelerUserId() { return travelerUserId; }
    public UUID getUniversityId() { return universityId; }
    public String getOriginCity() { return originCity; }
    public String getDestinationCity() { return destinationCity; }
    public String getMeetingPoint() { return meetingPoint; }
    public String getDropoffPoint() { return dropoffPoint; }
    public Instant getDepartureAt() { return departureAt; }
    public ParcelSize getMaxParcelSize() { return maxParcelSize; }
    public int getTotalSlots() { return totalSlots; }
    public int getAvailableSlots() { return availableSlots; }
    public long getAskingFeeMinor() { return askingFeeMinor; }
    public String getCurrency() { return currency; }
    public String getTransportNote() { return transportNote; }
    public TravelerTripStatus getStatus() { return status; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
