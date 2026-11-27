package ru.volunteerproject.authservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "security.origin")
public record AuthOriginProperties(
        List<String> allowedOrigins
) {}