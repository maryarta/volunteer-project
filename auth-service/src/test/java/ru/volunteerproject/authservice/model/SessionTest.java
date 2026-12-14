package ru.volunteerproject.authservice.model;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class SessionTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    @Test
    public void isActiveAtChecksExpirationBoundary() {
        Instant createdAt = clock.instant();
        Instant expiresAt = createdAt.plus(Duration.ofDays(7));
        Session session = new Session(UUID.randomUUID(), "tokenHash", createdAt, expiresAt);

        assertThat(session.isActiveAt(createdAt.plus(Duration.ofDays(1)))).isTrue();
        assertThat(session.isActiveAt(expiresAt)).isFalse();
        assertThat(session.isActiveAt(expiresAt.plusSeconds(1))).isFalse();
    }

    @Test
    void rotateRefreshTokenUpdatesHashTimestampsAndExtendsExpiration() {
        Instant createdAt = clock.instant();
        Instant expiresAt = createdAt.plus(Duration.ofDays(7));
        Instant rotatedAt = createdAt.plus(Duration.ofDays(2));
        Instant requestedExpiresAt = rotatedAt.plus(Duration.ofDays(7)); // +9 days (under 28-day cap)
        Session session = new Session(UUID.randomUUID(), "tokenHash", createdAt, expiresAt);

        session.rotateRefreshToken("new-tokenHash", rotatedAt, requestedExpiresAt);

        assertThat(session.getRefreshTokenHash()).isEqualTo("new-tokenHash");
        assertThat(session.getRefreshedAt()).isEqualTo(rotatedAt);
        assertThat(session.getUpdatedAt()).isEqualTo(rotatedAt);
        assertThat(session.getExpiresAt()).isEqualTo(requestedExpiresAt);
    }

    @Test
    void rotateRefreshTokenCapsExpirationAt28DaysFromCreation() {
        Instant createdAt = clock.instant();
        Instant expiresAt = createdAt.plus(Duration.ofDays(7));
        Instant rotatedAt = createdAt.plus(Duration.ofDays(25));
        Session session = new Session(UUID.randomUUID(), "tokenHash", createdAt, expiresAt);

        session.rotateRefreshToken("new-tokenHash", rotatedAt, rotatedAt.plus(Duration.ofDays(7)));

        assertThat(session.getExpiresAt()).isEqualTo(createdAt.plus(Duration.ofDays(28)));
    }

    @Test
    public void revokeSetsTimestampsAndDeactivatesSession() {
        Instant createdAt = clock.instant();
        Instant expiresAt = createdAt.plus(Duration.ofDays(7));
        Instant revokedAt = createdAt.plus(Duration.ofHours(1));
        Session session = new Session(UUID.randomUUID(), "tokenHash", createdAt, expiresAt);

        session.revoke(revokedAt);

        assertThat(session.getRevokedAt()).isEqualTo(revokedAt);
        assertThat(session.getUpdatedAt()).isEqualTo(revokedAt);
        assertThat(session.isActiveAt(revokedAt)).isFalse();
        assertThat(session.isActiveAt(createdAt.plus(Duration.ofMinutes(30)))).isFalse();
    }
}
