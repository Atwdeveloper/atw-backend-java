# ATW Backend

Backend service for ATW, built with **Spring Boot 4.1** on **Java 25**, using **PostgreSQL**
(schema managed by **Flyway**) and **Redis**.

> **Current status:** the ATW admin API, a modular monolith with these modules: identity (admin login, RBAC,
> staff), masterdata, company, worker, KYC, face authentication, vacancy, attendance, payroll and uniform, plus
> internal document storage and notifications. The payroll redesign Phase 1 is built up to step 1h-3
> (23 Dec 2026).
> **Frontend developers: start at [`FRONTEND_HANDOVER.md`](FRONTEND_HANDOVER.md).**
> **Deploying to Azure? See [`HANDOVER.md`](HANDOVER.md).**

## Tech stack

| Area | Choice |
|---|---|
| Language / runtime | Java 25 |
| Framework | Spring Boot 4.1.1 (Web MVC, Data JPA, Security, Validation, Actuator) |
| Database | PostgreSQL (Flyway migrations, Hibernate `validate`) |
| Cache | Redis |
| Build | Maven (via the `./mvnw` wrapper) |
| Container | Multi-stage `Dockerfile` (Temurin 25) |

## Run locally

**Prerequisites:** JDK 25, a PostgreSQL database, and a Redis server. Connection settings come from
environment variables (defaults target `localhost`):

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/atw` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `atw` / `atw` | DB credentials |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis |
| `REDIS_PASSWORD` / `REDIS_SSL` | *(empty)* / `false` | Redis auth/TLS (required on Azure) |
| `SERVER_PORT` | `8080` | HTTP port |

```bash
./mvnw spring-boot:run
```

Flyway applies migrations from `src/main/resources/db/migration` on startup.

## Health and API docs

| Method | Path | Description |
|---|---|---|
| GET | `/actuator/health` | Health (open; shows db/redis detail when authenticated) |
| GET | `/swagger-ui.html` | Swagger UI, the interactive API docs (open; redirects to `/swagger-ui/index.html`) |
| GET | `/v3/api-docs` | The OpenAPI JSON (open) |

Every API path starts with `/api/v1`. Admin endpoints live under `/api/v1/admin/...` and need a bearer token
from the two-step admin login (`POST /api/v1/admin/auth/login`, then `POST /api/v1/admin/auth/verify-otp`).

```bash
curl http://localhost:8080/actuator/health
```

## For frontend developers

- Start at [`FRONTEND_HANDOVER.md`](FRONTEND_HANDOVER.md): environments, conventions, what changed, and a map
  of every frontend document.
- Azure dev: `https://ca-atw-be-dev-si-01.mangocliff-a44a4caf.southindia.azurecontainerapps.io` (Swagger UI at
  `/swagger-ui/index.html`).
- Postman: import every file in [`postman/`](postman/): the collections plus the Local and Azure dev
  environments.
- Clickable mockups: [`docs/payroll-redesign-mockup.html`](docs/payroll-redesign-mockup.html) (Payroll Setup)
  and [`docs/payroll-operations-mockup.html`](docs/payroll-operations-mockup.html) (attendance and payroll
  operations).

## Build a container image

```bash
docker build -t atw-backend .
```

See [`HANDOVER.md`](HANDOVER.md) for the full Azure deployment guide.
