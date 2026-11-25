## Summary
Closes #

## Module Scope
- [ ] `identity` / `campus` / `geo`
- [ ] `delivery` / `dispatch` / `comms`
- [ ] `wallet` / `payment`
- [ ] `admin`
- [ ] `db/migration` or `infra`

## Engineering Checklist
- [ ] All money amounts use `long` minor units or `BigDecimal` (zero `double`/`float`).
- [ ] Flyway migrations are strictly append-only.
- [ ] All timestamps are UTC (`Instant`).
- [ ] `./mvnw test` passes locally.
