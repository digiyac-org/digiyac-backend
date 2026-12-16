# DIGIYAC Backend (`digiyac-backend`)

The core Java service powering **DIGIYAC** — a peer-to-peer campus package delivery and student courier dispatch platform built for university ecosystems.

Whether a student is sending keys, lecture notes, food, or a parcel to a friend in another hostel or faculty, DIGIYAC provides **verified campus couriers**, **geofenced last-mile fulfillment**, **delivery-fee escrow protection**, and **automated commission accounting** in a single ACID-compliant backend.

---

## Key Capabilities

- **4-Tier Identity & Vetted Courier Onboarding:**
  - Zero-friction recipient/sender guest links (`LIGHT` tier) with seamless upgrade to full student accounts (`STANDARD`).
  - Multi-factor campus courier KYC (`PENDING_APPROVAL` → `APPROVED`) with ban-proof uniqueness on `(university_id, matric_number)` and hashed bank payout identifiers.
- **Dual-Mode Delivery Fee Settlement Engine:**
  - **Escrow Protected (`ESCROW`):** The prepaid delivery fee is held in `SYSTEM_ESCROW_LIABILITY` until the recipient provides their 4-digit OTP, then atomically split between the courier (`deliveryFee - commission`) and platform revenue (`commission`).
  - **Pay-on-Delivery (`PAY_ON_DELIVERY`):** Couriers collect the delivery fee directly at drop-off; the double-entry ledger immediately debits the platform commission from the courier's in-app wallet, with automatic prepaid offset and configurable commission credit limits.
  - All monetary values are stored in integer minor currency units (`BIGINT`) and calculated using exact basis-point arithmetic (`BigDecimal` + `RoundingMode.HALF_UP`).
- **Geofenced Campus Fulfillment:**
  - PostGIS (`GEOGRAPHY(Point, 4326)`) spatial indexing for campus landmarks, 50-meter arrival geofence verification, mandatory pickup photo proof, and brute-force-protected 4-digit delivery OTPs.
- **Real-Time Dispatch & Operations:**
  - Timed dispatch offer waves over WebSockets (STOMP) backed by Redis atomic locks and JPA `@Version` optimistic concurrency control.

---

## Technology Stack

| Layer | Technology |
| :--- | :--- |
| **Language & Runtime** | Java 21 LTS (Virtual Threads enabled) |
| **Framework** | Spring Boot 3.4.5 (Web, Security, Validation, Data JPA, WebSocket, Actuator) |
| **Database & Spatial** | PostgreSQL 16 + PostGIS 3.4 + Hibernate Spatial + Flyway Migrations |
| **Cache & Presence** | Redis 7 |
| **API Documentation** | Springdoc OpenAPI 3 (`/swagger-ui.html`, `/v3/api-docs`) |

---

## Modular Architecture (`com.digiyac.core`)

```text
src/main/java/com/digiyac/core/
├── common/      # ApiResponse, Money (minor units), DomainException, GlobalExceptionHandler
├── config/      # Stateless Spring Security & OpenAPI configuration
├── identity/    # 4-tier auth, HS256 JWT filter, Courier KYC, IdentityFacade
├── campus/      # Universities, PostGIS zone polygons, landmarks, surge & fare rules
├── geo/         # Redis GEO courier tracking, PostGIS radius queries, arrival geofence
├── delivery/    # Order state machine, OTP verification, DeliveryPricingPort & SettlementPort
├── dispatch/    # Real-time timed dispatch waves & atomic order acceptance locks
├── comms/       # Order-scoped WebSocket chat & WhatsApp/Telegram notification hooks
├── wallet/      # Double-entry ledger, Escrow & Pay-on-Delivery commission settlement
├── payment/     # Paystack & Flutterwave gateway adapters, HMAC webhooks, bank payouts
└── admin/       # Operations radar API, KYC approval queue, surge toggles, dispute desk
```

---

## Local Development Quickstart

### Prerequisites
- JDK 21 LTS
- Docker & Docker Compose
- *(No global Maven installation required — use the committed Maven Wrapper)*

### 1. Run Full Stack with Docker (Recommended)
```bash
cp .env.example .env
docker compose -f infra/docker-compose.yml up -d --build
```
This starts PostgreSQL 16 + PostGIS (`5433` on your machine, `5432` in Docker), Redis 7 (`6379`), and `digiyac-backend` (`8080`). The host port is configurable with `POSTGRES_HOST_PORT` in `.env`.

### 2. Or Run Infrastructure Only + Local API
Start only PostgreSQL and Redis in Docker:
```bash
docker compose -f infra/docker-compose.yml up -d postgres redis
```

**Windows (PowerShell):**
```powershell
.\mvnw.cmd test
$env:POSTGRES_PORT = "5433"
.\mvnw.cmd spring-boot:run
```

**macOS / Linux:**
```bash
./mvnw test
POSTGRES_PORT=5433 ./mvnw spring-boot:run
```

### 3. Verify Endpoints
- **Health Check:** `GET http://localhost:8080/api/v1/system/ping`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI Spec:** `http://localhost:8080/v3/api-docs`

---

## Core API Overview

- **Courier Location:** `POST /api/v1/courier/location`
- **Courier Availability:** `GET|PUT /api/v1/courier/availability`
- **Dispatch Offers:** `GET /api/v1/courier/dispatch/offers`, `GET /api/v1/courier/dispatch/offers/{offerId}`, `POST .../{offerId}/accept`, `POST .../{offerId}/reject`

- **Campus Management:** `GET /api/v1/universities`, `GET /api/v1/universities/{universityId}`, `GET /api/v1/universities/{universityId}/landmarks`, `GET /api/v1/universities/{universityId}/fare-config`
- **Administrative Campus Operations:** `POST /api/v1/admin/universities`, `PUT /api/v1/admin/universities/{universityId}`, `PATCH /api/v1/admin/universities/{universityId}/status`, `PUT /api/v1/admin/universities/{universityId}/boundary`
- **Landmark Operations:** `POST /api/v1/admin/universities/{universityId}/landmarks`, `PUT /api/v1/admin/landmarks/{landmarkId}`, `PATCH /api/v1/admin/landmarks/{landmarkId}/status`
- **Fare Configuration:** `POST|PUT /api/v1/admin/universities/{universityId}/fare-config`

- **Authentication & Identity:** `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `POST /api/v1/auth/guest`, `GET /api/v1/auth/me`
- **Courier KYC:** `POST /api/v1/runners/kyc`, `GET /api/v1/runners/kyc/me`
- **Deliveries & Tracking:** `POST /api/v1/deliveries`, `GET /api/v1/deliveries/track/{trackingCode}`, `POST /api/v1/deliveries/{orderId}/accept`, `POST /api/v1/deliveries/{orderId}/arrive-pickup`, `POST /api/v1/deliveries/{orderId}/pickup`, `POST /api/v1/deliveries/{orderId}/arrive-dropoff`, `POST /api/v1/deliveries/{orderId}/complete`

---

## Engineering Standards & Workflow

- **Branching:** `main` (production) and `develop` (integration). Branch off `develop` using `feat/<module>-<slug>` or `fix/<module>-<slug>`.
- **Database Migrations:** Flyway scripts in `src/main/resources/db/migration/` are strictly append-only.
- **Financial Invariant:** Never use `double` or `float` for monetary amounts; all ledger entries must balance (`SUM(debits) == SUM(credits)`).
- **CI:** Every Pull Request to `main` or `develop` runs `./mvnw -B test` via GitHub Actions.
- **Detailed Docs:** See [CONTRIBUTING.md](CONTRIBUTING.md), [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), and [docs/adr/0001-modular-monolith-and-double-entry-ledger.md](docs/adr/0001-modular-monolith-and-double-entry-ledger.md).
