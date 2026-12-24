# ADR-0001: Tapered Metro Pricing & Inter-City On-Route Crowd-Shipping

- **Status:** Accepted
- **Date:** 2026-12-23
- **Context:** DIGIYAC's initial linear pricing (`GH₵5.00` base + `GH₵1.00 / 100m`, i.e., `GH₵10/km`) fits 300m–800m TTU campus walks but becomes uncompetitive off-campus (`5 km = GH₵55`, `15 km = GH₵155`) and unusable for inter-city routes (`Takoradi -> Accra`, ~220 km) where travelers already commuting along the corridor have near-zero marginal transport cost.

## Options Considered
1. **Keep linear per-100m rate everywhere** — rejected; prices out town/city and inter-city senders.
2. **Fixed zone-to-zone flat fares only** — rejected; requires manual matrix maintenance per neighborhood and creates sharp boundary cliffs.
3. **Dual Fulfillment Model (Chosen):**
   - **`ON_DEMAND` (Campus & Metro, `0 – 25 km`):** Piecewise tapered distance curve (`0–1 km`: `base + GH₵0.50/100m`; `1–5 km`: `+GH₵2.50/km`; `5–20 km`: `+GH₵1.50/km`; `>20 km`: `+GH₵1.00/km`), paired with transport-mode filtering (`<=1.5 km` all modes, `1.5–4 km` wheels, `>4 km` scooter/bike only).
   - **`CORRIDOR_TRIP` (Inter-City On-Route Traveler):** Verified couriers post `TravelerTrip` schedules (`origin`, `destination`, `departureAt`, `slots`, `askingFeeMinor`) priced by `ParcelSize` suggested bands (`ENVELOPE` GH₵25 / `SMALL_BOX` GH₵40 / `MEDIUM_BAG` GH₵60, adjustable ±30%), strictly **`ESCROW` only**.

## Decision
Adopt the **Dual Fulfillment Model** in three ordered milestones: (1) tapered metro pricing + transport-mode dispatch filter, (2) `TravelerTrip` inter-city backend (`V7` migration + `ESCROW`-only corridor matching), and (3) traveler trip & inter-city UI.

## Consequences
- Campus walks stay `GH₵5.50–GH₵10.00`, town trips (`5 km`) drop from `GH₵55` -> `GH₵20`, and city trips (`15 km`) drop from `GH₵155` -> `GH₵35`.
- Backend (`CampusPricingAdapter` / `DefaultDeliveryPricingAdapter`) and frontend (`estimateDeliveryFeeMinor`) must remain in 1:1 mathematical parity.
- Inter-city crowd-shipping reuses existing `RunnerProfile` KYC, `ESCROW` double-entry ledger, pickup photo, and 4-digit OTP handoff without inventing parallel settlement logic.
