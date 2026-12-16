# Spec: Live Ping & Reliable Courier Matching Fix

## 1. Goal & Non-Goals
- **Goal:** Guarantee that every `SEARCHING_RUNNER` delivery order reliably pings eligible online couriers (even if the courier comes online *after* order creation or after a 20s offer wave expires), displays full pickup/dropoff/package details with a live countdown on the Courier Hub, restores courier online state on reload, and auto-updates the Student Dashboard when matched.
- **Non-Goals:** No Flyway migrations, no `SecurityConfig.java` edits, no wallet/ledger mutations.

## 2. Module Boundaries & Contracts
- **`delivery` -> `dispatch`:**
  - Enrich `OrderReadyForDispatchEvent` with `requesterId`, `trackingCode`, `pickupLabel`, `dropoffLabel`, `packageDescription`.
  - Expose read-only `OpenDispatchOrderView` and `DeliveryDispatchPort` (`findSearchingOrdersByUniversity(UUID)` and `findAllSearchingOrders()`) implemented by `DeliveryService` so `dispatch` never imports `DeliveryOrderEntity` or `DeliveryOrderRepository`.
  - Publish `OrderCancelledEvent(UUID orderId)` on `DeliveryService.cancelOrder(...)` so `dispatch` immediately clears active offers for cancelled orders.
- **`dispatch`:**
  - Filter out `requesterId` (never ping the sender themselves).
  - On `goOnline(...)` and `heartbeat(...)`, immediately dispatch any `SEARCHING_RUNNER` orders for that university.
  - `@EnableScheduling` + `@Scheduled(fixedDelay = 10_000)` wave sweep re-dispatches expired waves for any `SEARCHING_RUNNER` orders.
  - Add `GET /api/v1/dispatch/presence/me?universityId=...` so `CourierHubPage` restores live online status after refresh.
- **`digiyac-frontend`:**
  - `CourierHubPage`: restore online state via `api.dispatch.myPresence(...)`, clamp off-campus (>3km from TTU) browser GPS to TTU Main Campus pin with notice, poll offers every 2.5s, show rich ping cards (`trackingCode`, `pickupLabel -> dropoffLabel`, `packageDescription`, fee, distance, live seconds remaining).
  - `StudentDashboardPage`: silent 4s auto-poll while any order is in an active status (`AWAITING_PAYMENT`, `SEARCHING_RUNNER`, `ASSIGNED`, `ARRIVED_PICKUP`, `IN_TRANSIT`).
