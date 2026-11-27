package ru.volunteerproject.authservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "security.session")
public record SessionProperties(Duration ttl) {}
