# API Management Service

The place where Gatekeeper is configured: which companies use it, who manages
each company, and which APIs each company exposes through the gateway.

## Overview

**What problem does it solve?**
The gateway needs to know which request goes to which backend and with what
rules. This service is where admins set that up, through a web UI or a REST
API, and where the gateway reads it from.

**Why is it a separate service?**
Configuration changes rarely and needs a proper database with history. Live
traffic changes all the time and needs to be fast. Keeping them apart means
the gateway stays fast and simple. This service never forwards traffic itself.

**Who uses it**
- **Platform admin:** runs the platform. Adds companies and gives each one an admin.
- **Company (tenant) admin:** manages one company and its API routes.
- **Gateway:** reads the list of active routes it should serve.

## Features

- Add, rename, activate, suspend and delete companies
- Give each company one admin account, and enable or disable it
- Company admins create routes: which path goes to which backend, allowed HTTP methods, rate limit, timeout, safe retries and header rules
- Every route change is saved as a new version, so you can see its full history
- Every admin action is recorded in an audit log (who did what, and when)
- Login with tokens (JWT); each role only sees its own APIs
- Tells the gateway about every change through Kafka, so changes go live right away
- Web UI at `http://localhost:8081` and a Postman collection

## Tech Stack

- Java 21, Spring Boot 4.1
- Spring Web, Spring Security, Spring Data JPA
- MySQL, with Flyway to create the tables
- Kafka, to tell the gateway about changes
- Plain HTML, CSS and JavaScript for the web UI

## Architecture

```
Platform admin ──┐                              ┌──► MySQL (companies, users, routes,
                 ├──► api-management-service ───┤          history, audit log)
Company admin ───┘          :8081               └──► Kafka: "config changed" ──► gateway

Gateway ──── GET /api/gateway/routes ────► api-management-service
```

1. An admin logs in and gets a token.
2. The admin changes a company or a route. The change is saved in MySQL, along
   with a new route version and an audit log entry.
3. Once the change is saved, a "config changed" message is sent on Kafka.
4. The gateway receives the message and asks this service for the latest
   active routes.

## Prerequisites

- Java 21
- MySQL 8
- Kafka (start it with `docker compose up -d` from the repository root)

## Getting Started

### 1. Clone the repository

```bash
git clone https://github.com/GarvitManralDev/Smart-Api-Gateway-SpringBoot.git
cd Smart-Api-Gateway-SpringBoot/api-management-service
```

### 2. Configure environment variables

- Create an empty MySQL database called `gatekeeper_management`.
- If your MySQL login is not `root` / `root`, change it in
  `src/main/resources/application.properties`.

Everything else works with the defaults. See [Configuration](#configuration).

### 3. Run the application

```bash
docker compose up -d      # from the repository root, starts Kafka
./mvnw spring-boot:run
```

Open `http://localhost:8081`. On first start, the tables and these demo
accounts are created:

| Username | Password | Role |
|---|---|---|
| `platform-admin` | `platform123` | Platform admin |
| `gateway-service` | `gateway123` | Used by the gateway |

## API Documentation

All APIs except `/health` and login need a token: send
`Authorization: Bearer <token>`. A Postman collection with every request is in
[`postman/`](postman/gatekeeper.postman_collection.json).

### General

| API | Purpose |
|---|---|
| `GET /health` | Check that the service and its database are up |
| `POST /api/auth/login` | Log in and get a token |

### Platform admin: companies

| API | Purpose |
|---|---|
| `POST /api/platform/organizations` | Add a new company |
| `GET /api/platform/organizations` | List all companies |
| `GET /api/platform/organizations/{id}` | View one company |
| `PUT /api/platform/organizations/{id}` | Rename a company or change its short name (slug) |
| `PATCH /api/platform/organizations/{id}/status` | Activate or suspend a company |
| `DELETE /api/platform/organizations/{id}` | Delete a company |

### Platform admin: company admins

| API | Purpose |
|---|---|
| `POST /api/platform/organizations/{id}/tenant-admin` | Create the company's admin account |
| `GET /api/platform/organizations/{id}/tenant-admin` | See who manages a company |
| `PUT /api/platform/organizations/{id}/tenant-admin` | Change an admin's login or enable/disable them |
| `DELETE /api/platform/organizations/{id}/tenant-admin` | Remove a company's admin |

### Company admin: own company

| API | Purpose |
|---|---|
| `GET /api/tenant/organization` | View your company |
| `PUT /api/tenant/organization` | Rename your company |

### Company admin: routes

| API | Purpose |
|---|---|
| `POST /api/tenant/routes` | Add a new route (put a backend API behind the gateway) |
| `GET /api/tenant/routes` | List your routes |
| `GET /api/tenant/routes/{id}` | View one route |
| `PUT /api/tenant/routes/{id}` | Change a route's settings |
| `PATCH /api/tenant/routes/{id}/status` | Turn a route on or off |
| `DELETE /api/tenant/routes/{id}` | Delete a route |
| `GET /api/tenant/route-versions/{routeId}` | See a route's change history |
| `GET /api/tenant/audit-records` | See who changed what in your company |

### Gateway

| API | Purpose |
|---|---|
| `GET /api/gateway/routes` | The list of active routes the gateway should serve |

### Route settings

| Field | Meaning |
|---|---|
| `routeId`, `name` | Short ID and display name |
| `pathPattern` | Which incoming paths this route handles. Must start with the company's slug, e.g. `/acme/orders/**` |
| `targetBaseUrl` | The backend's address, e.g. `http://orders.internal:9000` |
| `targetPathPrefix` | Path to put in front on the backend, e.g. `/api/orders` |
| `allowedMethods` | HTTP methods allowed, e.g. `["GET", "POST"]` |
| `requestsPerMinute` | Rate limit per client (leave empty for no limit) |
| `responseTimeoutMs` | How long to wait for the backend |
| `idempotencyEnabled` | Turn on safe retries for POST requests |
| `active` | Whether the gateway serves this route |
| `headerRules` | Headers to `ADD` or `REMOVE`, on the `REQUEST` or the `RESPONSE` |

### Change messages sent to the gateway

| Change | Message type |
|---|---|
| Route created / updated / deleted | `ROUTE_CREATED` / `ROUTE_UPDATED` / `ROUTE_DELETED` |
| Route turned on / off | `ROUTE_ACTIVATED` / `ROUTE_DEACTIVATED` |
| Company renamed | `ORGANIZATION_UPDATED` |
| Company activated or suspended | `ORGANIZATION_STATUS_CHANGED` |
| Company deleted | `ORGANIZATION_DELETED` |

They are sent on the Kafka topic `gatekeeper.gateway-configuration`, and only
after the change is saved.

## Project Structure

```
src/main/java/in/garvit/gatekeeper/management/
├── config/        security (login tokens, roles) and Kafka setup
├── controller/    REST endpoints
├── service/       business logic: companies, routes, login, audit log
├── entity/        database tables as Java classes
├── repository/    database queries
├── dto/           request and response objects for the APIs
├── event/         sends "config changed" messages to Kafka
└── exception/     turns errors into clean JSON responses

src/main/resources/
├── application.properties   settings
├── db/migration/            Flyway scripts: tables and demo accounts
└── static/                  the web UI

postman/                     Postman collection
```

## Configuration

Settings are in `src/main/resources/application.properties`.

| Setting | Default | What it is |
|---|---|---|
| `spring.datasource.url` | `jdbc:mysql://localhost:3306/gatekeeper_management` | MySQL database |
| `spring.datasource.username` / `password` | `root` / `root` | MySQL login |
| `security.jwt.secret` | demo secret, or `GATEKEEPER_JWT_SECRET` | Key used to sign login tokens. Must match analytics-service |
| `security.jwt.expiration-seconds` | `3600` | How long a login lasts |
| `spring.kafka.bootstrap-servers` | `localhost:9092`, or `KAFKA_BOOTSTRAP_SERVERS` | Kafka address |
| `gateway.kafka.configuration-topic` | `gatekeeper.gateway-configuration` | Topic for change messages |

## Testing

With MySQL and Kafka running:

```bash
./mvnw test
```

## Deployment

```bash
./mvnw clean package
java -jar target/*.jar
```

On a server, point it at your MySQL and Kafka, set a new
`GATEKEEPER_JWT_SECRET` (the same one in analytics-service), and change the
demo passwords.

## Future Improvements

- Screenshots of the web UI in this README
- An analytics page in the web UI
- Search and paging for long lists of companies and routes

## Contributing

See [Contributing](../README.md#contributing) in the main README.

## License

See [License](../README.md#license) in the main README.
