-- ============================================================
-- DIGIYAC V5 Ghana Default Pilot Campus (TTU Takoradi) & GHS Currency
-- Append-only migration: never modify V1-V4.
-- ============================================================

UPDATE universities
SET name = 'Takoradi Technical University (TTU)',
    slug = 'ttu-main',
    currency = 'GHS',
    base_fee_minor = 1000,
    debt_limit_minor = 5000
WHERE id = '11111111-1111-1111-1111-111111111111';

ALTER TABLE universities ALTER COLUMN currency SET DEFAULT 'GHS';
ALTER TABLE wallet_accounts ALTER COLUMN currency SET DEFAULT 'GHS';
ALTER TABLE delivery_orders ALTER COLUMN currency SET DEFAULT 'GHS';
