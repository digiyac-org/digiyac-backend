-- ============================================================
-- DIGIYAC V1 Baseline Schema
-- Append-only: never edit this file once merged to develop.
-- ============================================================

CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Universities & Campus Landmarks (Spatial SRID 4326)
CREATE TABLE universities (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name            VARCHAR(160) NOT NULL,
    slug            VARCHAR(80)  NOT NULL UNIQUE,
    currency        VARCHAR(3)   NOT NULL DEFAULT 'NGN',
    base_fee_minor  BIGINT       NOT NULL DEFAULT 50000,
    commission_bps  INT          NOT NULL DEFAULT 2000, -- 20.00%
    debt_limit_minor BIGINT      NOT NULL DEFAULT 250000,
    surge_multiplier NUMERIC(4,2) NOT NULL DEFAULT 1.00,
    is_active       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE campus_landmarks (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    university_id   UUID         NOT NULL REFERENCES universities(id),
    name            VARCHAR(120) NOT NULL,
    zone_code       VARCHAR(60)  NOT NULL,
    location        GEOGRAPHY(Point, 4326) NOT NULL,
    is_active       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_campus_landmarks_geo ON campus_landmarks USING GIST (location);

-- 2. Users & Upwork-Style Vetted Runners (Ban-Proof Fingerprints)
CREATE TABLE users (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    university_id   UUID         REFERENCES universities(id),
    full_name       VARCHAR(140) NOT NULL,
    phone           VARCHAR(32)  NOT NULL UNIQUE,
    email           VARCHAR(160) UNIQUE,
    password_hash   VARCHAR(255),
    role            VARCHAR(32)  NOT NULL DEFAULT 'STUDENT',
    account_tier    VARCHAR(32)  NOT NULL DEFAULT 'LIGHT', -- LIGHT | STANDARD | VERIFIED_SELLER
    is_suspended    BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE runner_profiles (
    user_id            UUID PRIMARY KEY REFERENCES users(id),
    university_id      UUID        NOT NULL REFERENCES universities(id),
    matric_number      VARCHAR(64) NOT NULL,
    bank_account_hash  VARCHAR(128) NOT NULL,
    id_document_url    TEXT        NOT NULL,
    live_selfie_url    TEXT        NOT NULL,
    guarantor_phone    VARCHAR(32) NOT NULL,
    transport_mode     VARCHAR(24) NOT NULL, -- FOOT | BICYCLE | SCOOTER | BIKE
    kyc_status         VARCHAR(24) NOT NULL DEFAULT 'PENDING_APPROVAL',
    trust_tier         INT         NOT NULL DEFAULT 1,
    rating_avg         NUMERIC(3,2) NOT NULL DEFAULT 5.00,
    is_online          BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_runner_university_matric UNIQUE (university_id, matric_number),
    CONSTRAINT uq_runner_bank_hash UNIQUE (bank_account_hash)
);

-- 3. Double-Entry Wallet & Ledger (All Money in BIGINT Minor Units)
CREATE TABLE wallet_accounts (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id    UUID        REFERENCES users(id), -- NULL for SYSTEM_* accounts
    account_type     VARCHAR(40) NOT NULL, -- USER_AVAILABLE | USER_LOCKED | SYSTEM_ESCROW_LIABILITY | SYSTEM_PLATFORM_REVENUE | SYSTEM_GATEWAY_CLEARING
    currency         VARCHAR(3)  NOT NULL DEFAULT 'NGN',
    balance_minor    BIGINT      NOT NULL DEFAULT 0,
    debt_limit_minor BIGINT      NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_wallet_type_currency UNIQUE (owner_user_id, account_type, currency)
);

CREATE TABLE ledger_entries (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key  VARCHAR(128) NOT NULL UNIQUE,
    reference_type   VARCHAR(40)  NOT NULL, -- ORDER_ESCROW_LOCK | ORDER_SETTLEMENT | PAYOUT | TOPUP
    reference_id     UUID         NOT NULL,
    description      VARCHAR(255) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE ledger_postings (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    ledger_entry_id  UUID        NOT NULL REFERENCES ledger_entries(id),
    wallet_account_id UUID       NOT NULL REFERENCES wallet_accounts(id),
    direction        VARCHAR(6)  NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount_minor     BIGINT      NOT NULL CHECK (amount_minor > 0),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ledger_postings_account ON ledger_postings (wallet_account_id, created_at);
