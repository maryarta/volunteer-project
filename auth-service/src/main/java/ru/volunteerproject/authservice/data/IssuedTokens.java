package ru.volunteerproject.authservice.data;

import java.time.Instant;

public record IssuedTokens(
        String accessToken,
        Instant accessExpiresAt,
        String refreshToken,
        Instant sessionExpiresAt,
        Instant issuedAt
) {
    public AuthTokenResponse toBody() {
        return new AuthTokenResponse(accessToken, "Bearer", accessExpiresAt, sessionExpiresAt);
    }
}