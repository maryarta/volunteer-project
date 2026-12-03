package ru.volunteerproject.authservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "security.cookie")
public record RefreshCookieProperties(
        String name,
        String path,
        boolean secure,
        String sameSite
) {}