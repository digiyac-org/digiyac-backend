-- ============================================================
-- DIGIYAC V9 Paystack Ghana MoMo & Card Integration (BE-08)
-- Append-only migration: never modify V1-V8.
-- ============================================================

CREATE TABLE payment_transactions (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reference          VARCHAR(80)  NOT NULL UNIQUE,
    user_id            UUID         NOT NULL REFERENCES users(id),
    purpose            VARCHAR(32)  NOT NULL, -- WALLET_TOPUP | ORDER_ESCROW
    provider           VARCHAR(24)  NOT NULL DEFAULT 'PAYSTACK',
    channel            VARCHAR(24)  NOT NULL, -- MTN_MOMO | TELECEL_CASH | AT_MONEY | CARD
    delivery_order_id  UUID         REFERENCES delivery_orders(id),
    amount_minor       BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency           VARCHAR(3)   NOT NULL DEFAULT 'GHS',
    status             VARCHAR(24)  NOT NULL DEFAULT 'INITIALIZED', -- INITIALIZED | PENDING | SUCCESS | FAILED | ABANDONED
    customer_email     VARCHAR(160) NOT NULL,
    phone_number       VARCHAR(24),
    authorization_url  TEXT,
    access_code        VARCHAR(120),
    provider_reference VARCHAR(120),
    display_text       VARCHAR(240),
    gateway_response   VARCHAR(240),
    failure_reason     VARCHAR(240),
    ledger_entry_id    UUID         REFERENCES ledger_entries(id),
    verified_at        TIMESTAMPTZ,
    settled_at         TIMESTAMPTZ,
    version            BIGINT       NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_payment_tx_user_created
    ON payment_transactions (user_id, created_at DESC);

CREATE INDEX idx_payment_tx_order
    ON payment_transactions (delivery_order_id)
    WHERE delivery_order_id IS NOT NULL;

CREATE UNIQUE INDEX uq_payment_tx_order_escrow_success
    ON payment_transactions (delivery_order_id)
    WHERE purpose = 'ORDER_ESCROW' AND status = 'SUCCESS' AND delivery_order_id IS NOT NULL;

CREATE TABLE payout_recipients (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                 UUID         NOT NULL REFERENCES users(id),
    channel                 VARCHAR(24)  NOT NULL, -- MTN_MOMO | TELECEL_CASH | AT_MONEY
    bank_code               VARCHAR(16)  NOT NULL, -- MTN | VOD | ATL
    account_number          VARCHAR(32)  NOT NULL,
    account_name            VARCHAR(160) NOT NULL,
    currency                VARCHAR(3)   NOT NULL DEFAULT 'GHS',
    paystack_recipient_code VARCHAR(80)  NOT NULL UNIQUE,
    active                  BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, channel, account_number)
);

CREATE INDEX idx_payout_recipients_user
    ON payout_recipients (user_id, active);

CREATE TABLE payout_withdrawals (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reference              VARCHAR(80)  NOT NULL UNIQUE,
    user_id                UUID         NOT NULL REFERENCES users(id),
    recipient_id           UUID         NOT NULL REFERENCES payout_recipients(id),
    amount_minor           BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency               VARCHAR(3)   NOT NULL DEFAULT 'GHS',
    status                 VARCHAR(24)  NOT NULL DEFAULT 'PENDING', -- PENDING | PROCESSING | SUCCESS | FAILED | REVERSED
    paystack_transfer_code VARCHAR(80),
    provider_status        VARCHAR(40),
    reason                 VARCHAR(200),
    failure_reason         VARCHAR(240),
    ledger_hold_entry_id   UUID         REFERENCES ledger_entries(id),
    ledger_final_entry_id  UUID         REFERENCES ledger_entries(id),
    completed_at           TIMESTAMPTZ,
    version                BIGINT       NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_payout_withdrawals_user_created
    ON payout_withdrawals (user_id, created_at DESC);

CREATE TABLE payment_webhook_events (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_key         VARCHAR(160) NOT NULL UNIQUE,
    event_type        VARCHAR(80)  NOT NULL,
    reference         VARCHAR(80),
    signature_valid   BOOLEAN      NOT NULL,
    processing_status VARCHAR(24)  NOT NULL, -- RECEIVED | PROCESSED | IGNORED | REJECTED | FAILED
    error_message     VARCHAR(240),
    received_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    processed_at      TIMESTAMPTZ
);

CREATE INDEX idx_payment_webhooks_reference
    ON payment_webhook_events (reference)
    WHERE reference IS NOT NULL;
