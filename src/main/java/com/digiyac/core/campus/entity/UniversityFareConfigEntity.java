package com.digiyac.core.campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "university_fare_configs")
public class UniversityFareConfigEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "university_id", nullable = false, unique = true)
    private UUID universityId;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "base_fee_minor", nullable = false)
    private long baseFeeMinor;

    @Column(name = "included_distance_meters", nullable = false)
    private long includedDistanceMeters;

    @Column(name = "additional_fee_minor", nullable = false)
    private long additionalFeeMinor;

    @Column(name = "minimum_fee_minor", nullable = false)
    private long minimumFeeMinor;

    @Column(name = "commission_bps", nullable = false)
    private int commissionBps;

    @Column(name = "surge_multiplier", nullable = false, precision = 6, scale = 4)
    private BigDecimal surgeMultiplier;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected UniversityFareConfigEntity() {
    }

    public UniversityFareConfigEntity(
            UUID universityId,
            String currency,
            long baseFeeMinor,
            long includedDistanceMeters,
            long additionalFeeMinor,
            long minimumFeeMinor,
            int commissionBps,
            BigDecimal surgeMultiplier
    ) {
        this.universityId = universityId;
        update(currency, baseFeeMinor, includedDistanceMeters, additionalFeeMinor,
                minimumFeeMinor, commissionBps, surgeMultiplier);
        this.active = true;
        this.createdAt = Instant.now();
    }

    public void update(
            String currency,
            long baseFeeMinor,
            long includedDistanceMeters,
            long additionalFeeMinor,
            long minimumFeeMinor,
            int commissionBps,
            BigDecimal surgeMultiplier
    ) {
        if (currency == null || currency.length() != 3) throw new IllegalArgumentException("Currency must be a 3-letter ISO code");
        if (baseFeeMinor < 0 || includedDistanceMeters < 0 || additionalFeeMinor < 0 || minimumFeeMinor < 0) {
            throw new IllegalArgumentException("Fare values must not be negative");
        }
        if (commissionBps < 0 || commissionBps > 10_000) {
            throw new IllegalArgumentException("Commission basis points must be between 0 and 10000");
        }
        if (surgeMultiplier == null || surgeMultiplier.compareTo(BigDecimal.ONE) < 0) {
            throw new IllegalArgumentException("Surge multiplier must be at least 1.0000");
        }
        this.currency = currency.trim().toUpperCase(java.util.Locale.ROOT);
        this.baseFeeMinor = baseFeeMinor;
        this.includedDistanceMeters = includedDistanceMeters;
        this.additionalFeeMinor = additionalFeeMinor;
        this.minimumFeeMinor = minimumFeeMinor;
        this.commissionBps = commissionBps;
        this.surgeMultiplier = surgeMultiplier;
        this.updatedAt = Instant.now();
    }

    public void setActive(boolean active) {
        this.active = active;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getUniversityId() { return universityId; }
    public String getCurrency() { return currency; }
    public long getBaseFeeMinor() { return baseFeeMinor; }
    public long getIncludedDistanceMeters() { return includedDistanceMeters; }
    public long getAdditionalFeeMinor() { return additionalFeeMinor; }
    public long getMinimumFeeMinor() { return minimumFeeMinor; }
    public int getCommissionBps() { return commissionBps; }
    public BigDecimal getSurgeMultiplier() { return surgeMultiplier; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
