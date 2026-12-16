-- ============================================================
-- DIGIYAC V6 Campus Boundaries and Database Fare Configuration
-- Append-only migration: never modify V1-V5.
-- ============================================================

ALTER TABLE universities
    ADD COLUMN campus_boundary GEOGRAPHY(Polygon, 4326),
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW();

CREATE INDEX idx_universities_boundary_geo
    ON universities USING GIST (campus_boundary);

CREATE TABLE university_fare_configs (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    university_id           UUID NOT NULL UNIQUE REFERENCES universities(id),
    currency                VARCHAR(3) NOT NULL,
    base_fee_minor          BIGINT NOT NULL,
    included_distance_meters BIGINT NOT NULL,
    additional_fee_minor    BIGINT NOT NULL,
    minimum_fee_minor       BIGINT NOT NULL,
    commission_bps          INT NOT NULL,
    surge_multiplier        NUMERIC(6,4) NOT NULL DEFAULT 1.0000,
    is_active               BOOLEAN NOT NULL DEFAULT TRUE,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version                 BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_fare_nonnegative
        CHECK (
            base_fee_minor >= 0
            AND included_distance_meters >= 0
            AND additional_fee_minor >= 0
            AND minimum_fee_minor >= 0
        ),
    CONSTRAINT chk_fare_commission_bps
        CHECK (commission_bps BETWEEN 0 AND 10000),
    CONSTRAINT chk_fare_surge
        CHECK (surge_multiplier >= 1.0000)
);

INSERT INTO university_fare_configs (
    university_id,
    currency,
    base_fee_minor,
    included_distance_meters,
    additional_fee_minor,
    minimum_fee_minor,
    commission_bps,
    surge_multiplier,
    is_active
)
SELECT
    u.id,
    u.currency,
    u.base_fee_minor,
    500,
    300,
    u.base_fee_minor,
    u.commission_bps,
    u.surge_multiplier,
    u.is_active
FROM universities u
ON CONFLICT (university_id) DO NOTHING;
