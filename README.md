# Gatekeeper

A multi-tenant API gateway built with Spring Boot. Companies sign up, register
their backend APIs, and Gatekeeper sits in front of those APIs to route
traffic, limit abuse and report on usage.

## Overview

**What problem does it solve?**
Every company that exposes an API ends up building the same things around it:
routing, rate limiting, safe retries, adding or removing headers, and usage
reports. Gatekeeper does this once, for many companies (tenants) at the same
time, so each one only has to register its API and pick its settings.

**Why was it built?**
To learn how real API gateways work by building one end to end: a place to
configure it, the gateway itself, and analytics, as separate services that
talk to each other.

**Key features**
- Each company manages its own APIs through a web UI or REST API
- Changes go live in the gateway within about a second, without a restart
- Rate limiting, safe retries for POST requests, header rules and timeouts per API
- Usage reports per company and per API

## Features

- **Multi-tenant:** a platform admin onboards companies and gives each one its own admin
- **Route management:** each company decides which path goes to which backend, which HTTP methods are allowed, the rate limit, the timeout and the header rules
- **Change history and audit log:** every change to a route is versioned, and every admin action is recorded
- **Routing:** the gateway forwards each request to the right backend and rewrites the path
- **Rate limiting:** too many requests from one client get a `429 Too Many Requests`
- **Safe retries (idempotency):** if a client sends the same POST twice with the same `Idempotency-Key`, the backend only handles it once and the client gets the same answer both times
- **Header rules:** add or remove headers on the way to the backend and on the way back
- **Live updates:** route changes reach the gateway right away through Kafka
- **Analytics:** every request is recorded; companies see totals, errors, rate-limited requests and response times

## Tech Stack

- Java 21
- Spring Boot 4.1 (Web, Security, Data JPA, Data MongoDB, Kafka)
- Maven (the Maven wrapper `./mvnw` is included, no install needed)
- MySQL (configuration data)
- Redis (rate limits and saved responses for retries)
- MongoDB (analytics data)
- Apache Kafka (messages between services)
- Docker Compose (runs Redis, MongoDB and Kafka locally)
- JWT for login tokens

## Architecture

The project is three services that each do one job:

| Service | Port | Job | Stores data in |
|---|---|---|---|
| [api-management-service](api-management-service/README.md) | 8081 | Where companies, admins and routes are configured | MySQL |
| [smart-gateway-service](smart-gateway-service/README.md) | 8080 | The gateway that real traffic goes through | Redis |
| [analytics-service](analytics-service/README.md) | 8082 | Records traffic and shows usage reports | MongoDB |

```
          Admins (UI / Postman)                              End users
           │                  │                                  │
 configure │                  │ view stats                       ▼
           ▼                  ▼                       ┌─────────────────────┐
┌─────────────────────┐  ┌─────────────────────┐      │ smart-gateway-      │ ──► company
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

How the pieces work together:

1. An admin creates or changes a route in **api-management-service**.
2. It sends a "config changed" message on Kafka. The **gateway** hears it and
   downloads the latest list of routes from api-management-service.
3. A user calls the gateway. The gateway checks the rate limit and the other
   route settings, forwards the request to the company's backend and returns
   the answer.
4. The gateway sends a "traffic" message on Kafka for each request.
   **analytics-service** saves it, and admins can view the reports.

## Prerequisites

- Java 21
- Docker (for Redis, MongoDB and Kafka)
- MySQL 8 running locally
- `curl` and `jq` if you want to follow the command-line walkthrough below

## Getting Started

### 1. Clone the repository

```bash
git clone https://github.com/GarvitManralDev/Smart-Api-Gateway-SpringBoot.git
cd Smart-Api-Gateway-SpringBoot
```

### 2. Configure environment variables

The defaults work on a normal local setup, so you can skip this step at first.

- Create an empty MySQL database called `gatekeeper_management`. The default
  MySQL login is `root` / `root`. If yours is different, change it in
  `api-management-service/src/main/resources/application.properties`.
- Every other setting can be left as it is. See [Configuration](#configuration)
  for what you can change.

### 3. Run the application

Start Redis, MongoDB and Kafka:

```bash
docker compose up -d
```

Then start each service in its own terminal. Start api-management-service
first, because the gateway asks it for routes when it starts.

```bash
cd api-management-service && ./mvnw spring-boot:run   # http://localhost:8081
cd analytics-service      && ./mvnw spring-boot:run   # http://localhost:8082
cd smart-gateway-service  && ./mvnw spring-boot:run   # http://localhost:8080
```

On first start, the database tables and these demo accounts are created:

| Username | Password | Who it is |
|---|---|---|
| `platform-admin` | `platform123` | Platform admin: manages companies |
| `gateway-service` | `gateway123` | Used by the gateway to read routes |

### 4. Try it out

The easiest way is the web UI at `http://localhost:8081`. The same steps with curl:

```bash
# Log in as the platform admin
PT=$(curl -s -X POST localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"platform-admin","password":"platform123"}' | jq -r .token)

# Create a company, activate it, and give it an admin
ORG=$(curl -s -X POST localhost:8081/api/platform/organizations -H "Authorization: Bearer $PT" \
  -H 'Content-Type: application/json' -d '{"name":"Acme","slug":"acme"}' | jq -r .id)
curl -s -X PATCH localhost:8081/api/platform/organizations/$ORG/status -H "Authorization: Bearer $PT" \
  -H 'Content-Type: application/json' -d '{"status":"ACTIVE"}'
curl -s -X POST localhost:8081/api/platform/organizations/$ORG/tenant-admin -H "Authorization: Bearer $PT" \
  -H 'Content-Type: application/json' -d '{"username":"acme-admin","password":"ChangeMe123","enabled":true}'

# Log in as the company admin and add a route to your backend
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
    "headerRules": []
  }'

# Call your backend through the gateway (goes to http://localhost:9000/api/orders/42)
curl -i localhost:8080/acme/orders/42

# See the usage report
curl -s localhost:8082/api/analytics/summary -H "Authorization: Bearer $TT"
```

## API Documentation

Each service lists its endpoints in its own README:

- [api-management-service APIs](api-management-service/README.md#api-documentation): login, companies, admins, routes, history
- [smart-gateway-service APIs](smart-gateway-service/README.md#api-documentation): the gateway itself
- [analytics-service APIs](analytics-service/README.md#api-documentation): usage reports

There is also a Postman collection at
[`api-management-service/postman/`](api-management-service/postman/gatekeeper.postman_collection.json).
Every service has `GET /health` to check that it is running.

## Project Structure

```
.
├── api-management-service/   configure companies, admins and routes (MySQL)
├── smart-gateway-service/    the gateway that forwards traffic (Redis)
├── analytics-service/        traffic records and reports (MongoDB)
└── compose.yaml              starts Redis, MongoDB and Kafka with Docker
```

Each service is a separate Spring Boot app with its own `pom.xml`, so it can
be built and run on its own. The packages inside each one are described in
that service's README.

## Configuration

Each service keeps its settings in `src/main/resources/application.properties`.
The most useful ones can be changed with environment variables:

| Variable | Used by | Default | What it is |
|---|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | all services | `localhost:9092` | Kafka address |
| `GATEKEEPER_JWT_SECRET` | management, analytics | demo secret | Key used to sign login tokens. Must be the same in both services |
| `GATEKEEPER_MANAGEMENT_URL` | gateway | `http://localhost:8081` | Where the gateway reads routes from |
| `GATEKEEPER_GATEWAY_USERNAME` | gateway | `gateway-service` | Gateway's login |
| `GATEKEEPER_GATEWAY_PASSWORD` | gateway | `gateway123` | Gateway's password |
| `MONGODB_URI` | analytics | `mongodb://localhost:27017/gatekeeper_analytics` | MongoDB address |

The MySQL connection is set in `api-management-service/src/main/resources/application.properties`.

## Testing

Each service has a test that checks the app starts. Run it from the
service's folder, with MySQL and `docker compose` running:

```bash
cd api-management-service && ./mvnw test
cd smart-gateway-service  && ./mvnw test
cd analytics-service      && ./mvnw test
```

## Deployment

Build each service into a single runnable jar:

```bash
cd api-management-service
./mvnw clean package
java -jar target/*.jar
```

Do the same for the other two services. On a server you need MySQL, Redis,
MongoDB and Kafka running, and you should set the environment variables from
[Configuration](#configuration), especially a new `GATEKEEPER_JWT_SECRET`.
Change the demo passwords before going live.

Stop the local Redis, MongoDB and Kafka with `docker compose down`.

## Future Improvements

- Dockerfiles for the three services so the whole project starts with one command
- An analytics page in the web UI (today the reports are only available through the API)
- Automatic clean-up of old traffic records
- More automated tests (route matching, rate limiting, retries)
- Retry loading routes on a timer if api-management-service is down when the gateway starts

## Contributing

1. Fork the repository and create a branch for your change.
2. Make your change and run `./mvnw test` in the services you touched.
3. Open a pull request that explains what you changed and why.

## License

No license has been chosen yet, so all rights are reserved by the author.
Please ask before using this code in your own projects.
