# ADR 0001: Modular Monolith in Java + Double-Entry Ledger

- **Status:** Accepted
- **Date:** 2026-11-25
- **Decision Makers:** Tech Lead & Engineering Team

## Context
DIGIYAC handles peer-to-peer escrow, Bolt-style cash-commission debt tracking, real-time WebSocket runner pings, and PostGIS spatial matching on university campuses. A small engineering team needs high shipping speed without distributed-transaction bugs or high cloud overhead.

## Decision
1. **Modular Monolith on Java 21+ / Spring Boot 3.4+ with Virtual Threads:**
   - All domain modules (`identity`, `campus`, `geo`, `delivery`, `dispatch`, `comms`, `wallet`, `payment`, `admin`) live in one deployable Spring Boot application with strict package boundaries.
   - Java Virtual Threads handle high-concurrency WebSocket connections and payment gateway I/O cleanly.
2. **PostgreSQL + PostGIS + ACID Double-Entry Ledger:**
   - Order completion (`DELIVERED`) and wallet settlement execute in the **same PostgreSQL ACID transaction**.
   - Every balance change is recorded as immutable `ledger_entries` + `ledger_postings` (`DEBIT`/`CREDIT` summing to zero) in `BIGINT` minor currency units.

## Consequences
- **Positive:** Zero distributed-saga complexity on financial writes, fast local onboarding (`docker compose up` + `./mvnw spring-boot:run`), and easy future extraction of `dispatch` or `geo` if needed.
- **Negative:** Requires discipline (enforced via `CODEOWNERS` and PR reviews) so developers respect module boundaries instead of writing cross-module SQL shortcuts.
