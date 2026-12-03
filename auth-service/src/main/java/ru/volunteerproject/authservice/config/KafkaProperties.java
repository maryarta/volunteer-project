package ru.volunteerproject.authservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.kafka")
public record KafkaProperties(String createProfileTopic,
                              String profileCreatedTopic,
                              String authGroup,
                              int replyPartition
                              ) {
}
