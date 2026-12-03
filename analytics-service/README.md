# Analytics Service

Records every request that goes through the
[smart-gateway-service](../smart-gateway-service/) and reports on it: how
many requests each route received, how many failed or were rate limited,
and how long they took.

Runs on `http://localhost:8082`.

---

## How it works

```
smart-gateway-service ──► Kafka: gatekeeper.gateway-traffic ──► analytics-service ──► MongoDB
     (one event per request)                                     (traffic_records)
```

1. After handling a request that matched a route, the gateway publishes a
   traffic event to Kafka. Publishing is asynchronous, so the client never
   waits for it. Requests that match no route (404) are not recorded.
2. This service consumes the topic and saves each event as a document in the
   `traffic_records` collection. The event id is the document id, so an event
   delivered twice is stored once.
3. The APIs below read those records and calculate the stats.

### Traffic event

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

---

## APIs

Both APIs need a token from `POST /api/auth/login` on the
[api-management-service](../api-management-service/README.md), sent as
`Authorization: Bearer <token>`.

| API | Purpose |
|---|---|
| `GET /health` | Check that the service is up (no token needed) |
| `GET /api/analytics/summary?hours=24` | Totals and per-route stats for the last `hours` hours (default 24) |
| `GET /api/analytics/requests` | The 50 most recent requests |

**Who sees what**

- **Tenant admin:** only their own organization's traffic.
- **Platform admin:** all organizations, or one with `?organizationId=<id>`.
- Any other token (for example the gateway's) gets `403`.

### Example summary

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
| `clientErrorCount` | 400–499 (includes rate limited) |
| `serverErrorCount` | 500 and above (includes gateway timeouts and unreachable targets) |
| `rateLimitedCount` | 429 |

---

## Configuration

Set in `src/main/resources/application.properties`.

| Property | Env variable | Default |
|---|---|---|
| `spring.mongodb.uri` | `MONGODB_URI` | `mongodb://localhost:27017/gatekeeper_analytics` |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |
| `analytics.kafka.traffic-topic` | | `gatekeeper.gateway-traffic` |
| `analytics.kafka.traffic-group` | | `analytics-service` |
| `security.jwt.secret` | `GATEKEEPER_JWT_SECRET` | same demo secret as api-management-service |

`security.jwt.secret` must be the same value as in api-management-service,
otherwise its tokens are rejected. The consumer starts from the earliest
offset the first time it runs, so events published before the service was
started are not lost.

---

## Running locally

```bash
docker compose up -d          # from the repository root: MongoDB, Redis, Kafka
cd analytics-service
./mvnw spring-boot:run
```
