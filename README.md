# Gatekeeper: Spring API Gateway

A multi-tenant API gateway built with Spring Boot as a set of microservices.
Organizations (tenants) register their backend APIs as routes. The gateway
sits in front of those backends and handles routing, rate limiting,
idempotency and header rules, and every request is recorded for analytics.

The project is split along the classic gateway lines:

- **Control plane** (`api-management-service`): where the gateway is configured: tenants, users, routes.
- **Data plane** (`smart-gateway-service`): the gateway itself, which forwards live traffic using that configuration.
- **Analytics** (`analytics-service`): records and reports on what flowed through the gateway.

```
          Admins (UI / Postman)                              End users
           │                  │                                  │
 configure │                  │ view stats                       ▼
           ▼                  ▼                       ┌─────────────────────┐
┌─────────────────────┐  ┌─────────────────────┐      │ smart-gateway-      │ ──► tenant
│ api-management-     │  │ analytics-          │      │ service  :8080      │     backends
│ service  :8081      │  │ service  :8082      │      │ Redis               │
│ MySQL               │  │ MongoDB             │      └───┬─────────────▲───┘
└──────────┬──────────┘  └──────────▲──────────┘          │             │
           │ config changed         │ traffic events      │ traffic     │ config changed
           ▼                        │                     ▼ events      │ (reload routes)
┌───────────────────────────────────────────────────────────────────────────────────┐
│                                       Kafka                                       │
└───────────────────────────────────────────────────────────────────────────────────┘
```

The gateway reads its active routes from the management service over REST
(`GET /api/gateway/routes`) on startup and whenever a config-changed event arrives.

---

## Features

**Control plane**
- Platform admin onboards organizations, activates or suspends them, and gives each one a tenant admin
- Tenant admins manage their own routes: path pattern, target URL, allowed methods, rate limit, timeout, idempotency and header rules
- Every route change is versioned, and every admin action is audited
- Web UI at `http://localhost:8081` and a Postman collection

**Gateway**
- Most-specific route matching with path rewriting to the target
- Per-route rate limiting in Redis (`429` + `Retry-After`)
- Idempotency keys for POST: retries get the stored response instead of hitting the backend twice
- Request and response header rules (add / remove)
- Per-route timeout (`504`) and unreachable target handling (`502`)
- Live configuration: route and organization changes reach the gateway within about a second over Kafka, with no restart

**Analytics**
- Every request that matches a route is recorded in MongoDB
- Summary per organization and per route: total, success, 4xx, 5xx, rate limited, average duration
- Recent requests list
- Tenant admins only see their own organization; the platform admin sees all

---

## How a request flows

1. The client calls the gateway, e.g. `GET http://localhost:8080/acme/orders/42`.
2. The gateway finds the matching active route and checks the method.
3. It applies the route's rate limit, then the idempotency check (POST only, when enabled).
4. It applies the request header rules and forwards the request to the route's target.
5. It applies the response header rules, stores the response if idempotency applies, and returns it to the client.
6. It publishes a traffic event to Kafka, and the analytics service stores it.

Full details, including every error code, are in the
[gateway README](smart-gateway-service/README.md#request-flow).

### Kafka topics

| Topic | Producer | Consumer | Purpose |
|---|---|---|---|
| `gatekeeper.gateway-configuration` | api-management-service | smart-gateway-service | Tells the gateway to reload its routes |
| `gatekeeper.gateway-traffic` | smart-gateway-service | analytics-service | One event per request, for analytics |

---

## Services

| Service | Port | Role | Storage | Docs |
|---|---|---|---|---|
| `api-management-service` | 8081 | Control plane: organizations, tenant admins, routes, versioning, audit | MySQL | [README](api-management-service/README.md) |
| `smart-gateway-service` | 8080 | Data plane: routing, rate limiting, idempotency, header rules | Redis | [README](smart-gateway-service/README.md) |
| `analytics-service` | 8082 | Records gateway traffic and reports on it | MongoDB | [README](analytics-service/README.md) |

Each service is its own Spring Boot application with its own `pom.xml`, and
can be built and run on its own. Each one exposes `GET /health`.

## Tech stack

- Java 21, Spring Boot 4.1 (Web MVC, Security, OAuth2 Resource Server, Validation)
- MySQL + Spring Data JPA + Flyway (management)
- Redis (gateway: rate limits and idempotency)
- MongoDB (analytics)
- Kafka (configuration change events and traffic events)
- JWT (HS256) issued by the management service and also accepted by analytics

---

## Getting started

### Prerequisites

- Java 21
- Docker (for Redis, MongoDB and Kafka)
- MySQL with an empty `gatekeeper_management` database. The default login is
  `root` / `root`; change it in `api-management-service/src/main/resources/application.properties`.
  Flyway creates the tables and default accounts on first start.

### Run

```bash
# 1. Infrastructure: Redis, MongoDB, Kafka
docker compose up -d

# 2. Services, each in its own terminal. Start management before the gateway,
#    since the gateway loads its routes on startup.
cd api-management-service && ./mvnw spring-boot:run   # :8081
cd analytics-service      && ./mvnw spring-boot:run   # :8082
cd smart-gateway-service  && ./mvnw spring-boot:run   # :8080
```

### Default accounts

| Username | Password | Role | Used for |
|---|---|---|---|
| `platform-admin` | `platform123` | `PLATFORM_ADMIN` | Managing organizations and tenant admins |
| `gateway-service` | `gateway123` | `GATEWAY_SERVICE` | The gateway fetching its routes |

These are demo credentials. Change them, and the JWT secret, before using this
anywhere other than locally.

### Try it end to end

The easiest way is the web UI at `http://localhost:8081`. The same steps with curl (needs `jq`):

```bash
# Log in as platform admin
PT=$(curl -s -X POST localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"platform-admin","password":"platform123"}' | jq -r .token)

# Create an organization, activate it, and give it a tenant admin
ORG=$(curl -s -X POST localhost:8081/api/platform/organizations -H "Authorization: Bearer $PT" \
  -H 'Content-Type: application/json' -d '{"name":"Acme","slug":"acme"}' | jq -r .id)
curl -s -X PATCH localhost:8081/api/platform/organizations/$ORG/status -H "Authorization: Bearer $PT" \
  -H 'Content-Type: application/json' -d '{"status":"ACTIVE"}'
curl -s -X POST localhost:8081/api/platform/organizations/$ORG/tenant-admin -H "Authorization: Bearer $PT" \
  -H 'Content-Type: application/json' -d '{"username":"acme-admin","password":"ChangeMe123","enabled":true}'

# Log in as the tenant admin and create a route to your backend
TT=$(curl -s -X POST localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"acme-admin","password":"ChangeMe123"}' | jq -r .token)
curl -s -X POST localhost:8081/api/tenant/routes -H "Authorization: Bearer $TT" \
  -H 'Content-Type: application/json' -d '{
    "routeId": "orders", "name": "Orders",
    "pathPattern": "/acme/orders/**",
    "targetBaseUrl": "http://localhost:9000", "targetPathPrefix": "/api/orders",
    "allowedMethods": ["GET", "POST"],
    "requestsPerMinute": 60, "responseTimeoutMs": 3000,
    "idempotencyEnabled": true, "active": true,
    "headerRules": [{"direction": "REQUEST", "action": "ADD", "headerName": "X-Api-Key", "headerValue": "secret"}]
  }'

# Call it through the gateway (forwarded to http://localhost:9000/api/orders/42)
curl -i localhost:8080/acme/orders/42

# See the traffic
curl -s localhost:8082/api/analytics/summary -H "Authorization: Bearer $TT"
```

### Environment variables

Defaults work for local development. Override them when needed:

| Variable | Used by | Default |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | all services | `localhost:9092` |
| `GATEKEEPER_JWT_SECRET` | management, analytics (must match) | demo secret |
| `GATEKEEPER_MANAGEMENT_URL` | gateway | `http://localhost:8081` |
| `GATEKEEPER_GATEWAY_USERNAME` / `GATEKEEPER_GATEWAY_PASSWORD` | gateway | `gateway-service` / `gateway123` |
| `MONGODB_URI` | analytics | `mongodb://localhost:27017/gatekeeper_analytics` |

Stop the infrastructure with `docker compose down`.

---

## Repository layout

```
gatekeeper/
├── api-management-service/   control plane (MySQL)
├── smart-gateway-service/    data plane (Redis)
├── analytics-service/        analytics (MongoDB)
└── compose.yaml              Redis, MongoDB and Kafka for local development
```
