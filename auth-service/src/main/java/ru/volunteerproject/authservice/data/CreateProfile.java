package ru.volunteerproject.authservice.data;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

public record CreateProfile (
        @JsonProperty("message_id") UUID messageId,
        @JsonProperty("user_id") UUID userId,
        @JsonProperty("reply_partition") int replyPartition
){}
