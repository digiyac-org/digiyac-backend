# Spec: Milestone 2 & 3 — Inter-City `TravelerTrip` Crowd-Shipping (End-to-End)

## 1. Goal & Non-Goals
- **Goal:** Enable KYC-verified couriers already traveling between Ghana cities (e.g., Takoradi -> Accra, Cape Coast, Kumasi) to post multi-slot `TravelerTrip` schedules (1–5 slots) priced within ±30% of `ParcelSize` corridor bands, and allow senders to book a slot with **mandatory `ESCROW` protection** and prohibited-items attestation.
- **Non-Goals:** No `PAY_ON_DELIVERY` on inter-city trips; no open price bidding.

## 2. Schema (`V8__traveler_corridor_trips.sql` — One-Way Door Approved)
- New `traveler_trips` table with `@Version` optimistic locking, `total_slots BETWEEN 1 AND 5`, `available_slots`, `max_parcel_size`, `asking_fee_minor`, `status` (`OPEN`, `FULL`, `DEPARTED`, `COMPLETED`, `CANCELLED`).
- Extend `delivery_orders` with nullable `traveler_trip_id`, `fulfillment_mode` (default `'ON_DEMAND'`), and nullable `parcel_size`.

## 3. Domain Invariants
- **ParcelSize ±30% Corridor Bands (`GHS` pesewas):**
  - `ENVELOPE`: suggested `2500` (GH₵25), allowed `1750`–`3250`
  - `SMALL_BOX`: suggested `4000` (GH₵40), allowed `2800`–`5200`
  - `MEDIUM_BAG`: suggested `6000` (GH₵60), allowed `4200`–`7800`
- **Safety & Settlement:**
  - Only approved couriers (`IdentityFacade.verifyEligibleRunner`) can post a `TravelerTrip`.
  - Booking requires `prohibitedItemsConfirmed == true`, `sender != traveler`, `parcelSize.rank <= trip.maxParcelSize.rank`, and `availableSlots > 0` (decremented atomically, flipping `OPEN -> FULL` at 0).
  - Booked corridor orders are strictly `PaymentMode.ESCROW` and `FulfillmentMode.CORRIDOR_TRIP`.

## 4. API & UI Scope
- Backend (`/api/v1/corridor/trips`): public `GET`, authenticated `GET /my`, `POST`, `POST /{tripId}/book`, `POST /{tripId}/cancel`.
- Frontend: `@digiyac/shared` `api.corridor.*`, `CourierHubPage` ("Travel & Earn" trip poster + my trips list), and `StudentDashboardPage` ("Send Inter-City" corridor search + booking with prohibited-items checklist).
