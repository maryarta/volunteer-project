package ru.volunteerproject.authservice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;
import ru.volunteerproject.authservice.config.RefreshCookieProperties;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshCookieServiceTest {

    private RefreshCookieService refreshCookieService;

    @BeforeEach
    void setUp() {
        RefreshCookieProperties properties = new RefreshCookieProperties(
                "refreshToken",
                "/api/v1/auth",
                true,
                "Strict"
        );
        refreshCookieService = new RefreshCookieService(properties);
    }

    @Test
    void buildRefreshCookieSetsAllAttributesAndMaxAge() {
        Instant now = Instant.parse("2026-05-01T10:00:00Z");
        Instant sessionExpiresAt = now.plus(Duration.ofDays(7));

        ResponseCookie cookie = refreshCookieService.buildRefreshCookie(
                "raw-refresh-token",
                now,
                sessionExpiresAt
        );

        assertThat(cookie.getName()).isEqualTo("refreshToken");
        assertThat(cookie.getValue()).isEqualTo("raw-refresh-token");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7));
    }

    @Test
    void buildRefreshCookieClampsMaxAgeToZeroWhenSessionExpiresInPast() {
        Instant now = Instant.parse("2026-05-01T10:00:00Z");
        Instant sessionExpiresAt = now.minusSeconds(30);

        ResponseCookie cookie = refreshCookieService.buildRefreshCookie(
                "raw-refresh-token",
                now,
                sessionExpiresAt
        );

        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
    }

    @Test
    void buildRefreshCookieUsesConfiguredProperties() {
        RefreshCookieService customService = new RefreshCookieService(
                new RefreshCookieProperties("customRefresh", "/auth", false, "Lax")
        );
        Instant now = Instant.parse("2026-05-01T10:00:00Z");

        ResponseCookie cookie = customService.buildRefreshCookie("token", now, now.plusSeconds(60));

        assertThat(cookie.getName()).isEqualTo("customRefresh");
        assertThat(cookie.getPath()).isEqualTo("/auth");
        assertThat(cookie.isSecure()).isFalse();
        assertThat(cookie.getSameSite()).isEqualTo("Lax");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void buildClearCookieSetsEmptyValueAndZeroMaxAgeWithMatchingAttributes() {
        ResponseCookie cookie = refreshCookieService.buildClearCookie();

        assertThat(cookie.getName()).isEqualTo("refreshToken");
        assertThat(cookie.getValue()).isEmpty();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
    }
}
