-- ============================================================
-- DIGIYAC V4 Default Pilot University Seed
-- Append-only: never edit this file once merged to develop.
-- ============================================================

INSERT INTO universities (
    id,
    name,
    slug,
    currency,
    base_fee_minor,
    commission_bps,
    debt_limit_minor,
    surge_multiplier,
    is_active
)
VALUES (
    '11111111-1111-1111-1111-111111111111',
    'University of Lagos (Akoka)',
    'unilag-akoka',
    'NGN',
    50000,
    2000,
    250000,
    1.00,
    TRUE
)
ON CONFLICT (slug) DO NOTHING;
