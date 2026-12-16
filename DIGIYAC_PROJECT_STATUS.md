# DIGIYAC Backend Project Status

Audit date: 2026-12-12

## 1. Project Overview

DIGIYAC is a Java 21 / Spring Boot modular monolith for campus package delivery. The repository contains both a backend and frontend workspace; this report covers the backend at `digiyac-backend/` only.

The implemented core currently covers student and guest identity, JWT authentication, courier KYC submission, delivery order creation and state transitions, and a unit-tested double-entry wallet/ledger. Live Docker Compose infrastructure is healthy and the application API is reachable.

The project is an early working core, not production-ready. Campus administration, real dispatch, Redis tracking, WebSocket communication, payment gateways, admin operations, and complete integration testing are not implemented.

## 2. Actual Backend Architecture

- Style: single deployable Spring Boot modular monolith.
- Package root: `src/main/java/com/digiyac/core`
- Main application: `com.digiyac.core.DigiyacCoreApplication`
- Modules:
  - `common`: API envelopes, money, domain exceptions, exception handling, system ping.
  - `identity`: users, guest/light accounts, JWT, student registration/login, courier KYC.
  - `delivery`: order entity, lifecycle, geofence checks, pickup proof and OTP completion.
  - `wallet`: wallet accounts, ledger entries/postings, commission and settlement adapters.
  - `config`: stateless Spring Security.
  - `campus`, `dispatch`, `geo`, `comms`, `payment`, and `admin`: package declarations only; no implementation classes.

## 3. Technologies and Dependencies

- Java 21.0.13
- Spring Boot 3.4.5
- Maven Wrapper 3.9.9
- Spring Web, Validation, Security, WebSocket, JPA, Redis, Actuator
- PostgreSQL 16.4 with PostGIS
- Flyway
- Hibernate Spatial
- Redis 7
- Springdoc OpenAPI 2.8.5
- Virtual threads enabled
- Docker / Docker Compose
- BCrypt password and pickup/OTP hashing
- JUnit 5, AssertJ, Spring Test and Spring Security Test

Build configuration: `pom.xml`

Runtime configuration: `src/main/resources/application.yml`

## 4. Completed Modules and Status

### Identity and authentication

Status: partially implemented and unit-tested.

- Standard student registration and guest account creation in `identity/service/IdentityService.java`.
- Guest-to-standard account upgrade by normalized phone number.
- BCrypt password storage.
- Email/phone login.
- HS256 JWT issuance and verification in `identity/security/JwtTokenService.java`.
- Stateless JWT filter in `identity/security/JwtAuthenticationFilter.java`.
- Courier KYC submission and approval-status lookup.
- Uniqueness protection for `(university_id, matric_number)` and bank account hash.

Not present:

- Refresh tokens or revocation.
- Guest phone/OTP claiming despite README claims.
- Email/phone rate limiting or login brute-force protection.
- Admin courier KYC approval/rejection.
- SUPER_ADMIN bootstrap.

### Delivery

Status: implemented in unit tests, but only partially production-integrated.

- Delivery creation and fee quote.
- Escrow or pay-on-delivery mode.
- Optimistic-locking delivery state entity.
- Courier assignment.
- 50-meter pickup/drop-off geofence.
- Pickup photo URL and pickup PIN.
- 4-digit delivery OTP, hashed with BCrypt.
- Five-attempt OTP lock.
- Dispute and cancellation transitions.
- Public tracking by tracking code.
- Participant/admin ownership checks for non-public operations.

Main implementation: `delivery/service/DeliveryService.java`

State entity: `delivery/entity/DeliveryOrderEntity.java`

State enum: `delivery/OrderStatus.java`

Important limitation:

- Payment confirmation is manually exposed only to ADMIN/SUPER_ADMIN and no Paystack or Flutterwave payment verification exists.
- The geofence accepts raw GPS coordinates and does not validate campus or landmark membership.
- No real Redis/WebSocket dispatch listener exists.
- Arriving at drop-off only records a timestamp; it does not enforce or start a real timed waiting timer beyond that field.

### Wallet and double-entry accounting

Status: implemented and unit-tested.

- Minor-unit `long` monetary storage.
- Double-entry ledger entries and postings.
- Wallet available/locked accounts.
- Escrow lock/refund operations.
- Escrow settlement.
- Pay-on-delivery commission debt.
- Debt-limit locking.
- Escrow settlement offsets existing courier debt.
- Withdrawal hold/finalize/reverse operations.
- Idempotency checks for selected ledger operations.
- `@Version` wallet and order concurrency fields.
- Platform finance snapshot.

Main implementation: `wallet/service/LedgerService.java`

Test status is described below.

Limitations:

- Unit tests use proxy/JPA-repository doubles rather than a real PostgreSQL database.
- Concurrent persistence behavior is not integration-tested.
- No database or application constraint prevents arbitrary creation of a wallet/ledger entry except service logic.
- Payout operations exist as ledger primitives only; no payout API or gateway workflow exists.

## 5. Incomplete Modules

### Campus management

Status: not implemented.

The schema contains `universities` and `campus_landmarks`, but `campus/` contains only `package-info.java`. No university, landmark, zone, fare or surge APIs exist.

The pricing adapter is hardcoded to GHS 1,000 base fee plus GHS 300 per extra kilometre beyond 500 metres:

`delivery/service/DefaultDeliveryPricingAdapter.java`

### Dispatch and real-time courier offers

Status: not implemented.

There is no Redis GEO use, offer wave service, atomic acceptance lock, WebSocket STOMP configuration, or `OrderReadyForDispatchEvent` listener. Redis is present in infrastructure but no application code uses it.

The delivery service publishes `OrderReadyForDispatchEvent`; no listener consumes it.

### Courier geolocation and communication

Status: not implemented.

Only stateless request coordinate distance checks exist. No courier presence heartbeat, Redis GEO tracking, live location WebSocket room, chat, WhatsApp or Telegram integration exists.

### Payment gateways

Status: not implemented.

`payment/` contains only `package-info.java`. No Paystack or Flutterwave client, webhook verification, escrow top-up, settlement, payout or idempotency record exists.

The existing `.env.example` has placeholder gateway secrets, but application configuration does not consume them.

### Administration

Status: not implemented.

`admin/` contains only `package-info.java`. No KYC queue, approval/rejection workflow, surge controls, disputes queue, live operations radar or super-admin bootstrap exists.

The delivery API has two role checks for escrow confirmation and wallet summary, but no admin management implementation supports them.

### Comms

Status: not implemented.

`comms/` contains only `package-info.java`. No order chat, WebSocket config or external notification implementation exists.

## 6. Existing API Endpoints

Authentication:

- `POST /api/v1/auth/register`
- `POST /api/v1/auth/login`
- `POST /api/v1/auth/guest`
- `GET /api/v1/auth/me`

Courier identity:

- `POST /api/v1/runners/kyc`
- `GET /api/v1/runners/kyc/me`

Deliveries:

- `POST /api/v1/deliveries`
- `GET /api/v1/deliveries/track/{trackingCode}` public
- `GET /api/v1/deliveries/my`
- `GET /api/v1/deliveries/runner/active`
- `GET /api/v1/deliveries/{orderId}`
- `POST /api/v1/deliveries/{orderId}/confirm-escrow` ADMIN/SUPER_ADMIN
- `POST /api/v1/deliveries/{orderId}/accept`
- `POST /api/v1/deliveries/{orderId}/arrive-pickup`
- `POST /api/v1/deliveries/{orderId}/pickup`
- `POST /api/v1/deliveries/{orderId}/arrive-dropoff`
- `POST /api/v1/deliveries/{orderId}/complete`
- `POST /api/v1/deliveries/{orderId}/dispute`
- `POST /api/v1/deliveries/{orderId}/cancel`

Wallet:

- `GET /api/v1/wallets/me`
- `GET /api/v1/wallets/me/transactions`
- `GET /api/v1/wallets/system/summary` ADMIN/SUPER_ADMIN

Operations/documentation:

- `GET /api/v1/system/ping`
- `GET /actuator/health`
- `GET /swagger-ui.html`
- `GET /v3/api-docs`

## 7. Database Tables and Migration Status

All five migrations are currently applied and successful in the running Docker PostgreSQL database:

| Migration | Status | Purpose |
|---|---|---|
| V1__baseline_schema.sql | Applied | Universities, landmarks, users, runners, wallet and ledger tables |
| V2__delivery_orders.sql | Applied | Delivery order table and indexes |
| V3__wallet_concurrency_and_system_index.sql | Applied | Wallet version and system wallet uniqueness |
| V4__seed_default_university.sql | Applied | Initial University of Lagos seed |
| V5__ghana_default_campus_and_currency.sql | Applied | Renames pilot campus to TTU and changes defaults to GHS |

Tables present:

- `universities`
- `campus_landmarks`
- `users`
- `runner_profiles`
- `delivery_orders`
- `wallet_accounts`
- `ledger_entries`
- `ledger_postings`
- `flyway_schema_history`

PostgreSQL 16.4 / PostGIS is healthy in Docker. Redis 7 is healthy and responds `PONG`.

## 8. Authentication and Authorization Status

Implemented:

- Stateless Spring Security filter chain.
- Public ping, auth register/login/guest, public tracking, Swagger and health endpoints.
- JWT claims contain user ID, role, campus and phone.
- BCrypt student passwords.
- Protected endpoints require authentication.
- Wallet system summary and escrow confirmation require ADMIN or SUPER_ADMIN.
- Delivery order read/dispute/cancel checks participants or admins.
- Courier-only state operations verify the assigned runner ID.

Weaknesses:

- Guest authentication trusts only a phone number and has no OTP verification.
- JWTs have no issuer/audience/`jti` validation or refresh/revoke mechanism.
- JWT filter silently clears invalid bearer tokens and does not distinguish malformed authentication for public/protected routes consistently.
- No endpoint method/role restrictions ensure a courier role on delivery actions; a STUDENT account can call accept/arrival/pickup actions as long as it has an approved runner profile.
- No runner suspension status is checked in `requireActiveUser`? That method checks user suspension but runner eligibility is separately checked.
- No database-backed admin bootstrap or KYC approval API.
- No login throttling or account lockout.
- Public tracking exposes exact pickup/drop-off coordinates and labels without a time or claim boundary.

## 9. Financial System and Wallet Status

Implemented:

- Money is carried as `long` minor units for ledger and delivery values.
- Commission calculation uses `BigDecimal` and `HALF_UP` in `Money.percentageBps`.
- Double-entry postings validate debit/credit totals.
- Ledger idempotency key is unique.
- Escrow, settlement, refund and payout primitives exist.
- Wallet and order entities have optimistic versions.
- Escrow and wallet settlement are in one Spring transaction.

Bugs or weaknesses:

- `postBalancedEntry` can return an existing entry from a repository but does not verify that a reused idempotency key has the same reference type, reference ID or posting lines.
- Account updates and entry/posting writes are saved in one JPA transaction, but `getOrCreate` account creation can race before the system uniqueness constraints; system accounts are protected by V3 unique partial index.
- No balance constraint for negative courier available wallets is enforced by database, because negative debt is intentionally allowed.
- No real integration test proves concurrent posting or rollback under PostgreSQL.
- Several ledger operations lack the same idempotency pre-check as `settleOrderDelivery`; nevertheless `postBalancedEntry` itself is idempotent by key.
- Withdrawal finalization/reversal do not verify lifecycle state because no payout entity exists.
- `NoOpDeliverySettlementAdapter` is a harmless fallback in normal runtime but can hide missing settlement if the wallet bean is absent.

## 10. Payment Gateway Integration Status

Not implemented. The gateway environment variables in `.env.example` are placeholders and no application code consumes them.

Missing:

- Paystack/Flutterwave checkout creation
- Signed webhook verification
- Replay protection
- Escrow top-up processing
- Gateway clearing ledger integration
- Courier payout processing
- Payment state entities

Escrow confirmation is currently an authorized manual operation rather than a payment-verified operation.

## 11. Existing Test Results

Fresh Maven test run:

```text
Tests run: 17
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

Class counts:

| Test class | Tests | Result |
|---|---:|---|
| `IdentityServiceTest` | 4 | Pass |
| `JwtTokenServiceTest` | 2 | Pass |
| `CommissionCalculatorTest` | 3 | Pass |
| `LedgerServiceTest` | 4 | Pass |
| `DeliveryServiceTest` | 2 | Pass |
| `GeoDistanceTest` | 2 | Pass |

Test locations:

- `src/test/java/com/digiyac/core/identity/`
- `src/test/java/com/digiyac/core/wallet/`
- `src/test/java/com/digiyac/core/delivery/`

Coverage gaps:

- No `@SpringBootTest` integration tests.
- No PostgreSQL/Flyway test profile or Testcontainers.
- No security endpoint tests.
- No Redis tests.
- No WebSocket tests.
- No payment/webhook tests.
- No concurrent dispatch acceptance test.
- No real database ledger concurrency test.
- No repository validation test.

## 12. Build, Docker and Runtime Verification

- Java 21 is available and compatible.
- Maven wrapper starts Maven 3.9.9 successfully via `sh ./mvnw`.
- `./mvnw test` is not executable directly in this checkout because `mvnw` lacks execute permission.
- A direct local Maven startup against host port 5432 failed authentication for the configured `digiyac` database user; this was a host/database credential mismatch, not evidence of a Flyway or application defect.
- Docker Compose stack is running and healthy:
  - `digiyac-postgres`
  - `digiyac-redis`
  - `digiyac-backend`
- Docker backend image is currently healthy and has been running successfully.
- Backend startup log confirms:
  - PostgreSQL 16.4 connection
  - successful validation of five migrations
  - current Flyway schema version 5
  - Hibernate/PostGIS initialization
  - Tomcat on port 8080
- Runtime probes:
  - `/api/v1/system/ping`: 200
  - `/actuator/health`: 200 `UP`
  - `/v3/api-docs`: 200
  - `/api/v1/auth/me` without bearer token: 401
  - unknown public tracking code: 404
- Flyway history confirms all five scripts applied successfully.
- Redis responds `PONG`.

CI:

`.github/workflows/ci.yml` runs `./mvnw -B test` on pushes and pull requests to `main` or `develop` with JDK 21. The wrapper permission issue may cause CI to fail on a local Git checkout if the executable bit was not preserved in Git; it should be addressed before claiming CI is operational.

## 13. Identified Bugs and Technical Debt

1. `mvnw` is not executable in the current filesystem state.
2. The wallet and ledger unit tests do not use a real database.
3. No integration test verifies Flyway migration or JPA schema compatibility.
4. KYC bank values are hashed with unsalted SHA-256. It is suitable for a deterministic uniqueness lookup but may be vulnerable to dictionary attacks for low-entropy account numbers.
5. Public guest checkout is not a verified guest link flow.
6. No KYC approval workflow means courier verification status cannot become approved in normal application operation.
7. No refresh-token or revocation mechanism exists.
8. No dispatch implementation exists despite delivery events.
9. No campus CRUD exists despite hardcoded pricing and a seeded campus.
10. No payment or webhook implementation exists.
11. Public tracking exposes exact GPS coordinates and fee details.
12. `confirmEscrow` is manually authorized instead of being connected to a gateway.
13. `arriveAtDropoff` does not update order status and is effectively only a timestamp method.
14. Pickup-photo validation is not enforced beyond a URL string; no storage or file verification exists.
15. Receiver phone and package details are included in participant responses but public tracking correctly excludes receiver identity.
16. No Redis code exists despite Redis dependencies and infrastructure.
17. No WebSocket STOMP configuration exists despite the WebSocket starter dependency.
18. No `SUPER_ADMIN` bootstrap is implemented.
19. Default JWT secret is a development fallback and would be a critical production risk if deployed unchanged.

## 14. Security Concerns

- Replace or require a strong production JWT secret.
- Add refresh-token rotation, logout, revocation and claim validation.
- Add guest OTP verification and short-lived claim/session semantics.
- Add login, guest and OTP attempt throttling.
- Add courier role and KYC status enforcement independent of approved profile lookup.
- Protect public tracking with a tracking-code claim or expiry policy if exact GPS is retained publicly.
- Prevent public webhook and wallet endpoints from being manipulated before gateway entities and authorization rules exist.
- Avoid exposing banking identifiers; the application currently stores only a hash and does not expose it in current APIs.
- Add HMAC verification and replay protection before implementing payments.
- Test ownership on all delivery and wallet operations.
- Do not expose the default Spring in-memory generated password if classpath user details auto-configuration remains active.

## 15. Recommended Development Priorities

1. Fix Maven wrapper execute permission and verify CI from a clean checkout.
2. Add PostgreSQL integration-test infrastructure and seed the Flyway baseline.
3. Implement missing courier role/approval administration or a secured admin bootstrap.
4. Implement campus and landmark management, because delivery pricing and geofence should not remain hardcoded.
5. Implement Redis/dispatch offer waves and atomic courier acceptance.
6. Implement payment gateway escrow top-up and webhook idempotency.
7. Implement real payout and settlement workflows.
8. Implement WebSocket tracking/chat and notification hooks.
9. Add security integration tests, concurrency tests, and financial rollback tests.
10. Harden production configuration, secret management and public exposure.

## 16. Exact Next Development Milestone

Recommended: **BE-03 Campus Management and Campus-Based Fare Rules**.

Why it is next:

- It is the first missing foundation module in the backlog.
- Universities and landmarks already exist in the database but are not managed through application code.
- Delivery pricing is currently hardcoded and ignores `university_id`, commission settings and fare/surge configuration in `universities`.
- Dispatch and geofencing need validated campuses and landmarks.
- It can be implemented without replacing existing delivery or wallet logic.

Required existing classes and modules:

- `src/main/resources/db/migration/V1__baseline_schema.sql`
- `src/main/resources/db/migration/V4__seed_default_university.sql`
- `src/main/resources/db/migration/V5__ghana_default_campus_and_currency.sql`
- `delivery/service/DefaultDeliveryPricingAdapter.java`
- `delivery/port/DeliveryPricingPort.java`
- `delivery/port/FeeQuote.java`
- `identity/AuthenticatedUser.java`
- `config/SecurityConfig.java`

Recommended task sequence:

1. Create campus entities/repositories for universities and landmarks.
2. Add campus list/read endpoints and admin-only create/update controls.
3. Implement price, commission and surge lookup from the university record.
4. Replace `DefaultDeliveryPricingAdapter` hardcoded values with database-backed quote logic.
5. Add PostGIS landmark validation and campus membership checks.
6. Add unit and PostgreSQL integration tests.

## BE-03 Implementation Status

BE-03 is implemented for campus management and database-backed fare rules.

Added:

- Append-only `V6__campus_boundaries_and_fare_config.sql`
- University, campus landmark and university fare configuration entities and repositories
- Public university, landmark and fare GET endpoints
- Admin-only university, boundary, landmark and fare configuration endpoints
- Database-backed pricing through `CampusDeliveryPricingAdapter`
- Delivery pricing integration through the existing `DeliveryPricingPort`
- Haversine distance calculation, configured surge, minimum fare and commission basis points
- Campus boundary or configured-landmark validation

Fresh verification:

- 21 unit tests pass, 0 failures
- V6 is applied successfully to the live PostgreSQL/PostGIS database
- Docker backend is healthy
- Public university and fare GET endpoints return 200
- Anonymous admin POST returns 401
- Swagger lists the new university, landmark, boundary and fare endpoints

Important limitation:

- TTU currently has no configured campus polygon or landmarks in the database. The system preserves the legacy TTU fare values but rejects delivery pricing until an administrator configures a boundary or matching pickup/drop-off landmarks. This is intentional: it prevents unverified coordinates from being treated as campus geography.

## BE-06 Implementation Status

BE-06 dispatch infrastructure is implemented as a PostgreSQL-authoritative, Redis-assisted dispatch engine.

Implemented:

- Courier GPS location updates with Redis GEO storage and heartbeat TTL.
- Courier availability states: OFFLINE, AVAILABLE, BUSY and PAUSED.
- Approved-KYC and university validation for courier location and dispatch eligibility.
- Redis radius discovery, proximity ranking and university/heartbeat/availability filtering.
- Persistent dispatch attempts, offers and events.
- Configurable initial radius, expansion, maximum radius, wave size and maximum attempts.
- 20-second default pending offer window.
- Transactional pessimistic offer and delivery locking for courier acceptance.
- One accepted offer per delivery and cancellation of other pending offers.
- Rejection, expiration and scheduled retry processing.
- Existing `/api/v1/deliveries/{orderId}/accept` route now requires a pending dispatch offer.
- Application restart recovery through PostgreSQL dispatch history and scheduler scans.

Database:

- Migration `V7__dispatch_engine.sql`
- Tables: `dispatch_attempts`, `dispatch_offers`, `dispatch_events`
- Unique constraints prevent multiple accepted offers and repeated pending offers per courier.

Redis keys:

- `digiyac:couriers:geo` for courier GEO members.
- `digiyac:couriers:heartbeat:<courierId>` with configurable TTL.
- `digiyac:couriers:availability:<courierId>` for availability status.

API endpoints:

- `POST /api/v1/courier/location`
- `GET|PUT /api/v1/courier/availability`
- `GET /api/v1/courier/dispatch/offers`
- `GET /api/v1/courier/dispatch/offers/{offerId}`
- `POST /api/v1/courier/dispatch/offers/{offerId}/accept`
- `POST /api/v1/courier/dispatch/offers/{offerId}/reject`

Verification:

- 24 Maven tests pass, 0 failures.
- V7 applied successfully against live PostgreSQL/PostGIS.
- Docker backend, PostgreSQL and Redis are healthy.
- Flyway validates and applies migrations through version 7.
- Anonymous courier availability access returns HTTP 401.
- Swagger exposes location, availability and dispatch offer endpoints.

Known limitations:

- Redis operations and concurrent acceptance are not covered by Testcontainers in this environment.
- No WebSocket push transport is implemented; clients use REST polling.
- Dispatch retries occur through the scheduled PostgreSQL-backed expiration scan.
- No production courier GPS/heartbeats or existing dispatch records were invented or seeded.
