# DIGIYAC System Architecture

## 1. Core Architectural Style
DIGIYAC runs as a **Java 21+ / Spring Boot 3.4+ Modular Monolith** with **Java Virtual Threads** enabled (`spring.threads.virtual.enabled=true`).
- Single deployable artifact, ACID transactions across `delivery` and `wallet` ledgers, and clean package boundaries inside `com.digiyac.core`.

```text
com.digiyac.core
├── common/      # Money, ApiResponse, GlobalExceptionHandler, SystemController
├── config/      # SecurityConfig, OpenAPI, WebSocket config
├── identity/    # 4-tier Sign-Up, JWT, Multi-Factor Courier KYC, Ban Fingerprints
├── campus/      # Universities, PostGIS Polygons, Landmarks, Surge & Fare Rules
├── geo/         # Redis GEO courier tracking, PostGIS radius search, 50m Geofence
├── delivery/    # Order state machine, Shareable Pin Links, Pickup Photo, OTPs
├── dispatch/    # Timed Dispatch Waves (20s window), Redis atomic accept lock
├── comms/       # In-order WebSocket Chat, WhatsApp/Telegram OTP hooks
├── wallet/      # Double-entry Ledger (Escrow, Pay-on-Delivery Commission, Platform Revenue)
├── payment/     # Paystack & Flutterwave Gateways, HMAC Webhooks, Bank Payouts
└── admin/       # Live Operations Radar API, KYC Queue, Surge Toggles, Disputes
```

---

## 2. 4-Tier Sign-Up & Anti-Fraud Identity
1. **10-Second Guest Link:** Via shareable link (`digiyac.app/d/{code}`), creates a light account tied to phone + OTP claim so a friend/recipient can drop their pin or pay a delivery fee quickly.
2. **Standard Student Account (< 30s):** Phone/Email + Password registration to send packages and track deliveries.
3. **Vetted Campus Courier:** University + Matric No. + Student ID/Admission Letter + Live Camera Selfie + Bank Name-Match + Guarantor. Approved by Operations Admin.
   - **Ban Enforcement:** Unique constraints on `(university_id, matric_number)` and `bank_account_hash` prevent suspended couriers from re-registering with a new phone number.
4. **Super Admin & Scoped Sub-Admins:** Bootstrapped via environment configuration + 2FA; zero public admin registration.

---

## 3. Double-Entry Money Engine (Escrow + Pay-on-Delivery Commission Ledger)

### Mode A: Prepaid / Escrow Delivery Fee
1. Sender (or Recipient) pays `deliveryFee` via Paystack/Flutterwave → credited to `SYSTEM_ESCROW_LIABILITY`.
2. On 4-digit Delivery OTP confirmation, an atomic ledger entry splits the delivery fee:
   - `deliveryFee - platformCommission` → Courier `USER_AVAILABLE`
   - `platformCommission` → `SYSTEM_PLATFORM_REVENUE`

### Mode B: Pay-on-Delivery
1. Sender or Recipient pays `deliveryFee` directly to the Courier at drop-off (cash or direct transfer).
2. On 4-digit Delivery OTP confirmation:
   - Courier retains the collected cash in hand.
   - Courier `USER_AVAILABLE` is debited `-platformCommission`.
   - `SYSTEM_PLATFORM_REVENUE` is credited `+platformCommission`.
3. **Auto-Offset & Commission Credit Limit:**
   - Subsequent Escrow deliveries automatically offset any negative courier balance.
   - If `courierBalance <= -debtLimitMinor`, the dispatch engine restricts cash-collection offers for that courier until they complete prepaid deliveries or settle via Paystack.

---

## 4. Live Campus Maps & Dispatch
- **Frontend Map:** MapLibre GL JS + OpenStreetMap (`$0` map-load cost, detailed campus walkways).
- **Spatial DB:** PostgreSQL + PostGIS (`GEOGRAPHY(Point, 4326)`).
- **Live Courier Coordinates:** Stored in Redis Geo (`GEOADD`) with TTL heartbeat and streamed to active order rooms via STOMP WebSockets.
- **Arrival Geofence:** Courier arrival at pickup and drop-off requires GPS within `50m` of the target coordinates.
