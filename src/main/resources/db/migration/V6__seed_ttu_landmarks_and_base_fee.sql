-- ============================================================
-- DIGIYAC V6 TTU Verified Landmarks & Base Fee Alignment
-- Append-only migration: never modify V1-V5.
-- ============================================================

UPDATE universities
SET base_fee_minor = 500
WHERE id = '11111111-1111-1111-1111-111111111111';

INSERT INTO campus_landmarks (university_id, name, zone_code, location)
SELECT '11111111-1111-1111-1111-111111111111', v.name, v.zone_code,
       ST_SetSRID(ST_MakePoint(v.lng, v.lat), 4326)::geography
FROM (VALUES
    ('TTU Main Campus',                'Central',  -1.7564459, 4.9091148),
    ('Oduro Block',                    'Academic', -1.7563530, 4.9097171),
    ('Ahanta Hall',                    'Hostels',  -1.7552393, 4.9069900),
    ('Nzema Mensah Hall',              'Hostels',  -1.7546232, 4.9068440),
    ('Prof. Duncan Hall',              'Hostels',  -1.7540657, 4.9073162),
    ('University Hall',                'Hostels',  -1.7556900, 4.9071706),
    ('SRC Hall',                       'Campus',   -1.7549808, 4.9069352),
    ('Faculty of Engineering',         'Academic', -1.7555028, 4.9075520),
    ('Faculty of Applied Arts & Tech', 'Academic', -1.7561417, 4.9080206),
    ('Annan Block',                    'Academic', -1.7561871, 4.9098457),
    ('TTU Clinic',                     'Campus',   -1.7554686, 4.9075364)
) AS v(name, zone_code, lng, lat)
WHERE EXISTS (
    SELECT 1 FROM universities WHERE id = '11111111-1111-1111-1111-111111111111'
)
AND NOT EXISTS (
    SELECT 1
    FROM campus_landmarks cl
    WHERE cl.university_id = '11111111-1111-1111-1111-111111111111'
      AND LOWER(cl.name) = LOWER(v.name)
);
