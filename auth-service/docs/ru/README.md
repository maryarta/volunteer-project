[English](../README.md) | **Русский**

# Описание Auth Service
`auth-service` отвечает за регистрацию аккаунтов, вход по email и паролю, управление сессиями и выпуск JWT access / refresh токенов.

## Разделение данных пользователя между сервисами

Сущность пользователя разделена между двумя независимыми базами данных:

- **БД `auth-service`** хранит данные для аутентификации и сессий: `id` (UUID), `email`, `password_hash`, статус аккаунта (`pending_profile`, `active`, `registration_failed`) и таблицу `sessions`.
- **БД `help-service`** хранит бизнес-профиль пользователя.

Единый идентификатор `user_id` (UUID) генерируется один раз в `auth-service` и передается в `help-service`, чтобы оба сервиса ссылались на одного пользователя.

## Роль Kafka

Kafka используется для асинхронного создания пользователя в `auth-service` и `help-service`:

- При регистрации `auth-service` в одной транзакции сохраняет аккаунт (`pending_profile`) и записывает команду `CreateProfile` в таблицу `outbox`, фоновый `OutboxPublisher` отправляет ее в топик `profile-create-requests` (ключ — `user_id`).
- `auth-service` читает ответы `ProfileCreated` из своей партиции топика `profile-created-replies`, переводит аккаунт в `active` и завершает ожидающий запрос регистрации, если он еще открыт.

## Сценарий создания пользователя

1. Клиент отправляет `POST /api/v1/auth/register` с `email` и `password` в `auth-service`.
2. `auth-service` назначает `user_id`, сохраняет аккаунт со статусом `pending_profile` и исходящую команду `CreateProfile` в таблицу `outbox`. HTTP-запрос переводится в неблокирующее ожидание (`DeferredResult`).
3. Фоновый `OutboxPublisher` отправляет `CreateProfile` в Kafka.
4. `help-service` получает `CreateProfile` и создает пустой профиль (`profile_status = incomplete`) с тем же `user_id` и записывает ответ `ProfileCreated` в свой `outbox`, после чего публикует его в Kafka.
5. `auth-service` получает `ProfileCreated` и переводит аккаунт из `pending_profile` в `active`.
6. Если исходный HTTP-запрос еще ожидает ответ, `auth-service` создает сессию и возвращает `201 Created` с токенами. Если время ожидания уже истекло, клиенту возвращается `503 REGISTRATION_PENDING` без токенов, но фоновая активация завершается и пользователь может выполнить обычный `login`.
7. Заполнение полей профиля выполняется позже напрямую в `help-service` уже с выданным access-токеном.

## База данных auth-service
```mermaid
erDiagram
    Users ||..o{ Sessions : has
    Users {
        uuid id PK "Идентификатор пользователя"
        text email UK "Email для входа; NOT NULL"
        text password_hash "Хеш пароля; NOT NULL"
        text status "pending_profile, active, registration_failed"
    }

    Sessions {
        uuid session_id PK
        uuid user_id FK
        text refresh_token_hash "Хеш текущего refresh-токена"
        timestamptz created_at "Дата создания сессии"
        timestamptz updated_at "Дата изменения сессии"
        timestamptz refreshed_at "Последнее успешное обновление токенов"
        timestamptz expires_at "Срок действия refresh-токена"
        timestamptz revoked_at "Дата отзыва; NULL — не отозвана"
    }

    Outbox {
        uuid id PK "message_id; неизменный при повторной отправке"
        uuid user_id "ID пользователя; без FK"
        varchar message_type "CreateProfile"
        varchar topic "Топик Kafka"
        jsonb payload "Данные сообщения"
        varchar status "pending, published"
        timestamptz created_at "Дата создания"
        timestamptz published_at "Подтверждение публикации; NULL до отправки"
        int attempt_count "Количество попыток; DEFAULT 0"
        timestamptz next_attempt_at "Следующая попытка; изначально created_at"
        text last_error "Последняя ошибка отправки; NULL допустим"
    }
```

### Работа с веб-клиентом
- **Токены:** `accessToken` (JWT) возвращается в JSON, хранится в памяти JS и передается в заголовке `Authorization: Bearer <token>`. `refreshToken` передается только через `HttpOnly` cookie (`Set-Cookie` / `Cookie`) с заголовком ответа `Cache-Control: no-store`.
- **Защита и конфиг:** эндпоинты `/api/v1/auth/**` проверяют заголовок `Origin` по списку `allowed-origins` (`403` при несовпадении). Параметры cookie (`name`, `path=/api/v1/auth`, `secure=true`, `same-site=Strict`) и `allowed-origins` задаются в `application.yml` и переопределяются через переменные окружения.
- **Размещение фронтенда:** по умолчанию настроен один origin (`SameSite=Strict`, без CORS на `api-gateway`). Для другого домена достаточно обновить `AUTH_ALLOWED_ORIGINS` (при необходимости `REFRESH_COOKIE_SAME_SITE` / `REFRESH_COOKIE_SECURE`) и включить CORS на `api-gateway`.

### Конфигурация Kafka

Параметры подключения к Kafka и имена топиков задаются в `application.yml` и могут переопределяться через переменные окружения:

| Свойство | Переменная окружения | Значение по умолчанию | Назначение |
| --- | --- | --- | --- |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Адреса брокеров Kafka |
| `app.kafka.create-profile-topic` | `KAFKA_CREATE_PROFILE_TOPIC` | `profile-create-requests` | Топик исходящих команд `CreateProfile` в `help-service` |
| `app.kafka.profile-created-topic` | `KAFKA_PROFILE_CREATED_TOPIC` | `profile-created-replies` | Топик входящих ответов `ProfileCreated` от `help-service` |
| `app.kafka.auth-group` | `KAFKA_AUTH_GROUP` | `auth-service` | Идентификатор consumer-группы для чтения `ProfileCreated` |
| `app.kafka.reply-partition` | `KAFKA_REPLY_PARTITION` | `0` | Партиция топика ответов, закрепленная за текущим инстансом `auth-service` |

**Особенности настройки:**
- **Продюсер (`OutboxPublisher`):** отправляет JSON-сообщения как строки (`StringSerializer`) с ключом `user_id`, `acks=all` и `enable.idempotence=true` из таблицы `outbox`.
- **Консьюмер (`ProfileCreatedListener`):** читает `ProfileCreated` через `JsonDeserializer` с `spring.json.use.type.headers=false` и типом `ProfileCreated`; `auto-offset-reset=earliest` предотвращает потерю событий при первом запуске группы.
- **Партиция ответов (`reply-partition`):** передается в `CreateProfile`, чтобы `help-service` публиковал `ProfileCreated` в партицию того инстанса `auth-service`, который держит открытый `DeferredResult`.