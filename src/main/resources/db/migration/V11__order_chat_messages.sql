-- ============================================================
-- DIGIYAC V11 In-Order Chat Messages (Comms Module)
-- Append-only migration: never modify V1-V10.
-- ============================================================

CREATE TABLE order_chat_messages (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id    UUID         NOT NULL REFERENCES delivery_orders(id) ON DELETE CASCADE,
    sender_id   UUID         NOT NULL REFERENCES users(id),
    sender_name VARCHAR(140) NOT NULL,
    sender_role VARCHAR(24)  NOT NULL,
    body        TEXT         NOT NULL CHECK (char_length(btrim(body)) BETWEEN 1 AND 1000),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_order_chat_messages_order_created
    ON order_chat_messages (order_id, created_at ASC, id ASC);
