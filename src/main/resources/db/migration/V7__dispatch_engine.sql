-- ============================================================
-- DIGIYAC V7 Courier Dispatch Engine
-- Append-only migration: never modify V1-V6.
-- ============================================================

CREATE TABLE dispatch_attempts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id     UUID NOT NULL REFERENCES delivery_orders(id),
    wave_number     INT NOT NULL CHECK (wave_number > 0),
    attempt_number  INT NOT NULL CHECK (attempt_number > 0),
    search_radius_m DOUBLE PRECISION NOT NULL CHECK (search_radius_m > 0),
    status          VARCHAR(24) NOT NULL,
    reason          VARCHAR(280),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at    TIMESTAMPTZ,
    CONSTRAINT uq_dispatch_attempt UNIQUE (delivery_id, attempt_number)
);

CREATE TABLE dispatch_offers (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id     UUID NOT NULL REFERENCES delivery_orders(id),
    courier_id      UUID NOT NULL REFERENCES users(id),
    attempt_id      UUID NOT NULL REFERENCES dispatch_attempts(id),
    status          VARCHAR(24) NOT NULL,
    wave_number     INT NOT NULL CHECK (wave_number > 0),
    attempt_number  INT NOT NULL CHECK (attempt_number > 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ NOT NULL,
    responded_at    TIMESTAMPTZ,
    CONSTRAINT uq_active_dispatch_offer UNIQUE (delivery_id, courier_id, attempt_id)
);

CREATE UNIQUE INDEX uq_one_pending_offer_per_delivery_courier
    ON dispatch_offers (delivery_id, courier_id)
    WHERE status = 'PENDING';

CREATE UNIQUE INDEX uq_one_accepted_offer_per_delivery
    ON dispatch_offers (delivery_id)
    WHERE status = 'ACCEPTED';

CREATE INDEX idx_dispatch_offers_courier_status
    ON dispatch_offers (courier_id, status, expires_at);

CREATE INDEX idx_dispatch_offers_delivery_status
    ON dispatch_offers (delivery_id, status, expires_at);

CREATE TABLE dispatch_events (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id     UUID NOT NULL REFERENCES delivery_orders(id),
    courier_id      UUID REFERENCES users(id),
    offer_id        UUID REFERENCES dispatch_offers(id),
    event_type      VARCHAR(32) NOT NULL,
    details         TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_dispatch_events_delivery
    ON dispatch_events (delivery_id, created_at DESC);
