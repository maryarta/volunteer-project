package ru.volunteerproject.authservice.data;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/** Ответ Help Service о создании профиля; userId совпадает с ID пользователя Auth. */
public record ProfileCreated(
        @JsonProperty("message_id") UUID messageId,
        @JsonProperty("user_id") UUID userId
) {
    // Совместимость с существующим вызовом в ProfileCreatedListener.
    public UUID getUserId() {
        return userId;
    }
}
