package com.digiyac.core.delivery;

import com.digiyac.core.common.DomainException;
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
class DeliveryOrderEntity {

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

    @Column(name = "seller_id")
    private UUID sellerId;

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

    @Column(name = "item_amount_minor", nullable = false)
    private long itemAmountMinor;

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

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected DeliveryOrderEntity() {
    }

    DeliveryOrderEntity(
            String trackingCode,
            UUID universityId,
            UUID requesterId,
            UUID sellerId,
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
            long itemAmountMinor,
            long deliveryFeeMinor,
            int commissionBps,
            String pickupCodeHash,
            String deliveryOtpHash
    ) {
        Instant now = Instant.now();
        this.trackingCode = trackingCode;
        this.universityId = universityId;
        this.requesterId = requesterId;
        this.sellerId = sellerId;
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
        this.itemAmountMinor = itemAmountMinor;
        this.deliveryFeeMinor = deliveryFeeMinor;
        this.commissionBps = commissionBps;
        this.status = paymentMode == PaymentMode.ESCROW ? OrderStatus.AWAITING_PAYMENT : OrderStatus.SEARCHING_RUNNER;
        this.pickupCodeHash = pickupCodeHash;
        this.deliveryOtpHash = deliveryOtpHash;
        this.otpFailedAttempts = 0;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void confirmEscrowPayment() {
        if (this.status != OrderStatus.AWAITING_PAYMENT) {
            throw DomainException.conflict("Order is not awaiting escrow payment");
        }
        this.status = OrderStatus.SEARCHING_RUNNER;
        this.updatedAt = Instant.now();
    }

    void assignRunner(UUID runnerId) {
        if (this.status != OrderStatus.SEARCHING_RUNNER) {
            throw DomainException.conflict("Order is no longer available for runner acceptance");
        }
        this.runnerId = runnerId;
        this.status = OrderStatus.ASSIGNED;
        this.updatedAt = Instant.now();
    }

    void markArrivedAtPickup() {
        if (this.status != OrderStatus.ASSIGNED) {
            throw DomainException.conflict("Order must be ASSIGNED before arriving at pickup");
        }
        Instant now = Instant.now();
        this.status = OrderStatus.ARRIVED_PICKUP;
        this.arrivedPickupAt = now;
        this.updatedAt = now;
    }

    void markPickedUp(String pickupPhotoUrl) {
        if (this.status != OrderStatus.ARRIVED_PICKUP) {
            throw DomainException.conflict("Runner must arrive at pickup before confirming pickup");
        }
        Instant now = Instant.now();
        this.pickupPhotoUrl = pickupPhotoUrl;
        this.status = OrderStatus.IN_TRANSIT;
        this.pickedUpAt = now;
        this.updatedAt = now;
    }

    void markArrivedAtDropoff() {
        if (this.status != OrderStatus.IN_TRANSIT) {
            throw DomainException.conflict("Order must be IN_TRANSIT before arriving at drop-off");
        }
        if (this.arrivedDropoffAt == null) {
            Instant now = Instant.now();
            this.arrivedDropoffAt = now;
            this.updatedAt = now;
        }
    }

    void ensureOtpAttemptsNotLocked() {
        if (this.otpFailedAttempts >= MAX_OTP_ATTEMPTS) {
            throw DomainException.forbidden("Delivery OTP locked after too many failed attempts; escalate to support");
        }
    }

    void recordFailedOtpAttempt() {
        this.otpFailedAttempts++;
        this.updatedAt = Instant.now();
    }

    void markDelivered() {
        if (this.status != OrderStatus.IN_TRANSIT) {
            throw DomainException.conflict("Order must be IN_TRANSIT to complete delivery");
        }
        Instant now = Instant.now();
        this.status = OrderStatus.DELIVERED;
        this.deliveredAt = now;
        this.updatedAt = now;
    }

    void markDisputed(String reason) {
        if (this.status != OrderStatus.IN_TRANSIT && this.status != OrderStatus.ARRIVED_PICKUP) {
            throw DomainException.conflict("Only active in-progress deliveries can be disputed");
        }
        this.status = OrderStatus.DISPUTED;
        this.disputeReason = reason;
        this.updatedAt = Instant.now();
    }

    void cancel() {
        if (this.status != OrderStatus.AWAITING_PAYMENT && this.status != OrderStatus.SEARCHING_RUNNER) {
            throw DomainException.conflict("Cannot cancel order after a runner has been assigned");
        }
        Instant now = Instant.now();
        this.status = OrderStatus.CANCELLED;
        this.cancelledAt = now;
        this.updatedAt = now;
    }

    UUID getId() { return id; }
    void setIdForTest(UUID id) { this.id = id; }
    String getTrackingCode() { return trackingCode; }
    UUID getUniversityId() { return universityId; }
    UUID getRequesterId() { return requesterId; }
    UUID getSellerId() { return sellerId; }
    UUID getRunnerId() { return runnerId; }
    String getPickupLabel() { return pickupLabel; }
    String getDropoffLabel() { return dropoffLabel; }
    double getPickupLat() { return pickupLat; }
    double getPickupLng() { return pickupLng; }
    double getDropoffLat() { return dropoffLat; }
    double getDropoffLng() { return dropoffLng; }
    String getReceiverName() { return receiverName; }
    String getReceiverPhone() { return receiverPhone; }
    String getPackageDescription() { return packageDescription; }
    PaymentMode getPaymentMode() { return paymentMode; }
    String getCurrency() { return currency; }
    long getItemAmountMinor() { return itemAmountMinor; }
    long getDeliveryFeeMinor() { return deliveryFeeMinor; }
    int getCommissionBps() { return commissionBps; }
    OrderStatus getStatus() { return status; }
    String getPickupCodeHash() { return pickupCodeHash; }
    String getDeliveryOtpHash() { return deliveryOtpHash; }
    int getOtpFailedAttempts() { return otpFailedAttempts; }
    String getPickupPhotoUrl() { return pickupPhotoUrl; }
    Instant getArrivedDropoffAt() { return arrivedDropoffAt; }
    Instant getDeliveredAt() { return deliveredAt; }
    Instant getCreatedAt() { return createdAt; }
}
