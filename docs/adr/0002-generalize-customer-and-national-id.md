# ADR-0002: Generalize Domain from Student-Only to General Public (`CUSTOMER` + `national_id_number`)

- **Status:** Accepted
- **Date:** 2026-12-23
- **Context:** DIGIYAC is expanding beyond TTU students to serve the general public in Takoradi, Ghana (and inter-city corridors per ADR-0001). Keeping `UserRole.STUDENT`, `matric_number`, and student-only UI copy creates domain drift and blocks non-student senders and couriers (e.g., Ghana Card holders and local dispatch riders).

## Decision
1. **Append-Only Schema Migration (`V7__generalize_user_role_and_national_id.sql`):**
   - Update existing `users.role = 'STUDENT'` rows to `'CUSTOMER'` and change the column default to `'CUSTOMER'`.
   - Rename `runner_profiles.matric_number` -> `national_id_number` and `uq_runner_university_matric` -> `uq_runner_university_national_id`.
2. **Backend & Frontend Contract Parity:**
   - Replace `UserRole.STUDENT` -> `UserRole.CUSTOMER`, `RegisterStudentRequest` -> `RegisterUserRequest`, and `matricNumber` -> `nationalIdNumber` across Java DTOs, repositories, services, and `@digiyac/shared`.
   - Generalize all UI copy in `campus-pwa` and `super-admin` from student/campus-only wording to **Customer / Sender**, **Ghana Card / National ID**, and **Takoradi, Ghana (TTU & surrounding areas)**.

## Consequences
- Pre-launch dev databases migrate cleanly via Flyway `V7` with zero legacy `STUDENT`/`matric_number` tech debt.
- Existing `STUDENT` JWTs issued before `V7` should re-authenticate or refresh once the updated backend restarts.
