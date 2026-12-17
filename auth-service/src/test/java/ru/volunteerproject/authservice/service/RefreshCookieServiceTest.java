package ru.volunteerproject.authservice.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseCookie;
import ru.volunteerproject.authservice.config.RefreshCookieProperties;

import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshCookieServiceTest {

    private static final Instant NOW = Instant.parse("2026-05-01T10:00:00Z");
    private static final RefreshCookieProperties DEFAULT_PROPERTIES =
            new RefreshCookieProperties("refreshToken", "/api/v1/auth", true, "Strict");

    private static Stream<RefreshCookieProperties> cookieProperties() {
        return Stream.of(
                DEFAULT_PROPERTIES,
                new RefreshCookieProperties("customRefresh", "/auth", false, "Lax")
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {-30, 0})
    void buildRefreshCookieClampsMaxAgeToZeroWhenSessionIsNotInFuture(long offsetSeconds) {
        RefreshCookieService service = new RefreshCookieService(DEFAULT_PROPERTIES);

        ResponseCookie cookie = service.buildRefreshCookie(
                "raw-refresh-token",
                NOW,
                NOW.plusSeconds(offsetSeconds)
        );

        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
    }

    @ParameterizedTest
    @MethodSource("cookieProperties")
    void buildRefreshCookieUsesConfiguredPropertiesAndMaxAge(RefreshCookieProperties properties) {
        RefreshCookieService service = new RefreshCookieService(properties);

        ResponseCookie cookie = service.buildRefreshCookie(
                "raw-refresh-token",
                NOW,
                NOW.plus(Duration.ofDays(7))
        );

        assertThat(cookie.getName()).isEqualTo(properties.name());
        assertThat(cookie.getValue()).isEqualTo("raw-refresh-token");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isEqualTo(properties.secure());
        assertThat(cookie.getSameSite()).isEqualTo(properties.sameSite());
        assertThat(cookie.getPath()).isEqualTo(properties.path());
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7));
    }

    @ParameterizedTest
    @MethodSource("cookieProperties")
    void buildClearCookieUsesConfiguredPropertiesWithEmptyValueAndZeroMaxAge(RefreshCookieProperties properties) {
        RefreshCookieService service = new RefreshCookieService(properties);
        ResponseCookie cookie = service.buildClearCookie();

        assertThat(cookie.getName()).isEqualTo(properties.name());
        assertThat(cookie.getValue()).isEmpty();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isEqualTo(properties.secure());
        assertThat(cookie.getSameSite()).isEqualTo(properties.sameSite());
        assertThat(cookie.getPath()).isEqualTo(properties.path());
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
    }
}
