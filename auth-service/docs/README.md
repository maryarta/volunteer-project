**English** | [Русский](ru/README.md)

# Auth Service Overview
`auth-service` is responsible for account registration, email/password login, session management, and issuing JWT access / refresh tokens.

## Splitting User Data Between Services

The user entity is split across two independent databases:

- **`auth-service` DB** stores authentication and session data: `id` (UUID), `email`, `password_hash`, account status (`pending_profile`, `active`, `registration_failed`), and the `sessions` table.
- **`help-service` DB** stores the user's business profile.

A shared `user_id` (UUID) is generated once in `auth-service` and passed to `help-service` so both services reference the same user.

## Role of Kafka

Kafka is used for asynchronous user creation across `auth-service` and `help-service`:

- On registration, `auth-service` saves the account (`pending_profile`) and writes a `CreateProfile` command to its `outbox` table in a single transaction; a background `OutboxPublisher` then sends it to `profile-create-requests` (keyed by `user_id`).
- `auth-service` consumes `ProfileCreated` replies from its assigned partition of `profile-created-replies`, transitions the account to `active`, and completes the waiting registration request if it is still open.

## User Creation Flow

1. The client sends `POST /api/v1/auth/register` with `email` and `password` to `auth-service`.
2. `auth-service` assigns a `user_id`, saves the account with status `pending_profile`, and inserts an outgoing `CreateProfile` command into the `outbox` table. The HTTP request enters a non-blocking wait (`DeferredResult`).
3. The background `OutboxPublisher` sends `CreateProfile` to Kafka.
4. `help-service` consumes `CreateProfile`, creates an empty profile (`profile_status = incomplete`) with the same `user_id`, writes a `ProfileCreated` reply to its own `outbox`, and publishes it to Kafka.
5. `auth-service` consumes `ProfileCreated` and transitions the account from `pending_profile` to `active`.
6. If the original HTTP request is still waiting for a response, `auth-service` creates a session and returns `201 Created` with tokens. If the wait timeout has already elapsed, the client receives `503 REGISTRATION_PENDING` without tokens, while background activation completes and the user can perform a regular `login`.
7. Filling in profile fields happens later directly in `help-service` using the issued access token.

## auth-service Database
```mermaid
erDiagram
    Users ||..o{ Sessions : has
    Users {
        uuid id PK "User identifier"
        text email UK "Login email; NOT NULL"
        text password_hash "Password hash; NOT NULL"
        text status "pending_profile, active, registration_failed"
    }

    Sessions {
        uuid session_id PK
        uuid user_id FK
        text refresh_token_hash "Hash of the current refresh token"
        timestamptz created_at "Session creation timestamp"
        timestamptz updated_at "Session update timestamp"
        timestamptz refreshed_at "Last successful token refresh"
        timestamptz expires_at "Refresh token expiration time"
        timestamptz revoked_at "Revocation timestamp; NULL if not revoked"
    }

    Outbox {
        uuid id PK "message_id; unchanged on retry"
        uuid user_id "User ID; no FK"
        varchar message_type "CreateProfile"
        varchar topic "Kafka topic"
        jsonb payload "Message payload"
        varchar status "pending, published"
        timestamptz created_at "Creation timestamp"
        timestamptz published_at "Publish confirmation; NULL before sending"
        int attempt_count "Number of attempts; DEFAULT 0"
        timestamptz next_attempt_at "Next retry time; initially created_at"
        text last_error "Last send error; NULL allowed"
    }
```

### Web Client Integration
- **Tokens:** `accessToken` (JWT) is returned in JSON, stored in JS memory, and sent in the `Authorization: Bearer <token>` header. `refreshToken` is transmitted only via an `HttpOnly` cookie (`Set-Cookie` / `Cookie`) with the `Cache-Control: no-store` response header.
- **Security and Configuration:** `/api/v1/auth/**` endpoints validate the `Origin` header against `allowed-origins` (`403` on mismatch). Cookie parameters (`name`, `path=/api/v1/auth`, `secure=true`, `same-site=Strict`) and `allowed-origins` are configured in `application.yml` and can be overridden via environment variables.
- **Frontend Hosting:** Single-origin deployment is configured by default (`SameSite=Strict`, no CORS on `api-gateway`). For a different domain, update `AUTH_ALLOWED_ORIGINS` (and `REFRESH_COOKIE_SAME_SITE` / `REFRESH_COOKIE_SECURE` if needed) and enable CORS on `api-gateway`.

### Kafka Configuration

Kafka connection settings and topic names are defined in `application.yml` and can be overridden via environment variables:

| Property | Environment Variable | Default Value | Purpose |
| --- | --- | --- | --- |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka broker addresses |
| `app.kafka.create-profile-topic` | `KAFKA_CREATE_PROFILE_TOPIC` | `profile-create-requests` | Topic for outgoing `CreateProfile` commands to `help-service` |
| `app.kafka.profile-created-topic` | `KAFKA_PROFILE_CREATED_TOPIC` | `profile-created-replies` | Topic for incoming `ProfileCreated` replies from `help-service` |
| `app.kafka.auth-group` | `KAFKA_AUTH_GROUP` | `auth-service` | Consumer group ID for reading `ProfileCreated` |
| `app.kafka.reply-partition` | `KAFKA_REPLY_PARTITION` | `0` | Reply topic partition assigned to this `auth-service` instance |

**Configuration Notes:**
- **Producer (`OutboxPublisher`):** sends JSON messages from the `outbox` table as strings (`StringSerializer`) keyed by `user_id`, with `acks=all` and `enable.idempotence=true`.
- **Consumer (`ProfileCreatedListener`):** reads `ProfileCreated` via `JsonDeserializer` with `spring.json.use.type.headers=false` and target type `ProfileCreated`; `auto-offset-reset=earliest` prevents losing events when the consumer group starts for the first time.
- **Reply Partition (`reply-partition`):** passed inside `CreateProfile` so `help-service` publishes `ProfileCreated` to the partition of the `auth-service` instance holding the open `DeferredResult`.
