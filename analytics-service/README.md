# Analytics Service

Records every request that goes through the gateway and shows usage reports:
how many requests each route got, how many failed or were rate limited, and
how long they took.

## Overview

**What problem does it solve?**
Companies want to know how their APIs are being used and whether something is
going wrong. This service collects a record of every request from the gateway
and turns it into simple reports.

**Why is it a separate service?**
Saving and counting traffic shouldn't slow down the gateway. The gateway just
sends a short message for each request and moves on; this service does the
saving and reporting.

**Key features**
- Saves every request that matched a route
- Summary per company and per route
- List of the most recent requests
- Each company admin only sees their own company's data

## Features

- Listens for traffic records from the gateway on Kafka and saves them in MongoDB
- A record received twice is only saved once
- **Summary:** total requests, successful requests, client errors (4xx), server errors (5xx), rate-limited requests and average response time, for the whole company and for each route
- **Recent requests:** the last 50 requests with method, path, status and time taken
- Choose the time window for the summary (last 24 hours by default)
- Uses the same login as api-management-service:
  - **Company admin:** sees only their own company
  - **Platform admin:** sees all companies, or one company

## Tech Stack

- Java 21, Spring Boot 4.1
- Spring Web, Spring Security, Spring Data MongoDB
- MongoDB (stores traffic records)
- Kafka (receives traffic records from the gateway)

## Architecture

```
smart-gateway-service ──► Kafka ──► analytics-service ──► MongoDB
  (one record per request)               │
                                         ▼
                           Admins: GET /api/analytics/...
```

1. After each request that matched a route, the gateway sends a traffic record
   on the Kafka topic `gatekeeper.gateway-traffic`. Requests that matched no
   route (`404`) are not recorded.
2. This service saves each record in the `traffic_records` collection in MongoDB.
3. When an admin asks for a report, the service reads the matching records and
   counts them.

A traffic record looks like this:

```json
{
  "eventId": "2f6a1c3e-0b7d-4f7e-9b1a-6c2d8e4f5a10",
  "correlationId": "corr-1",
  "organizationId": 4,
  "routeId": "orders",
  "method": "GET",
  "path": "/acme/orders/42",
  "statusCode": 200,
  "durationMs": 12,
  "occurredAt": "2026-12-04T02:24:10.512"
}
```

## Prerequisites

- Java 21
- MongoDB and Kafka (start them with `docker compose up -d` from the repository root)
- [api-management-service](../api-management-service/README.md) to log in, and
  [smart-gateway-service](../smart-gateway-service/README.md) to produce traffic

## Getting Started

### 1. Clone the repository

```bash
git clone https://github.com/GarvitManralDev/Smart-Api-Gateway-SpringBoot.git
cd Smart-Api-Gateway-SpringBoot/analytics-service
```

### 2. Configure environment variables

Nothing is required for a local setup. If you change the login token secret in
api-management-service, set the same `GATEKEEPER_JWT_SECRET` here. See
[Configuration](#configuration).

### 3. Run the application

```bash
docker compose up -d      # from the repository root
./mvnw spring-boot:run
```

The service runs on `http://localhost:8082`. The first time it starts, it also
reads traffic records that were sent before it was running.

## API Documentation

Log in with `POST /api/auth/login` on api-management-service, then send the
token as `Authorization: Bearer <token>`.

| API | Purpose |
|---|---|
| `GET /health` | Check that the service is running (no login needed) |
| `GET /api/analytics/summary?hours=24` | Summary for the last `hours` hours (default 24) |
| `GET /api/analytics/requests` | The 50 most recent requests |

**Who sees what**

- **Company admin:** always their own company.
- **Platform admin:** all companies, or one with `?organizationId=<id>`.
- Any other login (for example the gateway's) gets `403`.

**Example summary**

```json
{
  "hours": 24,
  "total": {
    "organizationId": 4,
    "routeId": null,
    "totalRequests": 6,
    "successCount": 3,
    "clientErrorCount": 2,
    "serverErrorCount": 1,
    "rateLimitedCount": 1,
    "averageDurationMs": 197
  },
  "routes": [
    {
      "organizationId": 4,
      "routeId": "orders",
      "totalRequests": 6,
      "successCount": 3,
      "clientErrorCount": 2,
      "serverErrorCount": 1,
      "rateLimitedCount": 1,
      "averageDurationMs": 197
    }
  ]
}
```

| Field | Counts requests with status |
|---|---|
| `successCount` | below 400 |
| `clientErrorCount` | 400 to 499 (includes rate limited) |
| `serverErrorCount` | 500 and above (includes backend timeouts and unreachable backends) |
| `rateLimitedCount` | 429 |

## Project Structure

```
src/main/java/in/garvit/gatekeeper/analytics/
├── controller/    REST endpoints (summary, recent requests, health)
├── service/       counts records and builds the summary
├── event/         listens for traffic records on Kafka and saves them
├── entity/        the traffic record stored in MongoDB
├── repository/    MongoDB queries
├── dto/           API responses
└── config/        security: checks login tokens from api-management-service
```

## Configuration

Settings are in `src/main/resources/application.properties`.

| Setting | Environment variable | Default | What it is |
|---|---|---|---|
| `spring.mongodb.uri` | `MONGODB_URI` | `mongodb://localhost:27017/gatekeeper_analytics` | MongoDB address and database |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka address |
| `analytics.kafka.traffic-topic` | | `gatekeeper.gateway-traffic` | Topic for traffic records |
| `analytics.kafka.traffic-group` | | `analytics-service` | Kafka consumer group name |
| `security.jwt.secret` | `GATEKEEPER_JWT_SECRET` | demo secret | Must be the same as in api-management-service |

## Testing

With MongoDB and Kafka running:

```bash
./mvnw test
```

## Deployment

```bash
./mvnw clean package
java -jar target/*.jar
```

On a server, set `MONGODB_URI`, `KAFKA_BOOTSTRAP_SERVERS` and the same
`GATEKEEPER_JWT_SECRET` as api-management-service.

## Future Improvements

- Delete old traffic records automatically (for example after 30 days)
- Do the counting inside MongoDB so reports stay fast with lots of traffic
- An analytics page in the web UI

## Contributing

See [Contributing](../README.md#contributing) in the main README.

## License

See [License](../README.md#license) in the main README.
