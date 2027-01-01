-- ============================================================
-- DIGIYAC V14 Nationwide Ghana Place Catalog (Proprietary Local POI Graph)
-- Enables sub-5ms fuzzy search (pg_trgm), PostGIS proximity ranking,
-- GhanaPostGPS digital address matching, and local reverse-geocode boost.
-- Append-only migration: never modify V1-V13.
-- ============================================================

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE IF NOT EXISTS geo_places (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name             VARCHAR(160) NOT NULL,
    aliases          TEXT         NOT NULL DEFAULT '',
    category         VARCHAR(48)  NOT NULL DEFAULT 'LANDMARK',
    area             VARCHAR(120),
    city             VARCHAR(80)  NOT NULL,
    region           VARCHAR(80)  NOT NULL,
    digital_address  VARCHAR(32),
    location         GEOGRAPHY(Point, 4326) NOT NULL,
    popularity_score INT          NOT NULL DEFAULT 100,
    source           VARCHAR(32)  NOT NULL DEFAULT 'DIGIYAC_VERIFIED',
    is_active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_geo_places_name_city
    ON geo_places (LOWER(name), LOWER(city));

CREATE INDEX IF NOT EXISTS idx_geo_places_geo
    ON geo_places USING GIST (location);

CREATE INDEX IF NOT EXISTS idx_geo_places_search_trgm
    ON geo_places USING GIN (
        LOWER(name || ' ' || aliases || ' ' || COALESCE(area, '') || ' ' || city || ' ' || region) gin_trgm_ops
    );

CREATE INDEX IF NOT EXISTS idx_geo_places_digital_addr
    ON geo_places (UPPER(digital_address))
    WHERE digital_address IS NOT NULL;

-- Seed high-demand verified Ghanaian landmarks, universities, hostels, markets,
-- malls, junctions, hospitals, transport hubs, and residential areas nationwide.
INSERT INTO geo_places (name, aliases, category, area, city, region, digital_address, location, popularity_score)
SELECT v.name, v.aliases, v.category, v.area, v.city, v.region, v.digital_address,
       ST_SetSRID(ST_MakePoint(v.lng, v.lat), 4326)::geography,
       v.popularity_score
FROM (VALUES
    -- Greater Accra Region
    ('Osu Oxford Street', 'Oxford St, Osu, Danquah Circle, Osu Night Market', 'LANDMARK', 'Osu', 'Accra', 'Greater Accra', NULL, -0.18190, 5.55600, 180),
    ('East Legon', 'American House, A&C Mall, Shiashie, East Legon', 'ESTATE', 'East Legon', 'Accra', 'Greater Accra', NULL, -0.15520, 5.63580, 175),
    ('Accra Mall', 'Tetteh Quarshie Mall, Spintex Mall', 'MALL', 'Tetteh Quarshie', 'Accra', 'Greater Accra', 'GA-211-3608', -0.17310, 5.62210, 190),
    ('Airport City', 'Marina Mall, Airport Residential, Liberation Road', 'LANDMARK', 'Airport City', 'Accra', 'Greater Accra', NULL, -0.17320, 5.60520, 175),
    ('Kotoka International Airport (KIA)', 'KIA, Terminal 3, Accra Airport', 'AIRPORT', 'Airport', 'Accra', 'Greater Accra', 'GL-126-7956', -0.16678, 5.60519, 195),
    ('Marina Mall', 'Airport City Mall', 'MALL', 'Airport City', 'Accra', 'Greater Accra', NULL, -0.17650, 5.60410, 150),
    ('A&C Mall', 'A and C Shopping Mall, East Legon Mall', 'MALL', 'East Legon', 'Accra', 'Greater Accra', NULL, -0.15360, 5.63820, 155),
    ('West Hills Mall', 'Weija Mall, Dunkonah', 'MALL', 'Weija', 'Accra', 'Greater Accra', NULL, -0.34080, 5.55790, 160),
    ('Junction Mall', 'Nungua Mall, Spintex Junction Mall', 'MALL', 'Nungua', 'Accra', 'Greater Accra', NULL, -0.07360, 5.60330, 150),
    ('Achimota Retail Centre', 'Achimota Mall, Dome Crossing', 'MALL', 'Achimota', 'Accra', 'Greater Accra', NULL, -0.22860, 5.63860, 145),
    ('Kwame Nkrumah Circle', 'Circle, Nkrumah Interchange, VIP Station Circle, Neoplan Station', 'JUNCTION', 'Adabraka', 'Accra', 'Greater Accra', NULL, -0.21310, 5.56980, 185),
    ('Madina Market', 'Madina Zongo Junction, Madina Station', 'MARKET', 'Madina', 'Accra', 'Greater Accra', NULL, -0.16840, 5.67980, 170),
    ('Makola Market', 'Accra Central, Rawlings Park, Tudu', 'MARKET', 'Accra Central', 'Accra', 'Greater Accra', NULL, -0.20710, 5.54760, 175),
    ('Kaneshie Market', 'Kaneshie First Light, Kaneshie Station', 'MARKET', 'Kaneshie', 'Accra', 'Greater Accra', NULL, -0.23710, 5.56700, 170),
    ('Spintex Road (Flower Pot)', 'Spintex, Manet Junction, Baatsona, Coca Cola Roundabout', 'JUNCTION', 'Spintex', 'Accra', 'Greater Accra', NULL, -0.12350, 5.63260, 165),
    ('Tetteh Quarshie Interchange', 'TQ Roundabout, Tetteh Quarshie', 'JUNCTION', 'Shiashie', 'Accra', 'Greater Accra', NULL, -0.17530, 5.61970, 160),
    ('Lapaz', 'N1 Highway Lapaz, Las Palmas, Abeka Lapaz', 'JUNCTION', 'Lapaz', 'Accra', 'Greater Accra', NULL, -0.24960, 5.60740, 160),
    ('Cantonments', 'US Embassy Accra, Switchback Road, Cantonments', 'ESTATE', 'Cantonments', 'Accra', 'Greater Accra', NULL, -0.17430, 5.57620, 155),
    ('Labone', 'Labone Junction, Coffee Shop Labone', 'ESTATE', 'Labone', 'Accra', 'Greater Accra', NULL, -0.17310, 5.56650, 150),
    ('Dzorwulu', 'Dzorwulu Junction, Fiesta Royale', 'ESTATE', 'Dzorwulu', 'Accra', 'Greater Accra', NULL, -0.19770, 5.60940, 145),
    ('Airport Residential Area', 'Airport West, Association International', 'ESTATE', 'Airport Residential', 'Accra', 'Greater Accra', NULL, -0.18460, 5.60120, 150),
    ('Tse Addo', 'Trade Fair, La Tse Addo, Burma Camp', 'ESTATE', 'La', 'Accra', 'Greater Accra', NULL, -0.14190, 5.57660, 145),
    ('Dansoman', 'Dansoman Control, Sahara, Exhibition', 'ESTATE', 'Dansoman', 'Accra', 'Greater Accra', NULL, -0.26120, 5.54840, 150),
    ('Adenta Barrier', 'Adenta Housing Down, SSNIT Flats Adenta', 'JUNCTION', 'Adenta', 'Accra', 'Greater Accra', NULL, -0.15920, 5.71260, 150),
    ('Korle Bu Teaching Hospital', 'Korle Bu, KBTH', 'HOSPITAL', 'Korle Gonno', 'Accra', 'Greater Accra', 'GA-221-1570', -0.22750, 5.53780, 175),
    ('37 Military Hospital', '37 Station, 37 Roundabout, Liberation Road', 'HOSPITAL', 'Cantonments', 'Accra', 'Greater Accra', NULL, -0.18430, 5.58820, 175),
    ('University of Ghana (Legon)', 'UG, Legon Main Gate, Balme Library, Okponglo', 'CAMPUS', 'Legon', 'Accra', 'Greater Accra', 'GA-490-9910', -0.18700, 5.65060, 190),
    ('UG Pentagon Hall', 'African Union Hall, Pent, Legon Hostel', 'HOSTEL', 'Legon', 'Accra', 'Greater Accra', NULL, -0.18110, 5.65630, 155),
    ('UG Commonwealth Hall', 'Vandal City, Legon', 'HOSTEL', 'Legon', 'Accra', 'Greater Accra', NULL, -0.18970, 5.65120, 145),
    ('UG Jean Nelson Aka Hall', 'Jean Nelson, Diaspora Halls, Evandy, Bani, TF Hostel', 'HOSTEL', 'Legon', 'Accra', 'Greater Accra', NULL, -0.19320, 5.63920, 150),
    ('UPSA (Madina)', 'University of Professional Studies Accra, IPS', 'CAMPUS', 'Madina', 'Accra', 'Greater Accra', NULL, -0.16560, 5.66190, 170),
    ('GIMPA (Greenhill)', 'Ghana Institute of Management and Public Administration, Achimota', 'CAMPUS', 'Greenhill', 'Accra', 'Greater Accra', NULL, -0.20070, 5.63340, 150),
    ('Accra Technical University (ATU)', 'Accra Poly, Barnes Road, Tudu', 'CAMPUS', 'Tudu', 'Accra', 'Greater Accra', NULL, -0.20550, 5.55420, 160),
    ('Ashesi University', 'Berekuso, Ashesi Campus', 'CAMPUS', 'Berekuso', 'Accra', 'Eastern', NULL, -0.21990, 5.75970, 155),
    ('Central University (Miotso)', 'Miotso Campus, Prampram Road', 'CAMPUS', 'Miotso', 'Tema', 'Greater Accra', NULL, 0.08840, 5.76470, 140),
    ('Tema Community 1', 'Tema Station, Community 1 Market, Meridian', 'LANDMARK', 'Community 1', 'Tema', 'Greater Accra', NULL, -0.01660, 5.66980, 170),
    ('Tema Community 11', 'Community 11 Hospital, Tema Comm 11', 'ESTATE', 'Community 11', 'Tema', 'Greater Accra', NULL, -0.00850, 5.69480, 145),
    ('Tema Harbour', 'Tema Port, GPHA, Harbour Roundabout', 'LANDMARK', 'Harbour Area', 'Tema', 'Greater Accra', NULL, 0.00630, 5.62950, 155),
    ('Ashaiman Main Station', 'Ashaiman Market, Underbridge, Lebanon', 'STATION', 'Ashaiman', 'Tema', 'Greater Accra', NULL, -0.03290, 5.69440, 150),
    ('Kasoa New Market', 'Kasoa Interchange, Kasoa Station, Ofaakor', 'MARKET', 'Kasoa', 'Kasoa', 'Central', NULL, -0.42270, 5.53450, 160),

    -- Western Region (Takoradi / Sekondi / Tarkwa)
    ('Takoradi Market Circle', 'Market Circle, Tadi Circle, Takoradi Central', 'MARKET', 'Market Circle', 'Takoradi', 'Western', 'WS-204-5512', -1.75860, 4.89740, 185),
    ('TTU Main Campus', 'Takoradi Technical University, Effia-Kuma, Takoradi Poly', 'CAMPUS', 'Effia-Kuma', 'Takoradi', 'Western', NULL, -1.75645, 4.90911, 185),
    ('TTU BU Campus', 'BU Campus, Business University Campus Takoradi', 'CAMPUS', 'New Takoradi', 'Takoradi', 'Western', NULL, -1.77120, 4.89980, 145),
    ('Takoradi Mall', 'Apollo Mall, Kwesimintsim, Takoradi Shopping Mall', 'MALL', 'Apollo', 'Takoradi', 'Western', NULL, -1.78780, 4.92250, 165),
    ('Anaji Estates', 'Anaji Choice Mart, Anaji Westline, Anaji Fie', 'ESTATE', 'Anaji', 'Takoradi', 'Western', NULL, -1.77640, 4.93170, 160),
    ('Beach Road Takoradi', 'Atlantic Hotel, Chapel Hill, Beach Road', 'LANDMARK', 'Beach Road', 'Takoradi', 'Western', NULL, -1.75240, 4.88860, 155),
    ('Airport Ridge Takoradi', 'Takoradi Airport, Air Force Base, Ridge', 'ESTATE', 'Airport Ridge', 'Takoradi', 'Western', NULL, -1.77160, 4.89380, 150),
    ('Effia-Kuma', 'Effia-Kuma New Site, Effia-Kuma Zongo', 'ESTATE', 'Effia-Kuma', 'Takoradi', 'Western', NULL, -1.75360, 4.91820, 145),
    ('Sekondi Central', 'Sekondi Market, Essikado, European Town', 'LANDMARK', 'Sekondi', 'Sekondi-Takoradi', 'Western', NULL, -1.71360, 4.93400, 145),
    ('Takoradi Harbour', 'Takoradi Port, GPHA Takoradi', 'LANDMARK', 'Harbour', 'Takoradi', 'Western', NULL, -1.74430, 4.88420, 150),
    ('UMaT Tarkwa', 'University of Mines and Technology, Tarkwa', 'CAMPUS', 'Tarkwa', 'Tarkwa', 'Western', NULL, -1.99940, 5.29830, 150),

    -- Ashanti Region (Kumasi)
    ('KNUST Main Gate', 'Kwame Nkrumah University of Science and Technology, Tech, Kumasi', 'CAMPUS', 'KNUST', 'Kumasi', 'Ashanti', 'AK-385-1973', -1.57160, 6.67450, 190),
    ('KNUST Tech Junction', 'Tech Junction, Ayigya, Kumasi Tech', 'JUNCTION', 'Ayigya', 'Kumasi', 'Ashanti', NULL, -1.56460, 6.68280, 175),
    ('KNUST Unity Hall (Conti)', 'Continental Hall, Conti, KNUST Hostel', 'HOSTEL', 'KNUST', 'Kumasi', 'Ashanti', NULL, -1.57620, 6.67660, 155),
    ('KNUST Ayeduase', 'Ayeduase Gate, Kotei, New Site KNUST', 'HOSTEL', 'Ayeduase', 'Kumasi', 'Ashanti', NULL, -1.56320, 6.67310, 160),
    ('Kejetia Market', 'Kejetia Central Market, Kumasi Central, Adum Kejetia', 'MARKET', 'Adum', 'Kumasi', 'Ashanti', NULL, -1.62270, 6.69870, 185),
    ('Adum Central', 'Adum Kumasi, Prempeh II Street, Pampaso', 'LANDMARK', 'Adum', 'Kumasi', 'Ashanti', NULL, -1.62380, 6.69290, 175),
    ('Kumasi City Mall', 'Asokwa Mall, Lake Road Kumasi', 'MALL', 'Asokwa', 'Kumasi', 'Ashanti', NULL, -1.60850, 6.67120, 175),
    ('Asafo Market & VIP Station', 'Asafo Interchange, VIP Bus Terminal Kumasi', 'STATION', 'Asafo', 'Kumasi', 'Ashanti', NULL, -1.61340, 6.68620, 170),
    ('Komfo Anokye Teaching Hospital (KATH)', 'Gee, Komfo Anokye, Bantama Roundabout', 'HOSPITAL', 'Bantama', 'Kumasi', 'Ashanti', NULL, -1.62920, 6.69740, 170),
    ('Bantama', 'Bantama High Street, Cultural Centre Kumasi', 'ESTATE', 'Bantama', 'Kumasi', 'Ashanti', NULL, -1.63520, 6.70420, 150),
    ('Ahodwo Roundabout', 'Ahodwo, Nhyiaeso, Danyame', 'ESTATE', 'Ahodwo', 'Kumasi', 'Ashanti', NULL, -1.62030, 6.66730, 155),
    ('Santasi Roundabout', 'Santasi, Opoku Ware, Patasi', 'JUNCTION', 'Santasi', 'Kumasi', 'Ashanti', NULL, -1.64480, 6.66560, 150),
    ('Sofoline Interchange', 'Sofoline, Abuakwa Road', 'JUNCTION', 'Sofoline', 'Kumasi', 'Ashanti', NULL, -1.65120, 6.70050, 145),

    -- Central Region (Cape Coast / Winneba)
    ('University of Cape Coast (UCC)', 'UCC Main Gate, Amamoma, Ayensu, Science Market', 'CAMPUS', 'Cape Coast', 'Cape Coast', 'Central', NULL, -1.28250, 5.10360, 180),
    ('Cape Coast Castle', 'Victoria Park, Chapel Square', 'LANDMARK', 'Cape Coast Central', 'Cape Coast', 'Central', NULL, -1.24140, 5.10360, 155),
    ('Kotokuraba Market', 'Kotokuraba, Cape Coast Central Market', 'MARKET', 'Cape Coast Central', 'Cape Coast', 'Central', NULL, -1.24620, 5.10950, 160),
    ('Pedu Junction', 'Pedu Station, Cape Coast Highway', 'JUNCTION', 'Pedu', 'Cape Coast', 'Central', NULL, -1.26650, 5.12580, 150),
    ('University of Education, Winneba (UEW)', 'UEW North Campus, South Campus, Winneba', 'CAMPUS', 'Winneba', 'Winneba', 'Central', NULL, -0.62560, 5.35140, 160),

    -- Northern, Eastern, Volta, Bono, Upper East & Upper West Regions
    ('Tamale Central Market', 'Tamale Taxi Rank, Aboabo Market, Tamale Jubilee Park', 'MARKET', 'Tamale Central', 'Tamale', 'Northern', NULL, -0.85330, 9.40750, 170),
    ('UDS Tamale Campus', 'University for Development Studies, Dungu, Nyankpala', 'CAMPUS', 'Dungu', 'Tamale', 'Northern', NULL, -0.88340, 9.37380, 160),
    ('Tamale Teaching Hospital', 'TTH, Salaga Road Tamale', 'HOSPITAL', 'Tamale', 'Tamale', 'Northern', NULL, -0.82410, 9.39240, 150),
    ('Koforidua Central Market', 'Jackson Park, Koforidua Station', 'MARKET', 'Koforidua Central', 'Koforidua', 'Eastern', NULL, -0.25910, 6.09410, 155),
    ('Koforidua Technical University (KTU)', 'Koforidua Poly, KTU Campus', 'CAMPUS', 'Koforidua', 'Koforidua', 'Eastern', NULL, -0.26430, 6.06630, 145),
    ('Ho Central Market', 'Ho Main Station, Civic Centre Ho', 'MARKET', 'Ho Central', 'Ho', 'Volta', NULL, 0.47130, 6.60080, 150),
    ('Ho Technical University (HTU)', 'Ho Poly, HTU Campus', 'CAMPUS', 'Ho', 'Ho', 'Volta', NULL, 0.46180, 6.59940, 145),
    ('Sunyani Central Market', 'Sunyani Main Station, Jubilee Park Sunyani', 'MARKET', 'Sunyani Central', 'Sunyani', 'Bono', NULL, -2.32680, 7.33990, 150),
    ('UENR Sunyani', 'University of Energy and Natural Resources, Fiapre', 'CAMPUS', 'Fiapre', 'Sunyani', 'Bono', NULL, -2.34220, 7.34710, 145),
    ('Bolgatanga Central Market', 'Bolga Station, Upper East Central', 'MARKET', 'Bolgatanga', 'Bolgatanga', 'Upper East', NULL, -0.85140, 10.78560, 140),
    ('Wa Central Market', 'Wa Station, UDS Wa, SDD-UBIDS', 'MARKET', 'Wa', 'Wa', 'Upper West', NULL, -2.50190, 10.06010, 140)
) AS v(name, aliases, category, area, city, region, digital_address, lng, lat, popularity_score)
ON CONFLICT (LOWER(name), LOWER(city)) DO NOTHING;

-- Also mirror verified TTU campus landmarks into geo_places so campus halls/blocks
-- resolve nationwide with zero external API latency.
INSERT INTO geo_places (name, aliases, category, area, city, region, location, popularity_score, source)
SELECT cl.name,
       'TTU, Takoradi Technical University, ' || cl.zone_code,
       UPPER(cl.zone_code),
       'TTU Main Campus',
       'Takoradi',
       'Western',
       cl.location,
       135,
       'CAMPUS_LANDMARK'
FROM campus_landmarks cl
WHERE cl.is_active = TRUE
ON CONFLICT (LOWER(name), LOWER(city)) DO NOTHING;
