# Order Service

## Overview

Order Service is a Spring Boot microservice responsible for managing orders and items in the Marketplace application.

It provides REST API endpoints for creating, retrieving, updating, and deleting orders and items. The service stores order and item data in PostgreSQL, communicates with User Service to retrieve user information (cached in Redis), consumes payment events from Kafka, and validates JWTs issued by the Auth Service.

## Technologies

- Java 21
- Spring Boot 3.4.12
- Spring Data JPA
- Spring Web
- Spring Security (OAuth2 Resource Server, JWT)
- Spring Data Redis and Spring Cache
- Spring for Apache Kafka
- PostgreSQL
- Liquibase
- MapStruct
- Lombok
- Spring Boot Actuator
- Spring Cloud Circuit Breaker with Resilience4j
- Maven
- JUnit 5
- Mockito
- Spring Boot Test (`@WebMvcTest`, `@SpringBootTest`) and Spring Security Test
- Testcontainers (PostgreSQL, Redis)
- WireMock

## Features

- Create, retrieve, update, and delete orders.
- Create, retrieve, update, and delete items.
- Retrieve orders by ID, or by user ID (administrators only, paginated).
- Retrieve orders using pagination, sorting (newest first by default) and filtering.
- Filter orders by `startDate`, `endDate` and `status`.
- Restrict order status changes to the allowed transitions.
- Calculate order totals based on item prices and quantities.
- Merge duplicate items in order requests.
- Validate request data.
- Integrate with User Service to retrieve user information, with a Redis cache and a circuit breaker.
- Validate JWTs issued by the Auth Service (OAuth2 resource server) and enforce role-based access.
- Update the order status from payment events received from Kafka.
- Handle missing resources and unavailable services (orders are still returned without the user profile).
- Manage database schema changes with Liquibase.
- Support local and Docker environments.

## Project Structure

The repository root is the Maven project:

```text
.
├── src/
│   ├── main/
│   │   ├── java/com/innowise/orderservice/
│   │   │   ├── client/          # User Service and Auth Service clients
│   │   │   ├── config/          # security, cache, REST client, JPA auditing
│   │   │   ├── controller/
│   │   │   ├── dto/
│   │   │   ├── entity/
│   │   │   ├── event/           # Kafka payment events
│   │   │   ├── exception/
│   │   │   ├── mapper/
│   │   │   ├── repository/
│   │   │   ├── security/        # the caller taken from the JWT
│   │   │   ├── service/
│   │   │   └── specification/
│   │   └── resources/
│   │       ├── db/changelog/
│   │       ├── application.yaml
│   │       ├── application-local.yaml
│   │       └── application-docker.yaml
│   └── test/
│       └── java/com/innowise/orderservice/
│           └── integration/     # Testcontainers + WireMock tests
├── Dockerfile
├── pom.xml
└── README.md
```

## Database

The service uses PostgreSQL as its primary database.

Liquibase manages database schema migrations.

Hibernate uses the `validate` strategy to verify that the database schema matches the JPA entity mappings.

Default local database connection:

```text
jdbc:postgresql://localhost:5434/orderdb
```

Docker database connection:

```text
jdbc:postgresql://order-postgres:5432/orderdb
```

## Configuration

The application supports two Spring profiles:

| Profile | Description |
|---|---|
| `local` | Runs the application locally |
| `docker` | Runs the application inside Docker |

The default profile is `local`.

### Application Ports

| Environment | Port |
|---|---:|
| Local | 8083 |
| Docker | 8083 |

The port is set by `server.port` in `application.yaml` and exposed by the `Dockerfile`.
Port 8080 is reserved for the API Gateway.

### Environment Variables

| Variable | Description |
|---|---|
| `DB_URL` | PostgreSQL JDBC URL |
| `DB_USERNAME` | Database username |
| `DB_PASSWORD` | Database password |
| `USER_SERVICE_URL` | User Service base URL (default `http://localhost:8081`, `http://user-service:8081` in docker) |
| `AUTH_SERVICE_URL` | Auth Service base URL used to obtain the service account token (default `http://localhost:8082`) |
| `AUTH_SERVICE_JWK_SET_URI` | Auth Service JWKS endpoint used to verify JWT signatures (required) |
| `SERVICE_ACCOUNT_USERNAME` | Service account username (required) |
| `SERVICE_ACCOUNT_PASSWORD` | Service account password (required) |
| `REDIS_HOST` | Redis host (`localhost` for the local profile, `redis` for docker) |
| `REDIS_PORT` | Redis port (default `6379`) |
| `REDIS_PASSWORD` | Redis password (empty by default) |
| `USER_CACHE_TTL` | Lifetime of cached User Service responses (default `10m`) |

Kafka connection settings are defined in `application-local.yaml` and `application-docker.yaml`.

The circuit breaker around User Service is configured under `resilience4j.circuitbreaker` and
`resilience4j.timelimiter` (instance `userService`) in `application.yaml`, so its thresholds and timeout
can be overridden per profile.

The shared `.env` file is maintained in the `marketplace-infra` repository.

For Order Service, the database credentials in the shared `.env` use:

- `ORDER_DB_USERNAME`
- `ORDER_DB_PASSWORD`

When running locally, these values must be mapped to `DB_USERNAME` and `DB_PASSWORD`.

Do not commit real credentials or `.env` files to the repository.

## REST API

Base paths:

- `/api/orders`
- `/api/items`

### Orders

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/orders` | Create an order |
| GET | `/api/orders/{id}` | Retrieve an order by ID |
| GET | `/api/orders/user/{userId}` | Retrieve paginated orders of a user (administrators only) |
| GET | `/api/orders` | Retrieve paginated orders with optional filters |
| PUT | `/api/orders/{id}` | Change the status of an order |
| DELETE | `/api/orders/{id}` | Delete an order |

`GET /api/orders` supports optional filters:

- `startDate` — start of the creation date range (ISO-8601 date-time, e.g. `2026-01-01T00:00:00Z`).
- `endDate` — end of the creation date range.
- `status` — one or more order statuses.

Both listing endpoints (`/api/orders` and `/api/orders/user/{userId}`) are paginated and accept:

- `page` — page number (starts at 0).
- `size` — page size (at most 100).
- `sort` — sorting criteria; the default is `createdAt,desc` then `id,desc`, i.e. the newest orders first.

Example:

```http
GET /api/orders?status=CREATED&status=PAID&startDate=2026-01-01T00:00:00Z&page=0&size=10
GET /api/orders/user/10?page=0&size=20&sort=totalPrice,asc
```

### Items

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/items` | Create an item |
| GET | `/api/items` | Retrieve paginated items |
| PUT | `/api/items/{id}` | Update an item |
| DELETE | `/api/items/{id}` | Delete an item |

Pagination parameters:

```http
GET /api/items?page=0&size=10&sort=name,asc
```

## Security

Order Service is an OAuth2 resource server. Every endpoint except `/actuator/health` requires
`Authorization: Bearer <JWT>` issued by the Auth Service; the signature is verified with the keys
from `AUTH_SERVICE_JWK_SET_URI`. A missing or invalid token results in `401`, insufficient rights in `403`.

The token must contain:

- `role` — `ADMIN` or `USER` (mapped to `ROLE_ADMIN` / `ROLE_USER`);
- `userId` — the numeric id of the user (used to decide who owns an order).

| Endpoint | USER | ADMIN |
|---|---|---|
| `POST /api/items`, `PUT /api/items/{id}`, `DELETE /api/items/{id}` | — | yes |
| `GET /api/items` | yes | yes |
| `POST /api/orders` | yes | yes |
| `GET /api/orders` | own orders only | all orders |
| `GET`, `DELETE /api/orders/{id}` | own orders only | any order |
| `PUT /api/orders/{id}` (change status) | — | any order |
| `GET /api/orders/user/{userId}` | — | yes |

## Order Statuses

A status can only be changed along these transitions; anything else is rejected with `409 Conflict`:

```
CREATED --> PAID | PAYMENT_FAILED
PAYMENT_FAILED --> PAID
PAID --> SHIPPED
SHIPPED (final)
```

Only an administrator can change a status through `PUT /api/orders/{id}`; a regular user gets `403`.
`PAID` and `PAYMENT_FAILED` are normally set by payment events from Kafka. The transition table lives in
`OrderStatus`, the list of statuses a regular user may set in `OrderService.USER_SETTABLE_STATUSES` (empty for now).

## User Service Integration

Order Service communicates with User Service to retrieve user information when creating orders and preparing order responses.

The service uses a dedicated client and service account credentials for inter-service communication.

Resilience4j Circuit Breaker is used to improve resilience when communicating with external services.

User profiles are cached in Redis (JSON, key = user id, TTL from `USER_CACHE_TTL`). Only successful
lookups are cached: "user not found" and circuit-breaker fallbacks are not. If Redis is unavailable,
the error is logged and User Service is called directly. When User Service itself is unavailable,
orders are still returned with `user = null` and `userInfoAvailable = false`.

## Running Locally

Requirements:

- Java 21
- Maven 3.9+
- PostgreSQL
- Redis
- Kafka
- Auth Service and User Service (for the JWKS endpoint and the user profiles)

1. Start PostgreSQL, Redis and Kafka using the shared infrastructure configuration in `marketplace-infra`.
2. Load the environment variables from the shared `.env` file and set the variables listed above
   (at least `AUTH_SERVICE_JWK_SET_URI`, `SERVICE_ACCOUNT_USERNAME` and `SERVICE_ACCOUNT_PASSWORD`).
3. Map the Order Service database credentials to the expected variable names:

```bash
export DB_USERNAME="$ORDER_DB_USERNAME"
export DB_PASSWORD="$ORDER_DB_PASSWORD"
export DB_URL="jdbc:postgresql://localhost:5434/orderdb"
```

4. Run the application from the project root (the directory with `pom.xml`):

```bash
./mvnw spring-boot:run
```

On Windows:

```bash
mvnw.cmd spring-boot:run
```

The application uses the `local` profile by default and listens on port `8083`.

After startup, the health endpoint is available at:

```text
http://localhost:8083/actuator/health
```

## Running with Docker

Build the Docker image:

```bash
docker build -t order-service .
```

The shared Docker Compose configuration is maintained in the `marketplace-infra` repository.

Run the Marketplace environment using the Docker Compose configuration from that repository. The Docker profile (`SPRING_PROFILES_ACTIVE=docker`) must be activated for the Order Service container. The container listens on port `8083`; the Compose file also has to provide `AUTH_SERVICE_JWK_SET_URI`, the service account credentials and the Redis settings.

## Testing

Run all tests:

```bash
./mvnw clean test
```

On Windows:

```bash
mvnw.cmd clean test
```

Integration tests (`*IntegrationTest`) start the whole application against PostgreSQL and Redis in
Docker containers (Testcontainers) and a WireMock server standing in for User Service and Auth Service.
They cover a cache miss, a cache hit, and User Service failures with the real Resilience4j circuit
breaker. **Docker must be running** to execute them (as for the repository tests).

The project uses:

- JUnit 5 for testing.
- Mockito for mocking dependencies.
- Spring Boot Test and Spring Security Test for controller (`@WebMvcTest`) and application-level (`@SpringBootTest`) tests.
- Testcontainers for PostgreSQL and Redis integration tests.
- WireMock for the User Service and Auth Service stubs.

## Monitoring

Spring Boot Actuator is included for application monitoring and health checks. `/actuator/health` is the only endpoint that does not require a token. The health status includes Redis, so it reports `DOWN` while Redis is unreachable even though orders are still served without the cache.

## License

This project was developed as part of the Innowise training program.