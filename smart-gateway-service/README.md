# Smart Gateway Service

The **data plane** of Gatekeeper. This service will sit in front of each
organization's backend APIs and forward live traffic to them, applying the
route settings configured in the
[api-management-service](../api-management-service/).

Runs on `http://localhost:8080`.

> **Status:** work in progress. The gateway can already load the active routes
> from the management service and reload them when they change. It does not
> proxy requests yet.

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
   fetches all active routes from `GET /api/gateway/routes`.
3. **Change event.** When configuration changes in the management service, it
   publishes a `GATEWAY_CONFIGURATION_CHANGED` event to Kafka. The event is sent
   only after the database transaction commits.
4. **Reload.** `ConfigurationEventConsumer` receives the event and asks the
   loader to fetch the routes again.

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

The default service account is created by the management service's Flyway
seed data. Change the password before using this anywhere other than locally.

---

## Running locally

1. Start Redis and Kafka from the repository root:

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

On startup the gateway logs the routes it loaded. Rename an organization in the
management service and the gateway logs the change event and reloads.

---

## Roadmap

- Proxy incoming requests to the matching route's backend
- Enforce allowed methods, timeouts and header rules
- Per-route rate limiting backed by Redis
- Idempotency key handling
- Publish traffic events to the analytics service
- Publish change events for route create, update and delete as well
