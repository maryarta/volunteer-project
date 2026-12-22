**English** | [Русский](ru/README.md)

# Help Service Overview
`help-service` manages user profiles, help requests (tasks), media attachments, and volunteer responses.

## Request Authentication and Identity

External requests reach `help-service` through `api-gateway` (requests without a valid token to protected endpoints never reach `help-service`):

- `api-gateway` validates the JWT access token, strips `Authorization` and any client-supplied `X-User-Id`, and injects a trusted `X-User-Id` header with the user's UUID from the token.
- `help-service` uses `X-User-Id` to identify the user, enforce access permissions, and check profile completeness (`profile_status = complete`) where required by the OpenAPI specification.

## Role of Kafka

Kafka is used for asynchronous user creation across `auth-service` and `help-service`:

- `help-service` consumes `CreateProfile` commands from `profile-create-requests`.
- In a single transaction, it creates an empty profile (`profile_status = incomplete`) with the same `user_id` and writes a `ProfileCreated` reply to its `outbox` table with `partition = reply_partition`.
- A background `OutboxPublisher` sends `ProfileCreated` to the requested partition of `profile-created-replies` so the waiting `auth-service` instance can activate the account.

## Media Storage (S3)

Task photos and videos (up to 10 attachments per task) are stored in an S3-compatible object store. The database stores attachment metadata (`id`, `task_id`, `storage_key`, `media_type`, `size_bytes`) in `task_attachments`.

## help-service Database
```mermaid
erDiagram
    Profiles ||--o{ Tasks : authors
    Profiles ||--o{ TaskResponses : volunteers
    Tasks ||--o{ TaskAttachments : has
    Tasks ||--o{ TaskResponses : receives

    Profiles {
        uuid user_id PK "Shared user UUID from auth-service"
        text profile_status "incomplete, complete"
        text display_name "1..100 chars; required when complete"
        date birth_date "Required when complete"
        text contact "E.164 phone; required when complete"
        text bio "Optional; up to 1000 chars"
        timestamptz created_at "Creation timestamp"
        timestamptz updated_at "Last update timestamp"
    }

    Tasks {
        bigint id PK "Generated identity"
        uuid author_id FK "References profiles(user_id)"
        text title "Optional task title"
        text description "Required; up to 1000 chars"
        text location "Required"
        int volunteers_needed "Optional; >= 1"
        text offer "Optional offer in return"
        text status "open, in_progress, closed, completed"
        timestamptz search_deadline "Optional deadline; checked only in open"
        text close_reason "author_closed, search_expired; only when closed"
        text close_comment "Optional; up to 1000 chars; only when closed"
        timestamptz created_at "Creation timestamp"
        timestamptz updated_at "Last update timestamp"
    }

    TaskAttachments {
        uuid id PK "Attachment UUID"
        bigint task_id FK "References tasks(id) ON DELETE CASCADE"
        text storage_key UK "Object key in S3"
        text media_type "Actual MIME type"
        bigint size_bytes "File size in bytes; > 0"
        timestamptz created_at "Upload timestamp"
    }

    TaskResponses {
        bigint id PK "Generated identity"
        bigint task_id FK "References tasks(id) ON DELETE CASCADE"
        uuid volunteer_id FK "References profiles(user_id)"
        text status "pending, approved, rejected, withdrawn, cancelled"
        text decision_reason "Optional; up to 1000 chars"
        timestamptz created_at "Creation timestamp"
        timestamptz updated_at "Last update timestamp"
    }

    Outbox {
        uuid id PK "message_id; unchanged on retry"
        uuid user_id "User ID; no FK"
        varchar message_type "ProfileCreated"
        varchar topic "Kafka topic"
        int partition "Optional target Kafka partition (reply_partition)"
        jsonb payload "Message payload"
        varchar status "pending, published"
        timestamptz created_at "Creation timestamp"
        timestamptz published_at "Publish confirmation; NULL before sending"
        int attempt_count "Number of attempts; DEFAULT 0"
        timestamptz next_attempt_at "Next retry time; initially created_at"
        text last_error "Last send error; NULL allowed"
    }
```

### Configuration

All service settings are defined in `application.yml` and can be overridden via environment variables:

| Property | Environment Variable | Default Value | Purpose |
| --- | --- | --- | --- |
| `server.port` | `SERVER_PORT` | `8082` | HTTP port (`api-gateway` routes here) |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | — | PostgreSQL JDBC URL |
| `spring.datasource.username` | `SPRING_DATASOURCE_USERNAME` | — | PostgreSQL username |
| `spring.datasource.password` | `SPRING_DATASOURCE_PASSWORD` | — | PostgreSQL password |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka broker addresses |
| `app.kafka.create-profile-topic` | `KAFKA_CREATE_PROFILE_TOPIC` | `profile-create-requests` | Incoming `CreateProfile` commands from `auth-service` |
| `app.kafka.profile-created-topic` | `KAFKA_PROFILE_CREATED_TOPIC` | `profile-created-replies` | Outgoing `ProfileCreated` replies to `auth-service` |
| `app.kafka.help-group` | `KAFKA_HELP_GROUP` | `help-service` | Consumer group ID for reading `CreateProfile` |
| `app.storage.s3.endpoint` | `S3_ENDPOINT` | `http://localhost:9000` | S3-compatible storage endpoint |
| `app.storage.s3.region` | `S3_REGION` | `us-east-1` | S3 region |
| `app.storage.s3.bucket` | `S3_BUCKET` | `volunteer-help-media` | Bucket for task attachments |
| `app.storage.s3.public-base-url` | `S3_PUBLIC_BASE_URL` | `http://localhost:9000/volunteer-help-media` | Base URL for serving attachments |
