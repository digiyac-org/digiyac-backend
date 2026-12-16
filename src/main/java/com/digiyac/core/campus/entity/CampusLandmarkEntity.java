package com.digiyac.core.campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.locationtech.jts.geom.Point;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "campus_landmarks")
public class CampusLandmarkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "university_id", nullable = false)
    private UUID universityId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "zone_code", nullable = false, length = 60)
    private String zoneCode;

    @JdbcTypeCode(SqlTypes.GEOGRAPHY)
    @Column(name = "location", columnDefinition = "geography(Point,4326)", nullable = false)
    private Point location;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CampusLandmarkEntity() {
    }

    public CampusLandmarkEntity(UUID universityId, String name, String zoneCode, Point location) {
        update(name, zoneCode, location);
        this.universityId = universityId;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public void update(String name, String zoneCode, Point location) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Landmark name is required");
        if (zoneCode == null || zoneCode.isBlank()) throw new IllegalArgumentException("Zone code is required");
        if (location == null) throw new IllegalArgumentException("Landmark location is required");
        this.name = name.trim();
        this.zoneCode = zoneCode.trim();
        this.location = location;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public UUID getUniversityId() { return universityId; }
    public String getName() { return name; }
    public String getZoneCode() { return zoneCode; }
    public Point getLocation() { return location; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
