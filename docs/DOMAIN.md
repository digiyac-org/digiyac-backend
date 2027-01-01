# DIGIYAC Backend Domain Map (`digiyac-core`)

Spring Boot 3.4 / Java 21 modular monolith for campus point-to-point delivery and double-entry escrow (`GHS` pesewas default; pilot campus: Takoradi Technical University `ttu-main`).

## 1. Ubiquitous Language & Entry-Point Map

| Canonical Term | Exact Domain Meaning | Banned Synonyms (Do Not Use) | Entry Points (Plain Paths) |
| --- | --- | --- | --- |
| `DeliveryOrder` | Point-to-point campus parcel errand with `tracking_code`, PostGIS pickup/dropoff points, hashed pickup/delivery OTPs, and optimistic-lock `version`. | `Shipment`, `ParcelJob`, `CartOrder` | `src/main/java/com/digiyac/core/delivery/entity/DeliveryOrderEntity.java`, `src/main/java/com/digiyac/core/delivery/controller/DeliveryController.java` |
| `OrderStatus` | 9-state delivery lifecycle (`AWAITING_PAYMENT` -> `SEARCHING_RUNNER` -> `ASSIGNED` -> `ARRIVED_PICKUP` -> `IN_TRANSIT` -> `DELIVERED`, plus `DISPUTED`, `CANCELLED`, `REFUNDED`). | `DeliveryState`, `JobStatus`, `FulfillmentStatus` | `src/main/java/com/digiyac/core/delivery/OrderStatus.java`, `src/main/java/com/digiyac/core/delivery/service/DeliveryService.java` |
| `PaymentMode` | Dual settlement discriminator: `ESCROW` (prepaid held in system escrow) vs `PAY_ON_DELIVERY` (runner keeps cash; commission debited from wallet). | `PaymentMethod`, `CheckoutMode`, `COD` | `src/main/java/com/digiyac/core/delivery/PaymentMode.java`, `src/main/java/com/digiyac/core/delivery/port/DeliverySettlementPort.java` |
| `RunnerProfile` | Vetted local courier profile enforcing ban-proof uniqueness on `(university_id, national_id_number)` (Ghana Card / National ID) and `bank_account_hash`, with `RunnerKycStatus` and `TransportMode`. | `DriverProfile`, `Rider`, `FleetAgent` | `src/main/java/com/digiyac/core/identity/entity/RunnerProfileEntity.java`, `src/main/java/com/digiyac/core/identity/controller/RunnerIdentityController.java` |
| `AccountTier` | User onboarding depth: `LIGHT` (guest phone checkout, no password) vs `STANDARD` (full registered `CUSTOMER`/`RUNNER`/`ADMIN`/`SUPER_ADMIN`). | `MembershipTier`, `SubscriptionPlan`, `UserLevel` | `src/main/java/com/digiyac/core/identity/AccountTier.java`, `src/main/java/com/digiyac/core/identity/controller/AuthController.java` |
| `OtpChallenge` | HMAC-SHA256 hashed 4-digit verification challenge (`OtpChannel`: `SMS`/`WHATSAPP`/`EMAIL`, `OtpPurpose`: `SIGNUP`) with PostgreSQL advisory-lock anti-pumping, `PESSIMISTIC_WRITE` attempt lockout, and single-use destination-bound `verificationToken`. | `AuthCode`, `PinChallenge`, `SmsToken` | `src/main/java/com/digiyac/core/identity/entity/OtpChallengeEntity.java`, `src/main/java/com/digiyac/core/identity/service/OtpVerificationService.java` |
| `WalletAccount` | Optimistically locked (`version`) ledger account keyed by `(owner_user_id, account_type, currency)` (`NULL` owner = singleton `SYSTEM_*` account) tracking `balance_minor` and `debt_limit_minor`. | `FloatAccount`, `CashBalance`, `MerchantWallet` | `src/main/java/com/digiyac/core/wallet/entity/WalletAccountEntity.java`, `src/main/java/com/digiyac/core/wallet/WalletFacade.java` |
| `AccountType` | 5-account chart (`USER_AVAILABLE`, `USER_LOCKED`, `SYSTEM_ESCROW_LIABILITY`, `SYSTEM_PLATFORM_REVENUE`, `SYSTEM_GATEWAY_CLEARING`) defining debit- vs credit-normal signed deltas. | `LedgerCategory`, `WalletKind`, `BucketType` | `src/main/java/com/digiyac/core/wallet/AccountType.java` |
| `LedgerEntry` / `LedgerPosting` | Immutable, `idempotency_key`-guarded double-entry journal header (`LedgerReferenceType`) and positive-amount `DEBIT`/`CREDIT` legs. | `WalletLog`, `BalanceAdjustment`, `JournalRow` | `src/main/java/com/digiyac/core/wallet/entity/LedgerEntryEntity.java`, `src/main/java/com/digiyac/core/wallet/service/LedgerService.java` |
| `Money` | Immutable value object strictly in integer minor units (`long amountMinor`, 3-letter ISO `currency`, default `GHS`) with basis-point (`commissionBps`, `/10_000`) math. | `CurrencyAmount`, `DecimalPrice`, `FloatFee` | `src/main/java/com/digiyac/core/common/Money.java` |
| `CommissionCalculator` | Pure domain calculator splitting `deliveryFee` by `commissionBps` into platform revenue and runner credit/debit, flagging `cashLocked` when balance <= `-debtLimit`. | `PayoutSplitter`, `FeeEngine`, `RoyaltyCalc` | `src/main/java/com/digiyac/core/wallet/CommissionCalculator.java` |
| `University` / `CampusLandmark` | Multi-tenant campus config (`slug`, `currency`, `base_fee_minor`, `commission_bps`, `debt_limit_minor`, `surge_multiplier`) and PostGIS `GEOGRAPHY(Point, 4326)` landmarks. | `Tenant`, `StoreLocation`, `Hub` | `src/main/resources/db/migration/V1__baseline_schema.sql`, `src/main/resources/db/migration/V5__ghana_default_campus_and_currency.sql` |
| `FulfillmentMode` / `TravelerTrip` | Planned dual delivery model (see `docs/adr/0001-tapered-pricing-and-corridor-crowdshipping.md`): `ON_DEMAND` (tapered campus/metro pricing + transport-mode filter) vs `CORRIDOR_TRIP` (inter-city on-route traveler schedule, `ESCROW`-only, `ParcelSize` bands). | `RideShare`, `BusCargo`, `CarpoolJob` | `docs/adr/0001-tapered-pricing-and-corridor-crowdshipping.md`, `docs/specs/2026-12-23-city-and-corridor-wayfinder.md` |

## 2. Strategic Module Boundaries

- **Dependency direction:**
  - `common` (`Money`, `ApiResponse`, `DomainException`) <- leaf shared by all modules.
  - `identity` exposes `IdentityFacade`, `OtpDeliveryPort`, and `PasswordResetDeliveryPort` -> consumed by `delivery` (and `dispatch`, `wallet`, `comms`); `config` (`SecurityConfig`) wires `identity.security.JwtAuthenticationFilter`.
  - `delivery` owns `DeliverySettlementPort` & `DeliveryPricingPort` and publishes Spring domain events (`OrderReadyForDispatchEvent`, `OrderAssignedEvent`, `OrderDeliveredEvent`, `OrderDisputedEvent`).
  - `wallet` implements `DeliverySettlementPort` via `WalletDeliverySettlementAdapter` (same ACID transaction) and exposes `WalletFacade` for `payment`, `dispatch`, and `admin`.
  - `campus` implements `DeliveryPricingPort` (`@Primary CampusPricingAdapter`) and owns `University` & `CampusLandmark` CRUD; `geo` exposes `RunnerPresencePort` (Redis Geo + TTL heartbeat), `CourierTelemetryPort` (ephemeral Redis TTL GPS telemetry), and pure `EtaCalculator` -> consumed by `dispatch` (and `delivery` for privacy-gated `ON_DEMAND` live tracking) alongside `IdentityFacade`, `WalletFacade`, and `delivery` events (`OrderReadyForDispatchEvent`, `OrderAssignedEvent`, `OrderTrackingStateChangedEvent`, `OrderDeliveredEvent`, `OrderCancelledEvent`, `OrderDisputedEvent`), and also serves public Redis-cached Ghana-wide autocomplete, Google Places session-token details, and reverse-geocoding backed by the proprietary `geo_places` PostGIS + `pg_trgm` catalog (`V14`) via `GeoPlacesController` (`GET /api/v1/geo/places/search`, `/details`, `/reverse`) and admin catalog management via `AdminGeoPlaceController` (`/api/v1/admin/geo/places`); `admin` consumes `AdminIdentityFacade`; `payment` handles Paystack checkout/webhooks/payouts; `comms` handles order chat, implements `OtpDeliveryPort` + `PasswordResetDeliveryPort` via `@Primary CommsNotificationBridge` (Arkesel SMS v2 / Resend Email with safe dev logging fallback), and dispatches `AFTER_COMMIT` transactional order alerts via `TransactionalAlertListener`.
- **Boundary rules:**
  1. **Cross-module calls only via facades/ports/events:** Never import another module's `entity/`, `repository/`, or `service/` directly.
  2. **Money & ledger invariants:** All monetary columns/DTOs use `BIGINT`/`long` minor units (`*_minor` + `Money`, never `double`/`float`); wallet balances mutate only through balanced, idempotent `LedgerEntry` + `LedgerPosting` writes.
  3. **Append-only schema:** Hibernate `ddl-auto: validate` with Flyway (`V1`–`V14`); never edit merged migration files.

## 3. Repo Merge-Danger Map

- **Two-Way Doors (reversible — move fast):**
  - `src/main/java/com/digiyac/core/delivery/` (non-settlement state/DTOs/controllers), `src/main/java/com/digiyac/core/common/`, `src/main/java/com/digiyac/core/campus/`, `src/main/java/com/digiyac/core/dispatch/`, `src/main/java/com/digiyac/core/geo/`, `src/main/java/com/digiyac/core/comms/`, `src/main/java/com/digiyac/core/admin/`, `src/test/`, `docs/`
- **One-Way Doors (irreversible / financial / security / infra — require explicit human approval):**
  - `src/main/resources/db/migration/` (append-only PostgreSQL/PostGIS schema & currency defaults)
  - `src/main/java/com/digiyac/core/wallet/` (double-entry ledger, escrow, commission, debt-limit locking)
  - `src/main/java/com/digiyac/core/payment/` (Paystack/Flutterwave gateways, HMAC webhooks, bank payouts)
  - `src/main/java/com/digiyac/core/config/SecurityConfig.java` & `src/main/java/com/digiyac/core/identity/security/` (stateless JWT auth, RBAC, permitAll routes)
  - `src/main/resources/application.yml`, `infra/`, `Dockerfile`, `.github/workflows/ci.yml`, `.github/CODEOWNERS`
