# Sprint 1 Backend Backlog (`digiyac-backend`)

| Ticket | Module | Status | Summary & Team Integration Hooks |
| :--- | :--- | :--- | :--- |
| **BE-01** | `identity` | **DONE** | Student Sign-Up (`/api/v1/auth/register`), Login (`/login`), 10s Light Guest Checkout (`/guest`), JWT `HS256` auth filter. |
| **BE-02** | `identity` | **DONE** | Courier KYC (`/api/v1/runners/kyc`) with ban-proof `(university_id, matric_number)` & `bank_account_hash`, exposing `IdentityFacade`. |
| **BE-03** | `campus` | **DONE** | University & Landmark CRUD (`CampusController`, PostGIS `V6` TTU 11 verified landmarks) + `@Primary` `CampusPricingAdapter` (`DeliveryPricingPort` with surge multiplier). |
| **BE-04** | `wallet` | **DONE** | Double-entry `LedgerService` (`V3__wallet_concurrency_and_system_index.sql`, `GHS` minor units), `WalletController` (`/api/v1/wallets/**`), `WalletFacade`, and `WalletDeliverySettlementAdapter`. |
| **BE-05** | `delivery` | **DONE** | Order lifecycle (`V2__delivery_orders.sql`), `ESCROW` / `PAY_ON_DELIVERY`, TTU `GHS` base fare, 50m geofence, pickup photo + 4-digit OTPs, domain events. |
| **BE-06** | `dispatch` + `geo` | **DONE** | `RunnerPresencePort` (`RedisRunnerPresenceAdapter` GEOADD + TTL heartbeat), `OrderReadyForDispatchEvent` wave engine with `WalletFacade.isCourierBlockedFromCashOrders(...)` filter, WebSocket STOMP `/ws` JWT auth & offer push (`DispatchController`). |
| **BE-07** | `admin` | **DONE** | `GET /api/v1/admin/runners/kyc`, approve/reject/suspend KYC endpoints (`AdminKycController` via `AdminIdentityFacade`), and env-gated `SuperAdminBootstrapRunner`. |
| **BE-08** | `payment` | Pending | Paystack Ghana MoMo/card checkout and HMAC webhook verification for escrow top-ups and courier payouts. |
