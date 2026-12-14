package ru.volunteerproject.authservice.service;


import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class RefreshTokenServiceTest {

    private static final RefreshTokenService refreshTokenService = new RefreshTokenService();

    @Test
    void generateReturnsUniqueUrlSafeBase64Token() {
        String generatedToken = refreshTokenService.generate();

        // 32 bytes = 256 bits; unpadded Base64 encodes 6 bits/char -> ceil(256 / 6) = 43 chars
        assertThat(generatedToken)
                .hasSize(43)
                .matches("^[A-Za-z0-9_-]{43}$") // URL-safe Base64, no '=' padding
                .isNotEqualTo(refreshTokenService.generate());
    }

    @Test
    void hashReturnsDeterministicSha256Bytes() {
        byte[] hash1 = refreshTokenService.hash("token-1");
        byte[] hash1Again = refreshTokenService.hash("token-1");
        byte[] hash2 = refreshTokenService.hash("token-2");

        assertThat(hash1)
                .hasSize(32)
                .isEqualTo(hash1Again)
                .isNotEqualTo(hash2);
    }
}
