# Contributing to `digiyac-backend`

- Branch off `develop` (`feat/<module>-<slug>` or `fix/<module>-<slug>`).
- Never push directly to `main` or `develop`.
- All money amounts must use `long` minor currency units (`Money`) and balanced double-entry ledger postings.
- Flyway migrations (`src/main/resources/db/migration/V*__*.sql`) are strictly append-only.
- All timestamps are UTC (`Instant`); all GPS coordinates use `SRID 4326`.
