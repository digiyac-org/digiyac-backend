package com.digiyac.core.campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Polygon;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "universities")
public class UniversityEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false, unique = true, length = 80)
    private String slug;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "base_fee_minor", nullable = false)
    private long baseFeeMinor;

    @Column(name = "commission_bps", nullable = false)
    private int commissionBps;

    @Column(name = "debt_limit_minor", nullable = false)
    private long debtLimitMinor;

    @Column(name = "surge_multiplier", nullable = false, precision = 4, scale = 2)
    private java.math.BigDecimal surgeMultiplier;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @JdbcTypeCode(SqlTypes.GEOGRAPHY)
    @Column(name = "campus_boundary", columnDefinition = "geography(Polygon,4326)")
    private Polygon campusBoundary;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UniversityEntity() {
    }

    public UniversityEntity(
            String name,
            String slug,
            String currency,
            long baseFeeMinor,
            int commissionBps,
            long debtLimitMinor,
            java.math.BigDecimal surgeMultiplier
    ) {
        update(name, slug, currency, baseFeeMinor, commissionBps, debtLimitMinor, surgeMultiplier);
        this.active = true;
        this.createdAt = Instant.now();
    }

    public void update(
            String name,
            String slug,
            String currency,
            long baseFeeMinor,
            int commissionBps,
            long debtLimitMinor,
            java.math.BigDecimal surgeMultiplier
    ) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("University name is required");
        if (slug == null || slug.isBlank()) throw new IllegalArgumentException("University slug is required");
        if (currency == null || currency.length() != 3) throw new IllegalArgumentException("Currency must be a 3-letter ISO code");
        if (baseFeeMinor < 0) throw new IllegalArgumentException("Base fee must not be negative");
        if (commissionBps < 0 || commissionBps > 10_000) throw new IllegalArgumentException("Commission basis points must be between 0 and 10000");
        if (debtLimitMinor < 0) throw new IllegalArgumentException("Debt limit must not be negative");
        if (surgeMultiplier == null || surgeMultiplier.compareTo(java.math.BigDecimal.ONE) < 0) {
            throw new IllegalArgumentException("Surge multiplier must be at least 1.00");
        }
        this.name = name.trim();
        this.slug = slug.trim().toLowerCase(java.util.Locale.ROOT);
        this.currency = currency.trim().toUpperCase(java.util.Locale.ROOT);
        this.baseFeeMinor = baseFeeMinor;
        this.commissionBps = commissionBps;
        this.debtLimitMinor = debtLimitMinor;
        this.surgeMultiplier = surgeMultiplier;
        this.updatedAt = Instant.now();
    }

    public void setActive(boolean active) {
        this.active = active;
        this.updatedAt = Instant.now();
    }

    public void setCampusBoundary(Polygon campusBoundary) {
        if (campusBoundary == null) {
            throw new IllegalArgumentException("Campus boundary is required");
        }
        campusBoundary.setSRID(4326);
        this.campusBoundary = campusBoundary;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getCurrency() { return currency; }
    public long getBaseFeeMinor() { return baseFeeMinor; }
    public int getCommissionBps() { return commissionBps; }
    public long getDebtLimitMinor() { return debtLimitMinor; }
    public java.math.BigDecimal getSurgeMultiplier() { return surgeMultiplier; }
    public boolean isActive() { return active; }
    public Polygon getCampusBoundary() { return campusBoundary; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
