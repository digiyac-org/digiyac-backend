-- ============================================================
-- DIGIYAC V7 Generalize User Role (CUSTOMER) & National ID KYC
-- Append-only migration: never modify V1-V6.
-- ============================================================

UPDATE users
SET role = 'CUSTOMER'
WHERE role = 'STUDENT';

ALTER TABLE users
    ALTER COLUMN role SET DEFAULT 'CUSTOMER';

ALTER TABLE runner_profiles
    RENAME COLUMN matric_number TO national_id_number;

ALTER TABLE runner_profiles
    RENAME CONSTRAINT uq_runner_university_matric TO uq_runner_university_national_id;
