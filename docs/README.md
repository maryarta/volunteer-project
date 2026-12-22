**English** | [Русский](ru/README.md)

# Volunteer Finder Service
A service for quickly and easily creating requests for help and finding volunteers.

## Documentation
- [API Specification (OpenAPI)](openapi.yaml) — endpoint contracts

## How It Works
1. A user registers and fills out their profile.
2. They create a request describing the help needed, the location, and any additional details.
3. Volunteers respond to the request, and the author selects the participants.
4. Once the help has been provided, the author marks the request as completed.

### Planned Features
Recurring help, chat, and completion confirmation by volunteers.

## Service Architecture
The project consists of three services.

### API Gateway:
* Validates JWTs and injects internal headers with user information.
* Routes requests to the corresponding services.
* Limits request rates.

### Auth Service:
* Registers users.
* Authenticates users and issues access and refresh tokens.
* Refreshes tokens and revokes the current session on logout.

### Help Service:
* Manages user profiles.
* Handles creating, updating, and deleting help requests.
* Manages volunteer responses and request statuses.

Inter-service messaging is handled via Kafka.
![architecture_backend.png](architecture_backend.png)
