package ru.volunteerproject.authservice.config;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtConfigurationTest {

    @Test
    void invalidJwtLengthThrowsIllegalArgument() {
        byte[] rawSecret = new byte[31];
        Arrays.fill(rawSecret, (byte) 1);
        String encodedSecret = Base64.getEncoder().encodeToString(rawSecret);

        assertThatThrownBy(() -> new JwtConfiguration().jwtSecretKey(encodedSecret))
                .isInstanceOf(IllegalArgumentException.class);
    }
}