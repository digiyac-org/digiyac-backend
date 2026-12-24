package com.digiyac.core.campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "universities")
public class UniversityEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "slug", nullable = false, unique = true, length = 80)
    private String slug;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "GHS";

    @Column(name = "base_fee_minor", nullable = false)
    private long baseFeeMinor = 500L;

    @Column(name = "commission_bps", nullable = false)
    private int commissionBps = 2000;

    @Column(name = "debt_limit_minor", nullable = false)
    private long debtLimitMinor = 5000L;

    @Column(name = "surge_multiplier", nullable = false, precision = 4, scale = 2)
    private BigDecimal surgeMultiplier = new BigDecimal("1.00");

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected UniversityEntity() {
    }

    public UniversityEntity(
            String name,
            String slug,
            String currency,
            long baseFeeMinor,
            int commissionBps,
            long debtLimitMinor,
            BigDecimal surgeMultiplier
    ) {
        this.name = name;
        this.slug = slug;
        this.currency = currency;
        this.baseFeeMinor = baseFeeMinor;
        this.commissionBps = commissionBps;
        this.debtLimitMinor = debtLimitMinor;
        this.surgeMultiplier = surgeMultiplier;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public void updatePricing(
            Long baseFeeMinor,
            Integer commissionBps,
            Long debtLimitMinor,
            BigDecimal surgeMultiplier,
            Boolean active
    ) {
        if (baseFeeMinor != null) {
            this.baseFeeMinor = baseFeeMinor;
        }
        if (commissionBps != null) {
            this.commissionBps = commissionBps;
        }
        if (debtLimitMinor != null) {
            this.debtLimitMinor = debtLimitMinor;
        }
        if (surgeMultiplier != null) {
            this.surgeMultiplier = surgeMultiplier;
        }
        if (active != null) {
            this.active = active;
        }
    }

    public UUID getId() {
        return id;
    }

    public void setIdForTest(UUID id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }

    public String getCurrency() {
        return currency;
    }

    public long getBaseFeeMinor() {
        return baseFeeMinor;
    }

    public int getCommissionBps() {
        return commissionBps;
    }

    public long getDebtLimitMinor() {
        return debtLimitMinor;
    }

    public BigDecimal getSurgeMultiplier() {
        return surgeMultiplier;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
