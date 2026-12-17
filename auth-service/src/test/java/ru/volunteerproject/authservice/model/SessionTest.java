package ru.volunteerproject.authservice.model;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SessionTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant CREATED_AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant EXPIRES_AT = CREATED_AT.plus(Duration.ofDays(7));
    private static final Instant MAX_EXPIRES_AT = CREATED_AT.plus(Duration.ofDays(28));

    private Session session() {
        return new Session(USER_ID, "tokenHash", CREATED_AT, EXPIRES_AT);
    }

    @Test
    void constructorInitializesTimestampsAndActiveState() {
        Session session = session();

        assertThat(session.getUserId()).isEqualTo(USER_ID);
        assertThat(session.getRefreshTokenHash()).isEqualTo("tokenHash");
        assertThat(session.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(session.getUpdatedAt()).isEqualTo(CREATED_AT);
        assertThat(session.getRefreshedAt()).isEqualTo(CREATED_AT);
        assertThat(session.getExpiresAt()).isEqualTo(EXPIRES_AT);
        assertThat(session.getRevokedAt()).isNull();
    }

    @Test
    void isActiveAtChecksExpirationBoundary() {
        Session session = session();

        assertThat(session.isActiveAt(CREATED_AT.plus(Duration.ofDays(1)))).isTrue();
        assertThat(session.isActiveAt(EXPIRES_AT)).isFalse();
        assertThat(session.isActiveAt(EXPIRES_AT.plusSeconds(1))).isFalse();
    }

    @Test
    void rotateRefreshTokenUpdatesHashTimestampsAndExtendsExpiration() {
        Session session = session();
        Instant rotatedAt = CREATED_AT.plus(Duration.ofDays(2));
        Instant requestedExpiresAt = rotatedAt.plus(Duration.ofDays(7));

        session.rotateRefreshToken("new-tokenHash", rotatedAt, requestedExpiresAt);

        assertThat(session.getRefreshTokenHash()).isEqualTo("new-tokenHash");
        assertThat(session.getRefreshedAt()).isEqualTo(rotatedAt);
        assertThat(session.getUpdatedAt()).isEqualTo(rotatedAt);
        assertThat(session.getExpiresAt()).isEqualTo(requestedExpiresAt);
        assertThat(session.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(session.getRevokedAt()).isNull();
    }

    @Test
    void rotateRefreshTokenAllowsExact28DayBoundary() {
        Session session = session();
        Instant rotatedAt = CREATED_AT.plus(Duration.ofDays(21));

        session.rotateRefreshToken("new-tokenHash", rotatedAt, MAX_EXPIRES_AT);

        assertThat(session.getExpiresAt()).isEqualTo(MAX_EXPIRES_AT);
        assertThat(session.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(session.getRevokedAt()).isNull();
    }

    @Test
    void rotateRefreshTokenCapsExpirationAt28DaysFromCreation() {
        Session session = session();
        Instant rotatedAt = CREATED_AT.plus(Duration.ofDays(25));

        session.rotateRefreshToken("new-tokenHash", rotatedAt, rotatedAt.plus(Duration.ofDays(7)));

        assertThat(session.getExpiresAt()).isEqualTo(MAX_EXPIRES_AT);
        assertThat(session.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(session.getRevokedAt()).isNull();
    }

    @Test
    void revokeSetsTimestampsAndDeactivatesSession() {
        Session session = session();
        Instant revokedAt = CREATED_AT.plus(Duration.ofHours(1));

        session.revoke(revokedAt);

        assertThat(session.getRevokedAt()).isEqualTo(revokedAt);
        assertThat(session.getUpdatedAt()).isEqualTo(revokedAt);
        assertThat(session.isActiveAt(revokedAt)).isFalse();
        assertThat(session.isActiveAt(CREATED_AT.plus(Duration.ofMinutes(30)))).isFalse();
    }
}
