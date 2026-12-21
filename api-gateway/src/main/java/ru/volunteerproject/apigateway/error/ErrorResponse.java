package ru.volunteerproject.apigateway.error;

public record ErrorResponse(
        String code,
        String message,
        String requestId
) {
}
