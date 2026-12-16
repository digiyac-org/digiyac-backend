# Spec: BE-03 Campus CRUD & Dynamic Pricing + BE-06 Geo Presence & Live Dispatch

## 1. Goal
Deliver the two remaining core operational modules of Sprint 1:
- **BE-03 (`campus`):** Canonical `University` and `CampusLandmark` APIs backed by PostgreSQL/PostGIS, an append-only `V6` migration syncing TTU's 11 Google-Maps-verified landmarks and GH₵5.00 base fee, and a `@Primary` `CampusPricingAdapter` implementing `DeliveryPricingPort` with live surge-multiplier support.
- **BE-06 (`geo` + `dispatch`):** Redis-backed runner presence (`GEOADD` + TTL heartbeat) via `RunnerPresencePort`, real-time `OrderReadyForDispatchEvent` wave dispatching with `WalletFacade.isCourierBlockedFromCashOrders(...)` cash-debt gating, WebSocket STOMP (`/ws`) offer push with JWT `CONNECT` auth, and REST presence/offer endpoints for both real-time and fallback polling clients.

## 2. Module Boundaries & Contracts
- **`campus`** owns `UniversityEntity`, `CampusLandmarkEntity`, `CampusService`, `CampusPricingAdapter` (`@Primary` `DeliveryPricingPort`), and `CampusController` (`/api/v1/campuses/**`).
  - Public `GET /api/v1/campuses` and `GET /api/v1/campuses/{universityId}/landmarks`.
  - Admin (`ADMIN`/`SUPER_ADMIN`) `POST /api/v1/campuses`, `PATCH /api/v1/campuses/{universityId}/pricing`, `POST /api/v1/campuses/{universityId}/landmarks`, `DELETE /api/v1/campuses/{universityId}/landmarks/{landmarkId}`.
- **`geo`** owns `RunnerPresencePort` and `RedisRunnerPresenceAdapter` (`StringRedisTemplate` Geo + TTL heartbeat keys).
- **`dispatch`** consumes `IdentityFacade`, `WalletFacade`, `RunnerPresencePort`, `OrderReadyForDispatchEvent`, and `OrderAssignedEvent` (never importing `identity`, `wallet`, or `delivery` entities/repositories).
  - Endpoints under `/api/v1/dispatch`:
    - `POST /presence/online`
    - `POST /presence/heartbeat`
    - `POST /presence/offline`
    - `GET /offers/my`
    - `POST /offers/{offerId}/decline`
  - WebSocket STOMP `/ws` (JWT verified on `CONNECT`), pushing `DispatchOfferResponse` to `/user/{runnerId}/queue/offers`.

## 3. Verification Criteria
- `CampusPricingAdapterTest`: verifies university base fee + distance steps (GH₵1.00 / 100m) * `surgeMultiplier` (BigDecimal half-up) + fallback when university missing.
- `DispatchServiceTest`: verifies online presence eligibility check, `PAY_ON_DELIVERY` cash-blocked runner filtering, wave offer creation on `OrderReadyForDispatchEvent`, decline exclusion, and offer cancellation on `OrderAssignedEvent`.
- Frontend `Super Admin` (`Campuses & Surge`) and `Campus PWA` (`CourierHubPage`) wired cleanly with `pnpm typecheck` and `pnpm build` passing.
