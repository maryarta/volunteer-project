package ru.volunteerproject.authservice.data;

import java.time.Instant;

public record AuthTokenResponse(
        String accessToken,
        String tokenType,
        Instant accessExpiresAt,
        Instant sessionExpiresAt
) {}
