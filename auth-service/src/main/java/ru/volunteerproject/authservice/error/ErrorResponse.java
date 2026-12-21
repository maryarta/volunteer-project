package ru.volunteerproject.authservice.error;

public record ErrorResponse(
        String code,
        String message,
        String requestId
) {
}
