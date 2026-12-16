package com.digiyac.core.campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "campus_landmarks")
public class CampusLandmarkEntity {

    private static final GeometryFactory WGS84_FACTORY = new GeometryFactory(new PrecisionModel(), 4326);

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "university_id", nullable = false)
    private UUID universityId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "zone_code", nullable = false, length = 60)
    private String zoneCode;

    @Column(name = "location", nullable = false, columnDefinition = "geography(Point,4326)")
    private Point location;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected CampusLandmarkEntity() {
    }

    public CampusLandmarkEntity(UUID universityId, String name, String zoneCode, double lat, double lng) {
        this.universityId = universityId;
        this.name = name;
        this.zoneCode = zoneCode;
        this.location = WGS84_FACTORY.createPoint(new Coordinate(lng, lat));
        this.active = true;
        this.createdAt = Instant.now();
    }

    public void deactivate() {
        this.active = false;
    }

    public UUID getId() {
        return id;
    }

    public void setIdForTest(UUID id) {
        this.id = id;
    }

    public UUID getUniversityId() {
        return universityId;
    }

    public String getName() {
        return name;
    }

    public String getZoneCode() {
        return zoneCode;
    }

    public Point getLocation() {
        return location;
    }

    public double getLat() {
        return location != null ? location.getY() : 0.0;
    }

    public double getLng() {
        return location != null ? location.getX() : 0.0;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
