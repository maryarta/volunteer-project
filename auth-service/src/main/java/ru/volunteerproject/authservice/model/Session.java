package ru.volunteerproject.authservice.model;

import jakarta.persistence.*;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sessions")
public class Session {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "session_id")
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(
            name = "refresh_token_hash",
            nullable = false,
            columnDefinition = "text"
    )
    private String refreshTokenHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "refreshed_at", nullable = false)
    private Instant refreshedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected Session() {
    }

    public Session(
            UUID userId,
            String refreshTokenHash,
            Instant createdAt,
            Instant expiresAt
    ) {
        this(null, userId, refreshTokenHash, createdAt, expiresAt);
    }

    public Session(
            UUID id,
            UUID userId,
            String refreshTokenHash,
            Instant createdAt,
            Instant expiresAt
    ) {
        this.id = id;
        this.userId = userId;
        this.refreshTokenHash = refreshTokenHash;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
        this.refreshedAt = createdAt;
        this.expiresAt = expiresAt;
        this.revokedAt = null;
    }


    public void revoke(Instant revokedAt) {
        this.revokedAt = revokedAt;
        this.updatedAt = revokedAt;
    }

    public boolean isActiveAt(Instant time) {
        return revokedAt == null && expiresAt.isAfter(time);
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getRefreshTokenHash() {
        return refreshTokenHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getRefreshedAt() {
        return refreshedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void rotateRefreshToken(String newRefreshTokenHash, Instant now, Instant requestedExpiresAt) {
        Instant maxExpiresAt = createdAt.plus(Duration.ofDays(28));

        this.refreshTokenHash = newRefreshTokenHash;
        this.refreshedAt = now;
        this.updatedAt = now;
        this.expiresAt = requestedExpiresAt.isAfter(maxExpiresAt)
                ? maxExpiresAt
                : requestedExpiresAt;
    }
}
