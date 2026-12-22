[English](../README.md) | **Русский**

# Описание Help Service
`help-service` отвечает за профили пользователей, заявки о помощи (задачи), медиавложения и отклики волонтеров.

## Аутентификация и идентификация пользователя

Внешние запросы поступают в `help-service` через `api-gateway` (запросы без валидного токена на защищённые эндпоинты `help-service` не доходят):

- `api-gateway` проверяет JWT access-токен, удаляет `Authorization` и клиентский `X-User-Id` и подставляет доверенный заголовок `X-User-Id` с UUID пользователя из токена.
- `help-service` использует `X-User-Id` для определения пользователя, проверки прав доступа и заполненности профиля (`profile_status = complete`) там, где это требуется по OpenAPI-спецификации.

## Роль Kafka

Kafka используется для асинхронного создания пользователя в `auth-service` и `help-service`:

- `help-service` читает команды `CreateProfile` из топика `profile-create-requests`.
- В одной транзакции создает пустой профиль (`profile_status = incomplete`) с тем же `user_id` и записывает ответ `ProfileCreated` в таблицу `outbox` с указанием `partition = reply_partition`.
- Фоновый `OutboxPublisher` отправляет `ProfileCreated` в нужную партицию топика `profile-created-replies`, чтобы ожидающий инстанс `auth-service` активировал аккаунт.

## Хранение медиафайлов (S3)

Фотографии и видео к задачам (до 10 файлов на задачу) хранятся в S3-совместимом хранилище. Метаданные вложений (`id`, `task_id`, `storage_key`, `media_type`, `size_bytes`) хранятся в таблице `task_attachments`.

## База данных help-service
```mermaid
erDiagram
    Profiles ||--o{ Tasks : authors
    Profiles ||--o{ TaskResponses : volunteers
    Tasks ||--o{ TaskAttachments : has
    Tasks ||--o{ TaskResponses : receives

    Profiles {
        uuid user_id PK "Общий UUID пользователя из auth-service"
        text profile_status "incomplete, complete"
        text display_name "1..100 символов; обязательно при complete"
        date birth_date "Обязательно при complete"
        text contact "Телефон в формате E.164; обязательно при complete"
        text bio "Опционально; до 1000 символов"
        timestamptz created_at "Время создания"
        timestamptz updated_at "Время обновления"
    }

    Tasks {
        bigint id PK "Автоинкрементный идентификатор"
        uuid author_id FK "Ссылка на profiles(user_id)"
        text title "Опциональный заголовок"
        text description "Обязательно; до 1000 символов"
        text location "Обязательно"
        int volunteers_needed "Опционально; >= 1"
        text offer "Опциональная благодарность"
        text status "open, in_progress, closed, completed"
        timestamptz search_deadline "Опциональный дедлайн поиска; действует только в open"
        text close_reason "author_closed, search_expired; только при closed"
        text close_comment "Опционально; до 1000 символов; только при closed"
        timestamptz created_at "Время создания"
        timestamptz updated_at "Время обновления"
    }

    TaskAttachments {
        uuid id PK "UUID вложения"
        bigint task_id FK "Ссылка на tasks(id) ON DELETE CASCADE"
        text storage_key UK "Ключ объекта в S3"
        text media_type "Фактический MIME-тип"
        bigint size_bytes "Размер файла в байтах; > 0"
        timestamptz created_at "Время загрузки"
    }

    TaskResponses {
        bigint id PK "Автоинкрементный идентификатор"
        bigint task_id FK "Ссылка на tasks(id) ON DELETE CASCADE"
        uuid volunteer_id FK "Ссылка на profiles(user_id)"
        text status "pending, approved, rejected, withdrawn, cancelled"
        text decision_reason "Опционально; до 1000 символов"
        timestamptz created_at "Время создания"
        timestamptz updated_at "Время обновления"
    }

    Outbox {
        uuid id PK "message_id; не меняется при ретраях"
        uuid user_id "ID пользователя; без FK"
        varchar message_type "ProfileCreated"
        varchar topic "Топик Kafka"
        int partition "Опциональная целевая партиция Kafka (reply_partition)"
        jsonb payload "Тело сообщения"
        varchar status "pending, published"
        timestamptz created_at "Время создания"
        timestamptz published_at "Время подтверждения отправки; NULL до отправки"
        int attempt_count "Число попыток; DEFAULT 0"
        timestamptz next_attempt_at "Время следующей попытки; изначально created_at"
        text last_error "Последняя ошибка отправки; допускается NULL"
    }
```

### Конфигурация

Настройки сервиса задаются в `application.yml` и переопределяются через переменные окружения:

| Свойство | Переменная окружения | Значение по умолчанию | Назначение |
| --- | --- | --- | --- |
| `server.port` | `SERVER_PORT` | `8082` | HTTP-порт (маршрутизация из `api-gateway`) |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | — | JDBC URL базы PostgreSQL |
| `spring.datasource.username` | `SPRING_DATASOURCE_USERNAME` | — | Пользователь PostgreSQL |
| `spring.datasource.password` | `SPRING_DATASOURCE_PASSWORD` | — | Пароль PostgreSQL |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Адреса брокеров Kafka |
| `app.kafka.create-profile-topic` | `KAFKA_CREATE_PROFILE_TOPIC` | `profile-create-requests` | Входящие команды `CreateProfile` от `auth-service` |
| `app.kafka.profile-created-topic` | `KAFKA_PROFILE_CREATED_TOPIC` | `profile-created-replies` | Исходящие ответы `ProfileCreated` для `auth-service` |
| `app.kafka.help-group` | `KAFKA_HELP_GROUP` | `help-service` | Consumer group для чтения `CreateProfile` |
| `app.storage.s3.endpoint` | `S3_ENDPOINT` | `http://localhost:9000` | Адрес S3-совместимого хранилища |
| `app.storage.s3.region` | `S3_REGION` | `us-east-1` | Регион S3 |
| `app.storage.s3.bucket` | `S3_BUCKET` | `volunteer-help-media` | Бакет для вложений к задачам |
| `app.storage.s3.public-base-url` | `S3_PUBLIC_BASE_URL` | `http://localhost:9000/volunteer-help-media` | Базовый URL для доступа к файлам |
