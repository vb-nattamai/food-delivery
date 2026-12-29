# 🍕 Food Delivery Platform

A **polyglot microservices** platform for food delivery, built with 5 independent services across different technology stacks.

## Architecture

```
                          ┌─────────────────┐
                          │   API Gateway   │
                          │ Kotlin + Spring │
                          │  Cloud Gateway  │
                          └────────┬────────┘
                                   │ JWT Auth
           ┌───────────────────────┼───────────────────────┐
           │                       │                       │
  ┌────────▼────────┐   ┌──────────▼──────┐   ┌──────────▼──────┐
  │  Order Service  │   │Inventory Service│   │  Driver Service │
  │ Java 21 +       │   │ Python 3.11 +   │   │  Go 1.21 +      │
  │ Spring Boot     │   │ FastAPI         │   │  MongoDB        │
  └────────┬────────┘   └─────────────────┘   └─────────────────┘
           │ RabbitMQ events
  ┌────────▼────────┐
  │Notification Svc │
  │ Node.js + TS    │
  │ Twilio/SendGrid │
  └─────────────────┘
```

## Services

| Service | Language | Framework | Database | Port |
|---------|----------|-----------|----------|------|
| **API Gateway** | Kotlin | Spring Cloud Gateway | — | 8080 |
| **Order Service** | Java 21 | Spring Boot 3 | PostgreSQL | 8081 |
| **Inventory Service** | Python 3.11 | FastAPI | PostgreSQL + Redis | 8082 |
| **Driver Service** | Go 1.21 | net/http | MongoDB | 8083 |
| **Notification Service** | Node.js 20 | TypeScript | — | 8084 |

## Infrastructure

- **PostgreSQL** — orders, inventory
- **Redis** — distributed locks, caching
- **MongoDB** — driver locations & profiles
- **RabbitMQ** — async event bus for order lifecycle events

## Getting Started

### Prerequisites

- Docker & Docker Compose
- Copy `.env.example` to `.env` and fill in secrets

```bash
cp .env.example .env
docker-compose up --build
```

### API

See [`openapi.yaml`](openapi.yaml) for the full REST API specification.

- Gateway: http://localhost:8080
- Order Service: http://localhost:8081
- Inventory Service: http://localhost:8082
- Driver Service: http://localhost:8083
- Notification Service: http://localhost:8084
- RabbitMQ Management: http://localhost:15672

## Data, Backup and Restore

Orders, restaurants and menus are kept in PostgreSQL 16, in the Docker volume `postgres_data` (Docker Compose prefixes the volume name with the project name). `docker-compose down` keeps the volume; `docker-compose down -v` deletes it.

The order service creates its tables with Flyway migrations (`order-service/src/main/resources/db/migration`); the inventory service creates its own tables at startup.

Back up the database while the `postgres` service is running. The credentials come from the container's environment:

```bash
docker-compose exec -T postgres sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists' > backup.sql
```

Restore it with the services that use the database stopped. This replaces the dumped tables and their data:

```bash
docker-compose stop order-service inventory-service
docker-compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 --single-transaction -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < backup.sql
docker-compose start order-service inventory-service
```

## Order Lifecycle

```
PENDING → ACCEPTED → PREPARING → READY_FOR_PICKUP → IN_TRANSIT → DELIVERED
                                                                ↓
                                                           CANCELLED / REFUNDED
```

## CI/CD

GitHub Actions CI runs for all 5 services on every push and pull request. See [`.github/workflows/ci.yml`](.github/workflows/ci.yml).
