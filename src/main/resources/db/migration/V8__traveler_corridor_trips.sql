-- ============================================================
-- DIGIYAC V8 Inter-City TravelerTrip Crowd-Shipping (ADR-0001)
-- Append-only migration: never modify V1-V7.
-- ============================================================

CREATE TABLE traveler_trips (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    traveler_user_id UUID         NOT NULL REFERENCES users(id),
    university_id    UUID         NOT NULL REFERENCES universities(id),
    origin_city      VARCHAR(80)  NOT NULL,
    destination_city VARCHAR(80)  NOT NULL,
    meeting_point    VARCHAR(160) NOT NULL,
    dropoff_point    VARCHAR(160) NOT NULL,
    departure_at     TIMESTAMPTZ  NOT NULL,
    max_parcel_size  VARCHAR(24)  NOT NULL, -- ENVELOPE | SMALL_BOX | MEDIUM_BAG
    total_slots      INT          NOT NULL CHECK (total_slots BETWEEN 1 AND 5),
    available_slots  INT          NOT NULL CHECK (available_slots >= 0 AND available_slots <= total_slots),
    asking_fee_minor BIGINT       NOT NULL CHECK (asking_fee_minor > 0),
    currency         VARCHAR(3)   NOT NULL DEFAULT 'GHS',
    transport_note   VARCHAR(140),
    status           VARCHAR(24)  NOT NULL DEFAULT 'OPEN', -- OPEN | FULL | DEPARTED | COMPLETED | CANCELLED
    version          BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_traveler_trips_corridor
    ON traveler_trips (origin_city, destination_city, status, departure_at);

CREATE INDEX idx_traveler_trips_traveler
    ON traveler_trips (traveler_user_id, created_at DESC);

ALTER TABLE delivery_orders
    ADD COLUMN fulfillment_mode VARCHAR(24) NOT NULL DEFAULT 'ON_DEMAND',
    ADD COLUMN parcel_size      VARCHAR(24),
    ADD COLUMN traveler_trip_id UUID REFERENCES traveler_trips(id);

CREATE INDEX idx_delivery_orders_traveler_trip
    ON delivery_orders (traveler_trip_id)
    WHERE traveler_trip_id IS NOT NULL;
