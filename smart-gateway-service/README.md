# Smart Gateway Service

The **data plane** of Gatekeeper. This service sits in front of each
organization's backend APIs and forwards live traffic to them, applying the
route settings configured in the
[api-management-service](../api-management-service/).

Runs on `http://localhost:8080`.

---

## Request flow

Every request that is not `/health` goes through these steps:

| # | Step | Result when it fails |
|---|---|---|
| 1 | Find the most specific active route whose `pathPattern` matches, then check `allowedMethods` | `404`, or `405` with an `Allow` header |
| 2 | Rate limit per route and client IP: `requestsPerMinute` in a 60 second window kept in Redis | `429` with `Retry-After` |
| 3 | Idempotency (POST on routes with `idempotencyEnabled`): an `Idempotency-Key` header is required, and a repeated key gets the stored response back with `Idempotent-Replayed: true` | `400` if the key is missing, `409` if the same key is still in progress |
| 4 | Apply the route's `REQUEST` header rules and set `X-Correlation-ID` | |
| 5 | Forward to `targetBaseUrl + targetPathPrefix + rest of the path`, with `responseTimeoutMs` as the timeout | `504` on timeout, `502` if the target can't be reached |
| 6 | Apply the route's `RESPONSE` header rules | |
| 7 | Store the response in Redis for 24 hours if idempotency applied (responses below 500 only; otherwise the key is released so the client can retry) | |
| 8 | Return the target's status, headers and body to the client | |

After step 8, every request that matched a route is published as a traffic
event to the Kafka topic `gatekeeper.gateway-traffic` for the
[analytics-service](../analytics-service/README.md). This happens
asynchronously, so it never slows down the response.

Path rewrite example: route `/acme/orders/**` with target prefix `/api/orders`
sends `GET /acme/orders/42?expand=items` to `{targetBaseUrl}/api/orders/42?expand=items`.

Header rules: `ADD` sets the header (replacing any value already there),
`REMOVE` deletes it. Hop-by-hop headers (`Connection`, `Host`,
`Transfer-Encoding`, …) are never copied across.

Errors created by the gateway itself are JSON:

```json
{
  "status": 429,
  "message": "Rate limit exceeded",
  "correlationId": "e1ab7d0c-662c-4ab1-96cb-1286fea481a7",
  "timestamp": "2026-12-04T02:06:34.700048"
}
```

If Redis is down, routes that use rate limiting or idempotency return `503`.

---

## How it gets its configuration

The gateway does not own any route data. It reads routes from the management
service and keeps them up to date through Kafka.

```
┌──────────────────────┐  1. POST /api/auth/login        ┌──────────────────────┐
│                      │ ──────────────────────────────► │                      │
│ smart-gateway-       │  2. GET /api/gateway/routes     │ api-management-      │
│ service              │ ──────────────────────────────► │ service              │
│                      │                                 │                      │
└──────────▲───────────┘                                 └──────────┬───────────┘
           │                                                        │
           │ 4. reload routes            3. config change committed │
           │                                                        ▼
           │              ┌──────────────────────────────────┐
           └───────────── │ Kafka: gatekeeper.gateway-       │
                          │        configuration             │
                          └──────────────────────────────────┘
```

1. **Login.** `ManagementApiClient` logs in to the management service with the
   gateway's service account. The returned token must have the
   `GATEWAY_SERVICE` role. The token is cached and renewed 30 seconds before it
   expires, or straight away if a request comes back `401`.
2. **Load on startup.** `GatewayConfigurationLoader` runs once at startup and
   fetches all active routes from `GET /api/gateway/routes`. If the management
   service is down, the gateway still starts (with no routes) and picks them up
   on the next change event.
3. **Change event.** When a route is created, updated, activated, deactivated
   or deleted, or an organization's status changes or it is deleted, the
   management service publishes a `GATEWAY_CONFIGURATION_CHANGED` event to
   Kafka. The event is sent only after the database transaction commits.
4. **Reload.** `ConfigurationEventConsumer` receives the event and asks the
   loader to fetch the routes again. If that fails, the gateway keeps serving
   the routes it already has.

### Change event

Message key: `<organizationId>:<routeId>`, or `<organizationId>:organization`
for organization-level changes.

```json
{
  "eventId": "6f1c2a9e-1d4b-4c55-9a43-2b1f0c7d8e21",
  "eventType": "GATEWAY_CONFIGURATION_CHANGED",
  "changeType": "ORGANIZATION_UPDATED",
  "organizationId": 1,
  "routeId": null,
  "configurationVersion": null,
  "occurredAt": "2026-12-03T10:15:30"
}
```

The gateway uses the event as a signal only. It always reloads the full route
list from the management service rather than trusting the event body.

### Route model

Each route returned by the management service (`GatewayRoute`) contains:

| Field | Meaning |
|---|---|
| `routeId`, `name` | Identifier and display name of the route |
| `organizationId` | Organization (tenant) that owns the route |
| `pathPattern` | Incoming path the gateway will match |
| `targetBaseUrl`, `targetPathPrefix` | Backend the request is forwarded to |
| `allowedMethods` | HTTP methods the route accepts |
| `requestsPerMinute` | Rate limit for the route |
| `responseTimeoutMs` | How long to wait for the backend |
| `idempotencyEnabled` | Whether idempotency keys are enforced |
| `headerRules` | Headers to add, set or remove on the request or response |
| `configurationVersion` | Version of the route's configuration |

---

## APIs

| API | Purpose |
|---|---|
| `GET /health` | Check that the service is up |
| `ANY /{org-slug}/**` | Proxied to the matching route's target (see [Request flow](#request-flow)) |

---

## Configuration

Set in `src/main/resources/application.properties`. Each value can be
overridden with the environment variable shown.

| Property | Env variable | Default |
|---|---|---|
| `management.api.base-url` | `GATEKEEPER_MANAGEMENT_URL` | `http://localhost:8081` |
| `management.api.username` | `GATEKEEPER_GATEWAY_USERNAME` | `gateway-service` |
| `management.api.password` | `GATEKEEPER_GATEWAY_PASSWORD` | `gateway123` |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |
| `gateway.kafka.configuration-topic` | | `gatekeeper.gateway-configuration` |
| `gateway.kafka.configuration-group` | | `smart-gateway-service` |
| `gateway.kafka.traffic-topic` | | `gatekeeper.gateway-traffic` |

The default service account is created by the management service's Flyway
seed data. Change the password before using this anywhere other than locally.

---

## Running locally

1. Start Redis, MongoDB and Kafka from the repository root:

   ```bash
   docker compose up -d
   ```

2. Start the [api-management-service](../api-management-service/README.md)
   (it needs MySQL). The gateway loads routes from it on startup, so it must be
   running first.

3. Start the gateway:

   ```bash
   cd smart-gateway-service
   ./mvnw spring-boot:run
   ```

On startup the gateway logs how many routes it loaded. Create a route for an
active organization in the management service and the gateway logs the change
event and reloads. Then call it through the gateway, e.g.
`curl -i localhost:8080/acme/orders/42`.
