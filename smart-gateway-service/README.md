# Smart Gateway Service

The gateway itself. All real traffic goes through this service: it receives a
request, applies the company's rules, forwards it to the company's backend and
returns the answer.

## Overview

**What problem does it solve?**
Companies want their APIs protected and controlled without writing that code
in every backend. The gateway handles it in one place: it limits how often
clients can call, makes POST retries safe, adds or removes headers, and stops
waiting for a slow backend.

**Where do the rules come from?**
The gateway doesn't store any routes itself. It reads them from
[api-management-service](../api-management-service/README.md) when it starts,
and again every time a route changes, so changes go live within about a second.

**Key features**
- Sends each request to the right backend
- Rate limiting, safe retries, header rules and timeouts per route
- Picks up route changes without a restart
- Reports every request to [analytics-service](../analytics-service/README.md)

## Features

- **Routing:** finds the route that matches the request path (the most specific one wins) and rewrites the path for the backend
- **Method check:** only the HTTP methods allowed for the route get through
- **Rate limiting:** counts requests per client per minute; going over the limit returns `429` with a `Retry-After` header saying how many seconds to wait
- **Safe retries (idempotency):** for POST requests on routes that turn it on, the client sends an `Idempotency-Key` header. If the same key comes again, the gateway returns the saved answer instead of calling the backend a second time
- **Header rules:** add or remove headers on the request before it reaches the backend, and on the response before it reaches the client
- **Timeouts:** if the backend takes too long, the client gets `504`; if it can't be reached, `502`
- **Request ID:** every response has an `X-Correlation-ID` header to help trace a request
- **Live updates:** reloads routes as soon as api-management-service reports a change
- **Analytics:** sends a short record of each request to analytics-service in the background, so it never slows down the response

## Tech Stack

- Java 21, Spring Boot 4.1
- Spring Web, Spring Security
- Redis (request counts for rate limiting, saved answers for safe retries)
- Kafka (receives "config changed" messages, sends traffic records)
- Java's built-in HTTP client to call the backends

## Architecture

### What happens to a request

```
Client ──► Gateway ──► 1. find route ──► 2. rate limit ──► 3. safe-retry check
                                                                   │
Client ◄── 8. return ◄── 7. save answer ◄── 6. response headers ◄── 5. call backend ◄── 4. request headers
```

| # | Step | If it fails |
|---|---|---|
| 1 | Find the route that matches the path and check the HTTP method | `404` no route, `405` method not allowed |
| 2 | Check the rate limit for this client and route | `429` too many requests |
| 3 | For POST with safe retries on: check the `Idempotency-Key`. If it was seen before, return the saved answer | `400` key missing, `409` same key still being processed |
| 4 | Apply the route's request header rules | |
| 5 | Call the backend, waiting at most the route's timeout | `504` too slow, `502` can't reach it |
| 6 | Apply the route's response header rules | |
| 7 | Save the answer for 24 hours if safe retries apply (only if the backend didn't fail, so failed requests can be retried) | |
| 8 | Return the backend's answer to the client | |

After that, a traffic record (company, route, method, path, status, time
taken) is sent to analytics-service.

**Path example:** a route with path pattern `/acme/orders/**` and target prefix
`/api/orders` sends `GET /acme/orders/42?expand=items` to
`<backend>/api/orders/42?expand=items`.

### How it gets its routes

```
smart-gateway-service ── 1. log in ─────────────► api-management-service
                      ── 2. get active routes ──►
                      ◄── 3. "config changed" ─── Kafka ◄── (an admin changed something)
                      ── 4. get active routes again ──►
```

1. On startup the gateway logs in to api-management-service with its own account.
2. It downloads all active routes.
3. When an admin changes a route or a company, api-management-service sends a
   "config changed" message on Kafka.
4. The gateway downloads the routes again.

If api-management-service can't be reached, the gateway keeps using the routes
it already has. If that happens at startup, it starts with no routes and picks
them up on the next change.

## Prerequisites

- Java 21
- Redis and Kafka (start them with `docker compose up -d` from the repository root)
- [api-management-service](../api-management-service/README.md) running

## Getting Started

### 1. Clone the repository

```bash
git clone https://github.com/GarvitManralDev/Smart-Api-Gateway-SpringBoot.git
cd Smart-Api-Gateway-SpringBoot/smart-gateway-service
```

### 2. Configure environment variables

Nothing is required for a local setup. The gateway uses the demo account
`gateway-service` / `gateway123`, which api-management-service creates on
first start. See [Configuration](#configuration) to change it.

### 3. Run the application

Start api-management-service first, then:

```bash
docker compose up -d      # from the repository root
./mvnw spring-boot:run
```

The gateway runs on `http://localhost:8080` and prints how many routes it
loaded. Call any active route through it, e.g.
`curl -i localhost:8080/acme/orders/42`.

## API Documentation

| API | Purpose |
|---|---|
| `GET /health` | Check that the gateway is running |
| `ANY /{company-slug}/...` | Forwarded to the matching route's backend |

**Headers the client can send**

| Header | When |
|---|---|
| `Idempotency-Key` | Required for POST on routes with safe retries on. Use a new unique value for each new action, and the same value when retrying it |
| `X-Correlation-ID` | Optional. Your own request ID; the gateway creates one if you don't send it |

**Headers the gateway adds to the response**

| Header | Meaning |
|---|---|
| `X-Correlation-ID` | ID of this request |
| `X-RateLimit-Limit` / `X-RateLimit-Remaining` | The route's limit per minute and how many requests are left |
| `Retry-After` | Seconds to wait (only on `429`) |
| `Idempotent-Replayed: true` | This is a saved answer from an earlier request with the same key |

**Errors from the gateway itself** look like this:

```json
{
  "status": 429,
  "message": "Rate limit exceeded",
  "correlationId": "e1ab7d0c-662c-4ab1-96cb-1286fea481a7",
  "timestamp": "2026-12-04T02:06:34.700048"
}
```

If Redis is down, routes that use rate limiting or safe retries return `503`.

## Project Structure

```
src/main/java/in/garvit/gatekeeper/gateway/
├── controller/    receives every request (GatewayController) and /health
├── service/
│   ├── GatewayService              runs the 8 steps above
│   ├── RouteRegistry               keeps the routes in memory and finds the match
│   ├── RateLimitService            step 2
│   ├── IdempotencyService          steps 3 and 7
│   ├── HeaderService               steps 4 and 6
│   ├── ProxyService                step 5: calls the backend
│   └── GatewayConfigurationLoader  downloads routes from api-management-service
├── client/        logs in to and calls api-management-service
├── event/         Kafka: listens for "config changed", sends traffic records
├── config/        security and Kafka setup
├── model/         small internal data classes
├── dto/           route data and API responses
└── exception/     gateway errors (status code + message)
```

## Configuration

Settings are in `src/main/resources/application.properties`.

| Setting | Environment variable | Default | What it is |
|---|---|---|---|
| `management.api.base-url` | `GATEKEEPER_MANAGEMENT_URL` | `http://localhost:8081` | Where to read routes from |
| `management.api.username` | `GATEKEEPER_GATEWAY_USERNAME` | `gateway-service` | Gateway's login |
| `management.api.password` | `GATEKEEPER_GATEWAY_PASSWORD` | `gateway123` | Gateway's password |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka address |
| `gateway.kafka.configuration-topic` | | `gatekeeper.gateway-configuration` | Topic for "config changed" messages |
| `gateway.kafka.configuration-group` | | `smart-gateway-service` | Kafka consumer group name |
| `gateway.kafka.traffic-topic` | | `gatekeeper.gateway-traffic` | Topic for traffic records |

Redis is expected on `localhost:6379`.

## Testing

```bash
./mvnw test
```

## Deployment

```bash
./mvnw clean package
java -jar target/*.jar
```

On a server, set `GATEKEEPER_MANAGEMENT_URL` to where api-management-service
runs, use a real password for the gateway account, and make sure Redis and
Kafka are reachable.

## Future Improvements

- Retry loading routes on a timer when api-management-service is down at startup
- Rate limit by the real client IP when the gateway runs behind a load balancer
- Reject a reused `Idempotency-Key` that comes with a different request body
- Automated tests for route matching, rate limiting and safe retries

## Contributing

See [Contributing](../README.md#contributing) in the main README.

## License

See [License](../README.md#license) in the main README.
