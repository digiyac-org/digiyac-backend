-- ============================================================
-- DIGIYAC V2 Delivery Orders Schema
-- Append-only: never edit this file once merged to develop.
-- ============================================================

CREATE TABLE delivery_orders (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tracking_code         VARCHAR(20)      NOT NULL UNIQUE,
    university_id         UUID             NOT NULL REFERENCES universities(id),
    requester_id          UUID             NOT NULL REFERENCES users(id),
    seller_id             UUID             REFERENCES users(id),
    runner_id             UUID             REFERENCES users(id),
    pickup_landmark_id    UUID             REFERENCES campus_landmarks(id),
    dropoff_landmark_id   UUID             REFERENCES campus_landmarks(id),
    pickup_label          VARCHAR(160)     NOT NULL,
    dropoff_label         VARCHAR(160)     NOT NULL,
    pickup_lat            DOUBLE PRECISION NOT NULL,
    pickup_lng            DOUBLE PRECISION NOT NULL,
    dropoff_lat           DOUBLE PRECISION NOT NULL,
    dropoff_lng           DOUBLE PRECISION NOT NULL,
    pickup_point          GEOGRAPHY(Point, 4326) GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(pickup_lng, pickup_lat), 4326)::geography) STORED,
    dropoff_point         GEOGRAPHY(Point, 4326) GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(dropoff_lng, dropoff_lat), 4326)::geography) STORED,
    receiver_name         VARCHAR(140)     NOT NULL,
    receiver_phone        VARCHAR(32)      NOT NULL,
    package_description   VARCHAR(280)     NOT NULL,
    payment_mode          VARCHAR(24)      NOT NULL, -- ESCROW | PAY_ON_DELIVERY
    currency              VARCHAR(3)       NOT NULL DEFAULT 'NGN',
    item_amount_minor     BIGINT           NOT NULL DEFAULT 0 CHECK (item_amount_minor >= 0),
    delivery_fee_minor    BIGINT           NOT NULL CHECK (delivery_fee_minor > 0),
    commission_bps        INT              NOT NULL CHECK (commission_bps BETWEEN 0 AND 10000),
    status                VARCHAR(32)      NOT NULL,
    pickup_code_hash      VARCHAR(255)     NOT NULL,
    delivery_otp_hash     VARCHAR(255)     NOT NULL,
    otp_failed_attempts   INT              NOT NULL DEFAULT 0,
    pickup_photo_url      TEXT,
    dispute_reason        VARCHAR(280),
    arrived_pickup_at     TIMESTAMPTZ,
    picked_up_at          TIMESTAMPTZ,
    arrived_dropoff_at    TIMESTAMPTZ,
    delivered_at          TIMESTAMPTZ,
    cancelled_at          TIMESTAMPTZ,
    created_at            TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    version               BIGINT           NOT NULL DEFAULT 0
);

CREATE INDEX idx_delivery_orders_uni_status ON delivery_orders (university_id, status);
CREATE INDEX idx_delivery_orders_requester ON delivery_orders (requester_id, created_at DESC);
CREATE INDEX idx_delivery_orders_runner_status ON delivery_orders (runner_id, status);
CREATE INDEX idx_delivery_orders_pickup_geo ON delivery_orders USING GIST (pickup_point);
CREATE INDEX idx_delivery_orders_dropoff_geo ON delivery_orders USING GIST (dropoff_point);
