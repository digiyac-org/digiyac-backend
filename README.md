# DIGIYAC Backend (`digiyac-backend`)

Core Java 21+ / Spring Boot 3.4+ Modular Monolith, Double-Entry Escrow & Cash-Debt Ledger, Paystack/Flutterwave Webhooks, and PostGIS/Redis Infrastructure.

## Run Locally
```bash
cp .env.example .env
docker compose -f infra/docker-compose.yml up -d
./mvnw test            # Windows: .\mvnw.cmd test
./mvnw spring-boot:run # Windows: .\mvnw.cmd spring-boot:run
```

- Health Check: `GET http://localhost:8080/api/v1/system/ping`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON (for `digiyac-frontend`): `http://localhost:8080/v3/api-docs`
