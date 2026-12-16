# Spec: Courier KYC & Super Admin Queue Full-Stack Sync

## 1. Goal & Non-Goals
- **Goal:** Keep courier KYC status, user roles, and the Super Admin KYC Queue strictly synchronized across `digiyac-backend`, `campus-pwa`, and `super-admin`, and allow `REJECTED` couriers to fix and resubmit their KYC without weakening ban-proof uniqueness or suspension rules.
- **Non-Goals:** No new Flyway schema migrations; no WebSocket STOMP broker topic for admin KYC (5s polling + window-focus refresh keeps operational complexity low).

## 2. Domain Invariants & Merge Danger
- **Two-Way Door:** Pure Java service/controller + React UI changes; zero Flyway migrations and zero `SecurityConfig.java` changes (`POST /api/v1/auth/refresh` uses the existing authenticated filter).
- **Ban-Proof Invariant Preserved:**
  - `SUSPENDED` couriers and suspended users **cannot** resubmit KYC.
  - Only `REJECTED` profiles may resubmit (`resubmit(...)` resets `kycStatus = PENDING_APPROVAL` and `online = false`).
  - Uniqueness checks on `(university_id, matric_number)` and `bank_account_hash` exclude only the resubmitting `userId` (`...AndUserIdNot`), still blocking collisions with any other runner.
- **Session Role Sync:** `POST /api/v1/auth/refresh` re-reads the active `UserEntity` from Postgres and issues a fresh `AuthTokenResponse` so newly approved couriers immediately receive `role: RUNNER` in both JWT and `localStorage` without logging out.

## 3. Contract & UI Sync Rules
- **Backend:**
  - `POST /api/v1/runners/kyc`: creates new profile or updates existing `REJECTED` profile back to `PENDING_APPROVAL`.
  - `POST /api/v1/auth/refresh`: authenticated endpoint returning fresh `ApiResponse<AuthTokenResponse>`.
- **Frontend (`@digiyac/shared`, `campus-pwa`, `super-admin`):**
  - `fetchApi` throws typed `ApiError(message, status)`; `CourierHubPage` treats only `404` as unapplied (`kycMissing = true`), surfacing all other errors.
  - `CourierHubPage`: 5s polling + window-focus sync while `PENDING_APPROVAL`; auto-calls `api.auth.refresh()` on transition to `APPROVED`; shows edit-and-resubmit form when `REJECTED`.
  - `super-admin`: 5s silent background polling + window-focus sync on `CourierKycQueuePage` + live pending count badge in sidebar navigation.
