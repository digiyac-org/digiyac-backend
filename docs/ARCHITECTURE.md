# DIGIYAC System Architecture

## 1. Core Architectural Style
DIGIYAC runs as a **Java 21+ / Spring Boot 3.4+ Modular Monolith** with **Java Virtual Threads** enabled (`spring.threads.virtual.enabled=true`).
- Single deployable artifact, ACID transactions across `delivery` and `wallet` ledgers, and clean package boundaries inside `com.digiyac.core`.

```text
com.digiyac.core
├── common/      # Money, ApiResponse, GlobalExceptionHandler, SystemController
├── config/      # SecurityConfig, OpenAPI, WebSocket config
├── identity/    # 4-tier Sign-Up, JWT, Upwork-style Runner KYC, Ban Fingerprints
├── campus/      # Universities, PostGIS Polygons, Landmarks, Surge & Fare Rules
├── geo/         # Redis GEO runner tracking, PostGIS radius search, 50m Geofence
├── delivery/    # Order state machine, WhatsApp Quick-Links, Pickup Photo, OTPs
├── dispatch/    # Bolt 20s Ping Waves, Redis atomic accept lock
├── comms/       # In-order WebSocket Chat, WhatsApp/Telegram OTP hooks
├── wallet/      # Double-entry Ledger (Escrow, Bolt Cash Debt, Platform Profit)
├── payment/     # Paystack & Flutterwave Gateways, HMAC Webhooks, Bank Payouts
└── admin/       # Eagle-View Live Map API, KYC Queue, Surge Toggles, Disputes
```

---

## 2. 4-Tier Sign-Up & Anti-Fraud Identity
1. **10-Second Buyer Checkout:** Via seller WhatsApp link (`digiyac.app/d/{code}`), creates a light account tied to phone + OTP/Google claim.
2. **Standard Student Account (< 30s):** Google OAuth2 or Phone/Email + OTP. Seller payouts require Paystack Bank Name-Match.
3. **Vetted Student Runner (Upwork-style):** University + Matric No. + Student ID/Admission Letter + Live Camera Selfie + Bank Name-Match + Guarantor. Approved by Super Admin.
   - **Ban Enforcement:** Unique constraints on `(university_id, matric_number)` and `bank_account_hash` prevent banned runners from re-registering with a new SIM.
4. **Super Admin & Scoped Sub-Admins:** Bootstrapped via environment config + 2FA; zero public admin registration.

---

## 3. Double-Entry Money Engine (Escrow + Bolt Cash-Debt)

### Mode A: Prepaid / Escrow
1. Buyer pays `itemAmount + deliveryFee` via Paystack/Flutterwave → credited to `SYSTEM_ESCROW_LIABILITY`.
2. On 4-digit Delivery OTP confirmation, an atomic ledger entry splits funds:
   - `itemAmount` → Seller `USER_AVAILABLE`
   - `deliveryFee - platformCommission` → Runner `USER_AVAILABLE`
   - `platformCommission` → `SYSTEM_PLATFORM_REVENUE`

### Mode B: Bolt-Style Pay-on-Delivery
1. Buyer pays `deliveryFee` directly to Runner at drop-off (cash or direct transfer).
2. On 4-digit Delivery OTP confirmation:
   - Runner keeps the cash in hand.
   - Runner `USER_AVAILABLE` is debited `-platformCommission`.
   - `SYSTEM_PLATFORM_REVENUE` is credited `+platformCommission`.
3. **Auto-Offset & Debt Ceiling:**
   - Subsequent Escrow deliveries automatically offset any negative runner balance.
   - If `runnerBalance <= -debtLimitMinor`, the dispatch engine blocks cash-collection pings for that runner until they complete prepaid deliveries or top up via Paystack.

---

## 4. Live Campus Maps & Dispatch
- **Frontend Map:** MapLibre GL JS + OpenStreetMap (`$0` map-load cost, rich campus walkways).
- **Spatial DB:** PostgreSQL + PostGIS (`GEOGRAPHY(Point, 4326)`).
- **Live Runner Coordinates:** Stored in Redis Geo (`GEOADD`) with TTL heartbeat and streamed to active order rooms via STOMP WebSockets.
- **Arrival Geofence:** Runner arrival at drop-off requires GPS within `50m` of the drop-off landmark/pin.
