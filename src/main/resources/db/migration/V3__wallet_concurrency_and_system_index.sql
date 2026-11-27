-- ============================================================
-- DIGIYAC V3 Wallet Concurrency & System Account Uniqueness
-- Append-only: never edit this file once merged to develop.
-- ============================================================

ALTER TABLE wallet_accounts
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE UNIQUE INDEX uq_system_wallet_type_currency
    ON wallet_accounts (account_type, currency)
    WHERE owner_user_id IS NULL;
