package ru.volunteerproject.authservice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import ru.volunteerproject.authservice.config.JwtConfiguration;
import ru.volunteerproject.authservice.config.JwtProperties;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class JwtServiceTest {

    private JwtService jwtService;
    private NimbusJwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties(
                "volunteer-app",
                "volunteer-api",
                Duration.ofMinutes(15),
                "auth-2026-01"
        );
        // 32 bytes (256 bits) for HS256
        byte[] rawSecret = new byte[32];
        Arrays.fill(rawSecret, (byte) 1);
        SecretKey secretKey = new SecretKeySpec(rawSecret, "HmacSHA256");

        JwtEncoder encoder = new JwtConfiguration().jwtEncoder(secretKey, properties);
        jwtService = new JwtService(encoder, properties);

        jwtDecoder = NimbusJwtDecoder.withSecretKey(secretKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        jwtDecoder.setJwtValidator(token -> OAuth2TokenValidatorResult.success());
    }

    @Test
    void issueAccessTokenSetsAllHeadersAndClaims() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Instant issuedAt = Instant.parse("2026-05-01T10:00:00Z");
        Instant sessionExpiresAt = issuedAt.plus(Duration.ofDays(7));

        Jwt issued = jwtService.issueAccessToken(userId, sessionId, sessionExpiresAt, issuedAt);
        Jwt decoded = jwtDecoder.decode(issued.getTokenValue());

        // Headers
        assertThat(decoded.getHeaders().get("alg")).isEqualTo("HS256");
        assertThat(decoded.getHeaders().get("typ")).isEqualTo("JWT");
        assertThat(decoded.getHeaders().get("kid")).isEqualTo("auth-2026-01");

        // Claims
        assertThat(decoded.getClaimAsString("iss")).isEqualTo("volunteer-app");
        assertThat(decoded.getAudience()).containsExactly("volunteer-api");
        assertThat(decoded.getSubject()).isEqualTo(userId.toString());
        assertThat(decoded.getClaimAsString("sid")).isEqualTo(sessionId.toString());
        assertThat(decoded.getIssuedAt()).isEqualTo(issuedAt);
        assertThat(decoded.getExpiresAt()).isEqualTo(issuedAt.plus(Duration.ofMinutes(15)));
        assertThat(decoded.getId()).isNotNull();
        assertThatCode(() -> UUID.fromString(decoded.getId())).doesNotThrowAnyException();
    }

    @Test
    void issueAccessTokenCapsExpiresAtSessionExpiration(){
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Instant issuedAt = Instant.parse("2026-05-01T10:00:00Z");
        Instant sessionExpiresAt = issuedAt.plus(Duration.ofMinutes(14));

        Jwt issued = jwtService.issueAccessToken(userId, sessionId, sessionExpiresAt, issuedAt);
        Jwt decoded = jwtDecoder.decode(issued.getTokenValue());

        assertThat(decoded.getExpiresAt()).isEqualTo(sessionExpiresAt);
    }

    @Test
    void issueAccessTokenGeneratesDistinctJtiForIdenticalInputs() {
        // Every access token must carry a unique jti (UUID) even when issued for the same
        // user, session, and timestamp so individual tokens remain distinguishable in logs/auditing.
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Instant issuedAt = Instant.parse("2026-05-01T10:00:00Z");
        Instant sessionExpiresAt = issuedAt.plus(Duration.ofDays(7));

        Jwt first = jwtDecoder.decode(jwtService.issueAccessToken(userId, sessionId, sessionExpiresAt, issuedAt).getTokenValue());
        Jwt second = jwtDecoder.decode(jwtService.issueAccessToken(userId, sessionId, sessionExpiresAt, issuedAt).getTokenValue());

        assertThat(first.getId()).isNotBlank();
        assertThat(second.getId()).isNotBlank();
        assertThat(first.getId()).isNotEqualTo(second.getId());
    }

}
