-- ============================================================
-- DIGIYAC V10 Prohibited-Items Attestation Audit (BE-15 / FE-10)
-- Append-only migration: never modify V1-V9.
-- ============================================================

ALTER TABLE delivery_orders
    ADD COLUMN prohibited_items_confirmed    BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN prohibited_items_confirmed_at TIMESTAMPTZ,
    ADD COLUMN prohibited_items_confirmed_by UUID        REFERENCES users(id);

CREATE INDEX idx_delivery_orders_prohibited_attestation
    ON delivery_orders (prohibited_items_confirmed, created_at DESC);
