# Wayfinder Map: Beyond-Campus Metro & Inter-City Crowd-Shipping

- **Linked ADR:** [ADR-0001](file:///c:/Users/lovey/Desktop/code/DIGIYAC/digiyac-backend/docs/adr/0001-tapered-pricing-and-corridor-crowdshipping.md)
- **Date:** 2026-12-23

## Settled Decisions
1. **Dual Fulfillment Modes:** `ON_DEMAND` (campus + metro up to ~25 km) vs. `CORRIDOR_TRIP` (inter-city on-route travelers, e.g., Takoradi <-> Cape Coast <-> Accra).
2. **Tapered Metro Pricing (`ON_DEMAND`):** `0–1 km` (`base + GH₵0.50/100m`), `1–5 km` (`+GH₵2.50/km`), `5–20 km` (`+GH₵1.50/km`), `>20 km` (`+GH₵1.00/km`), × `surgeMultiplier`.
3. **Transport-Mode Matching (`ON_DEMAND`):** `<= 1.5 km` all modes (`FOOT`/`BICYCLE`/`SCOOTER`/`BIKE`), `1.5–4 km` wheels (`BICYCLE`/`SCOOTER`/`BIKE`), `> 4 km` motorized (`SCOOTER`/`BIKE`).
4. **Inter-City Pricing (`CORRIDOR_TRIP`):** Suggested `ParcelSize` corridor bands (`ENVELOPE` GH₵25 / `SMALL_BOX` GH₵40 / `MEDIUM_BAG` GH₵60) adjustable ±30% by the traveler; strictly `ESCROW` only (no `PAY_ON_DELIVERY`).

## Remaining Fog (Resolve in Milestone 2 Spec)
- Cancellation / no-show refund window for `TravelerTrip` (e.g., traveler misses bus or sender is late at VIP station).
- Declared-value ceiling & prohibited-items attestation checkbox before pickup photo.
- Whether `TravelerTrip` allows multi-parcel capacity (`availableSlots` decrementing atomically on booking).

## Ordered Milestones
- **Milestone 1 (Executing Now — Two-Way Door):** Implement piecewise tapered distance pricing across backend & frontend + distance-aware `TransportMode` filter and 15 km metro search radius in `DispatchService`.
- **Milestone 2 (Next `/spec-and-slice` — One-Way Door `V7` Migration):** Add `traveler_trips` table, `FulfillmentMode` + `ParcelSize` columns, traveler trip CRUD/search APIs, and `ESCROW`-only corridor booking + handoff.
- **Milestone 3 (Frontend & Launch Polish):** "Travel & Earn" trip posting UI in `CourierHubPage`, inter-city corridor search in `StudentDashboardPage`, and prohibited-items inspection checklist.
