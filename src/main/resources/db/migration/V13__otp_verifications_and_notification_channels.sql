-- ============================================================
-- DIGIYAC V13 Signup OTP Verification & User Verified Contact Flags
-- Append-only migration: never modify V1-V12.
-- ============================================================

ALTER TABLE users
    ADD COLUMN phone_verified_at TIMESTAMPTZ,
    ADD COLUMN email_verified_at TIMESTAMPTZ;

CREATE TABLE auth_otp_challenges (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    channel                 VARCHAR(16)  NOT NULL,
    purpose                 VARCHAR(32)  NOT NULL,
    destination             VARCHAR(160) NOT NULL,
    code_hash               VARCHAR(64)  NOT NULL,
    failed_attempts         INT          NOT NULL DEFAULT 0,
    max_attempts            INT          NOT NULL DEFAULT 5,
    expires_at              TIMESTAMPTZ  NOT NULL,
    verified_at             TIMESTAMPTZ,
    verification_token_hash VARCHAR(64)  UNIQUE,
    verification_expires_at TIMESTAMPTZ,
    consumed_at             TIMESTAMPTZ,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_auth_otp_challenges_dest_purpose_created
    ON auth_otp_challenges (destination, purpose, created_at DESC);
