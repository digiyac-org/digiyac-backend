# Spec: BE-07 Admin Courier KYC Approval Queue & `SUPER_ADMIN` Bootstrap

Date: 2026-12-16 · Status: Active · Merge Danger: **Two-Way Door** (new `/api/v1/admin/**` endpoints + env-gated bootstrap; zero schema migration, zero `wallet`/`SecurityConfig` edits)

## 1. Goal & Non-Goals
- **Goal:** Enable `ADMIN` and `SUPER_ADMIN` users to list, approve, reject, and suspend TTU courier KYC applications via `/api/v1/admin/runners/kyc/**`, promoting approved students to `UserRole.RUNNER` atomically.
- **Goal:** Provide an env-gated, idempotent `SuperAdminBootstrapRunner` (no-op unless `SUPER_ADMIN_PASSWORD` is explicitly configured) so `super-admin` (`:3001`) can sign in locally and in staging without hardcoded SQL passwords.
- **Goal:** Bind the live KYC approval table into `digiyac-frontend/apps/super-admin/src/App.tsx`.
- **Non-Goals:** No Flyway schema migration, no changes to `SecurityConfig.java` or `wallet/`, and no courier payout bank-hash exposure in admin responses.

## 2. Domain Terms & Module Boundaries
- Grounded in [docs/DOMAIN.md](../DOMAIN.md): `RunnerProfile`, `RunnerKycStatus`, `UserRole`, `IdentityFacade`.
- **Boundary invariant:** `com.digiyac.core.admin` talks to `identity` **only** via `IdentityFacade` and public DTO `AdminRunnerKycView` — zero direct imports of `identity.entity` or `identity.repository`.

## 3. API & Interface Contract
- `GET /api/v1/admin/runners/kyc?status={PENDING_APPROVAL|APPROVED|REJECTED|SUSPENDED}` (optional `status` param) -> `ApiResponse<List<AdminRunnerKycView>>`
- `POST /api/v1/admin/runners/kyc/{userId}/approve` -> sets `RunnerKycStatus.APPROVED` and promotes `STUDENT` -> `RUNNER` -> `ApiResponse<AdminRunnerKycView>`
- `POST /api/v1/admin/runners/kyc/{userId}/reject` -> sets `RunnerKycStatus.REJECTED` -> `ApiResponse<AdminRunnerKycView>`
- `POST /api/v1/admin/runners/kyc/{userId}/suspend` -> sets `RunnerKycStatus.SUSPENDED` -> `ApiResponse<AdminRunnerKycView>`
- All routes guarded by `@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")`.
- Bootstrap config keys: `digiyac.admin.bootstrap.{email,phone,full-name,password}` (skipped when `password` is blank).

## 4. Runtime Proof Criteria
- `.\digiyac-backend\mvnw.cmd -f digiyac-backend\pom.xml -o test` passes all existing + new `BE-07` unit tests.
- `pnpm --dir digiyac-frontend typecheck` and `pnpm build` exit with code `0`.
- Independent Judge subagent audits backend & frontend diffs against this spec and `docs/DOMAIN.md`.

## 5. Implementation Slices
- **Slice 1 (`digiyac-backend`):** `AdminRunnerKycView`, `IdentityFacade` / `IdentityService` / entity methods, `AdminKycController`, `SuperAdminBootstrapRunner`, config/compose env wiring, and `AdminKycServiceTest`.
- **Slice 2 (`digiyac-frontend`):** `AdminRunnerKycView` + `api.admin.*` in `packages/shared/src/index.ts` and live `CourierKycQueuePage` in `apps/super-admin/src/App.tsx`.
