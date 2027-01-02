package com.digiyac.core.delivery.entity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.ParcelSize;
import com.digiyac.core.delivery.PaymentMode;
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
@Table(name = "delivery_orders")
public class DeliveryOrderEntity {

    private static final int MAX_OTP_ATTEMPTS = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tracking_code", nullable = false, unique = true, length = 20)
    private String trackingCode;

    @Column(name = "university_id", nullable = false)
    private UUID universityId;

    @Column(name = "requester_id", nullable = false)
    private UUID requesterId;

    @Column(name = "runner_id")
    private UUID runnerId;

    @Column(name = "pickup_landmark_id")
    private UUID pickupLandmarkId;

    @Column(name = "dropoff_landmark_id")
    private UUID dropoffLandmarkId;

    @Column(name = "pickup_label", nullable = false, length = 160)
    private String pickupLabel;

    @Column(name = "dropoff_label", nullable = false, length = 160)
    private String dropoffLabel;

    @Column(name = "pickup_lat", nullable = false)
    private double pickupLat;

    @Column(name = "pickup_lng", nullable = false)
    private double pickupLng;

    @Column(name = "dropoff_lat", nullable = false)
    private double dropoffLat;

    @Column(name = "dropoff_lng", nullable = false)
    private double dropoffLng;

    @Column(name = "receiver_name", nullable = false, length = 140)
    private String receiverName;

    @Column(name = "receiver_phone", nullable = false, length = 32)
    private String receiverPhone;

    @Column(name = "package_description", nullable = false, length = 280)
    private String packageDescription;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_mode", nullable = false, length = 24)
    private PaymentMode paymentMode;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "delivery_fee_minor", nullable = false)
    private long deliveryFeeMinor;

    @Column(name = "commission_bps", nullable = false)
    private int commissionBps;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OrderStatus status;

    @Column(name = "pickup_code_hash", nullable = false, length = 255)
    private String pickupCodeHash;

    @Column(name = "delivery_otp_hash", nullable = false, length = 255)
    private String deliveryOtpHash;

    @Column(name = "otp_failed_attempts", nullable = false)
    private int otpFailedAttempts;

    @Column(name = "pickup_photo_url")
    private String pickupPhotoUrl;

    @Column(name = "dispute_reason", length = 280)
    private String disputeReason;

    @Column(name = "arrived_pickup_at")
    private Instant arrivedPickupAt;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "arrived_dropoff_at")
    private Instant arrivedDropoffAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "fulfillment_mode", nullable = false, length = 24)
    private FulfillmentMode fulfillmentMode = FulfillmentMode.ON_DEMAND;

    @Enumerated(EnumType.STRING)
    @Column(name = "parcel_size", length = 24)
    private ParcelSize parcelSize;

    @Column(name = "traveler_trip_id")
    private UUID travelerTripId;

    @Column(name = "prohibited_items_confirmed", nullable = false)
    private boolean prohibitedItemsConfirmed = false;

    @Column(name = "prohibited_items_confirmed_at")
    private Instant prohibitedItemsConfirmedAt;

    @Column(name = "prohibited_items_confirmed_by")
    private UUID prohibitedItemsConfirmedBy;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected DeliveryOrderEntity() {
    }

    public DeliveryOrderEntity(
            String trackingCode,
            UUID universityId,
            UUID requesterId,
            UUID pickupLandmarkId,
            UUID dropoffLandmarkId,
            String pickupLabel,
            String dropoffLabel,
            double pickupLat,
            double pickupLng,
            double dropoffLat,
            double dropoffLng,
            String receiverName,
            String receiverPhone,
            String packageDescription,
            PaymentMode paymentMode,
            String currency,
            long deliveryFeeMinor,
            int commissionBps,
            String pickupCodeHash,
            String deliveryOtpHash
    ) {
        Instant now = Instant.now();
        this.trackingCode = trackingCode;
        this.universityId = universityId;
        this.requesterId = requesterId;
        this.pickupLandmarkId = pickupLandmarkId;
        this.dropoffLandmarkId = dropoffLandmarkId;
        this.pickupLabel = pickupLabel;
        this.dropoffLabel = dropoffLabel;
        this.pickupLat = pickupLat;
        this.pickupLng = pickupLng;
        this.dropoffLat = dropoffLat;
        this.dropoffLng = dropoffLng;
        this.receiverName = receiverName;
        this.receiverPhone = receiverPhone;
        this.packageDescription = packageDescription;
        this.paymentMode = paymentMode;
        this.currency = currency;
        this.deliveryFeeMinor = deliveryFeeMinor;
        this.commissionBps = commissionBps;
        // On-demand deliveries always match a courier first before taking escrow payment.
        this.status = OrderStatus.SEARCHING_RUNNER;
        this.pickupCodeHash = pickupCodeHash;
        this.deliveryOtpHash = deliveryOtpHash;
        this.otpFailedAttempts = 0;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void confirmEscrowPayment() {
        confirmEscrowPayment(Instant.now());
    }

    public void confirmEscrowPayment(Instant now) {
        if (this.paymentMode != PaymentMode.ESCROW) {
            throw DomainException.conflict("Order does not use ESCROW payment mode");
        }
        Instant ts = now != null ? now : Instant.now();
        if (this.status == OrderStatus.AWAITING_PAYMENT) {
            this.status = this.runnerId != null ? OrderStatus.ASSIGNED : OrderStatus.SEARCHING_RUNNER;
            this.updatedAt = ts;
            return;
        }
        if (this.status == OrderStatus.SEARCHING_RUNNER && this.fulfillmentMode == FulfillmentMode.ON_DEMAND) {
            // In-flight MoMo payment completed right after the matched courier released back to dispatch.
            this.updatedAt = ts;
            return;
        }
        throw DomainException.conflict("Order is not awaiting escrow payment");
    }

    public void assignRunner(UUID runnerId) {
        assignRunner(runnerId, false, Instant.now());
    }

    public void assignRunner(UUID runnerId, boolean requiresEscrowPayment, Instant now) {
        if (this.status != OrderStatus.SEARCHING_RUNNER) {
            throw DomainException.conflict("Order is no longer available for runner acceptance");
        }
        Instant ts = now != null ? now : Instant.now();
        this.runnerId = runnerId;
        this.status = requiresEscrowPayment ? OrderStatus.AWAITING_PAYMENT : OrderStatus.ASSIGNED;
        this.updatedAt = ts;
    }

    public void releaseByRunner(Instant now) {
        if (this.fulfillmentMode != FulfillmentMode.ON_DEMAND) {
            throw DomainException.conflict("Corridor trip bookings cannot be released to on-demand dispatch");
        }
        if (this.status != OrderStatus.ASSIGNED && this.status != OrderStatus.AWAITING_PAYMENT) {
            throw DomainException.conflict("Order can only be released before arriving at pickup");
        }
        Instant ts = now != null ? now : Instant.now();
        this.runnerId = null;
        this.status = OrderStatus.SEARCHING_RUNNER;
        this.updatedAt = ts;
    }

    public void expireAbandonedBeforePickup(Instant now) {
        if (this.fulfillmentMode != FulfillmentMode.ON_DEMAND) {
            throw DomainException.conflict("Only on-demand deliveries can auto-expire before pickup");
        }
        if (this.status != OrderStatus.ASSIGNED && this.status != OrderStatus.ARRIVED_PICKUP) {
            throw DomainException.conflict("Order cannot expire before pickup from status " + this.status);
        }
        Instant ts = now != null ? now : Instant.now();
        this.status = OrderStatus.CANCELLED;
        this.cancelledAt = ts;
        this.updatedAt = ts;
    }

    public void markArrivedAtPickup() {
        if (this.status != OrderStatus.ASSIGNED) {
            throw DomainException.conflict("Order must be ASSIGNED before arriving at pickup");
        }
        Instant now = Instant.now();
        this.status = OrderStatus.ARRIVED_PICKUP;
        this.arrivedPickupAt = now;
        this.updatedAt = now;
    }

    public void markPickedUp(String pickupPhotoUrl) {
        if (this.status != OrderStatus.ARRIVED_PICKUP) {
            throw DomainException.conflict("Runner must arrive at pickup before confirming pickup");
        }
        Instant now = Instant.now();
        this.pickupPhotoUrl = pickupPhotoUrl;
        this.status = OrderStatus.IN_TRANSIT;
        this.pickedUpAt = now;
        this.updatedAt = now;
    }

    public void markArrivedAtDropoff() {
        if (this.status != OrderStatus.IN_TRANSIT) {
            throw DomainException.conflict("Order must be IN_TRANSIT before arriving at drop-off");
        }
        if (this.arrivedDropoffAt == null) {
            Instant now = Instant.now();
            this.arrivedDropoffAt = now;
            this.updatedAt = now;
        }
    }

    public void ensureOtpAttemptsNotLocked() {
        if (this.otpFailedAttempts >= MAX_OTP_ATTEMPTS) {
            throw DomainException.forbidden("Delivery OTP locked after too many failed attempts; escalate to support");
        }
    }

    public void recordFailedOtpAttempt() {
        this.otpFailedAttempts++;
        this.updatedAt = Instant.now();
    }

    public void markDelivered() {
        if (this.status != OrderStatus.IN_TRANSIT) {
            throw DomainException.conflict("Order must be IN_TRANSIT to complete delivery");
        }
        if (this.arrivedDropoffAt == null) {
            throw DomainException.conflict("Runner must arrive at drop-off before completing delivery");
        }
        Instant now = Instant.now();
        this.status = OrderStatus.DELIVERED;
        this.deliveredAt = now;
        this.updatedAt = now;
    }

    public void markDisputed(String reason) {
        if (this.status != OrderStatus.IN_TRANSIT && this.status != OrderStatus.ARRIVED_PICKUP) {
            throw DomainException.conflict("Only active in-progress deliveries can be disputed");
        }
        this.status = OrderStatus.DISPUTED;
        this.disputeReason = reason;
        this.updatedAt = Instant.now();
    }

    public void cancel() {
        if (this.status != OrderStatus.AWAITING_PAYMENT && this.status != OrderStatus.SEARCHING_RUNNER) {
            throw DomainException.conflict("Cannot cancel order after a runner has been assigned");
        }
        Instant now = Instant.now();
        this.status = OrderStatus.CANCELLED;
        this.cancelledAt = now;
        this.updatedAt = now;
    }

    public void markRefunded() {
        if (this.status != OrderStatus.CANCELLED && this.status != OrderStatus.SEARCHING_RUNNER) {
            throw DomainException.conflict("Order cannot be marked refunded from status " + this.status);
        }
        Instant now = Instant.now();
        this.status = OrderStatus.REFUNDED;
        if (this.cancelledAt == null) {
            this.cancelledAt = now;
        }
        this.updatedAt = now;
    }

    public void attachCorridorTrip(UUID travelerTripId, ParcelSize parcelSize, UUID travelerUserId) {
        this.fulfillmentMode = FulfillmentMode.CORRIDOR_TRIP;
        this.travelerTripId = travelerTripId;
        this.parcelSize = parcelSize;
        this.runnerId = travelerUserId;
        this.status = OrderStatus.AWAITING_PAYMENT;
        this.updatedAt = Instant.now();
    }

    public void recordProhibitedItemsAttestation(UUID confirmedByUserId, Instant confirmedAt) {
        if (confirmedByUserId == null || confirmedAt == null) {
            throw new IllegalArgumentException("Attestation user and timestamp are required");
        }
        this.prohibitedItemsConfirmed = true;
        this.prohibitedItemsConfirmedBy = confirmedByUserId;
        this.prohibitedItemsConfirmedAt = confirmedAt;
        this.updatedAt = confirmedAt;
    }

    public boolean isProhibitedItemsConfirmed() { return prohibitedItemsConfirmed; }
    public Instant getProhibitedItemsConfirmedAt() { return prohibitedItemsConfirmedAt; }
    public UUID getProhibitedItemsConfirmedBy() { return prohibitedItemsConfirmedBy; }

    public FulfillmentMode getFulfillmentMode() { return fulfillmentMode; }
    public ParcelSize getParcelSize() { return parcelSize; }
    public UUID getTravelerTripId() { return travelerTripId; }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public void setCreatedAtForTest(Instant createdAt) { this.createdAt = createdAt; }
    public String getTrackingCode() { return trackingCode; }
    public UUID getUniversityId() { return universityId; }
    public UUID getRequesterId() { return requesterId; }
    public UUID getRunnerId() { return runnerId; }
    public UUID getPickupLandmarkId() { return pickupLandmarkId; }
    public UUID getDropoffLandmarkId() { return dropoffLandmarkId; }
    public String getPickupLabel() { return pickupLabel; }
    public String getDropoffLabel() { return dropoffLabel; }
    public double getPickupLat() { return pickupLat; }
    public double getPickupLng() { return pickupLng; }
    public double getDropoffLat() { return dropoffLat; }
    public double getDropoffLng() { return dropoffLng; }
    public String getReceiverName() { return receiverName; }
    public String getReceiverPhone() { return receiverPhone; }
    public String getPackageDescription() { return packageDescription; }
    public PaymentMode getPaymentMode() { return paymentMode; }
    public String getCurrency() { return currency; }
    public long getDeliveryFeeMinor() { return deliveryFeeMinor; }
    public int getCommissionBps() { return commissionBps; }
    public OrderStatus getStatus() { return status; }
    public String getPickupCodeHash() { return pickupCodeHash; }
    public String getDeliveryOtpHash() { return deliveryOtpHash; }
    public int getOtpFailedAttempts() { return otpFailedAttempts; }
    public String getPickupPhotoUrl() { return pickupPhotoUrl; }
    public String getDisputeReason() { return disputeReason; }
    public Instant getArrivedPickupAt() { return arrivedPickupAt; }
    public Instant getPickedUpAt() { return pickedUpAt; }
    public Instant getArrivedDropoffAt() { return arrivedDropoffAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }
}
