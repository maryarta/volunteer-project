package ru.volunteerproject.authservice.service;

import org.springframework.http.*;
import org.springframework.stereotype.Service;
import ru.volunteerproject.authservice.config.RefreshCookieProperties;

import java.time.Duration;
import java.time.Instant;

@Service
public class RefreshCookieService {
    private final RefreshCookieProperties properties;


    public RefreshCookieService(RefreshCookieProperties properties) {
        this.properties = properties;
    }

    public ResponseCookie buildRefreshCookie(
            String refreshToken,
            Instant now,
            Instant sessionExpiresAt
    ) {
        long maxAgeSeconds = Math.max(0, Duration.between(now, sessionExpiresAt).getSeconds());

        return ResponseCookie.from(properties.name(), refreshToken)
                .httpOnly(true)
                .secure(properties.secure())
                .sameSite(properties.sameSite())
                .path(properties.path())
                .maxAge(maxAgeSeconds)
                .build();
    }

    public ResponseCookie buildClearCookie() {
        return ResponseCookie.from(properties.name(), "")
                .httpOnly(true)
                .secure(properties.secure())
                .sameSite(properties.sameSite())
                .path(properties.path())
                .maxAge(0)
                .build();
    }
}
