**English** | [Русский](ru/README.md)

# API Gateway Overview
`api-gateway` is the single entry point for external clients: it validates JWT access tokens, injects trusted internal identity headers (`X-User-Id`), enforces per-route rate limits, and routes requests to `auth-service` and `help-service`.

## Rate Limiting

Request rates are limited on every route using Redis:

- **Per-client limit:** limits requests per IP address on public routes and per user UUID on protected routes.
- **Global limit:** caps total requests per route across all users.
- **When a limit is exceeded:** returns `429 Too Many Requests` (`code: RATE_LIMITED`) with a `Retry-After` header.
- **If Redis is down:** requests fail with `500` (`code: INTERNAL_ERROR`) instead of bypassing limits.
- **Configuration:** per-minute limits are configured in `src/main/resources/application.properties` under `gateway.rate-limits.endpoints[<routeId>]` (per-client) and `gateway.rate-limits.global-endpoints[<routeId>]` (global). Every route in the gateway catalog must have both limits configured.
