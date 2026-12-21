package ru.volunteerproject.authservice.error;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import ru.volunteerproject.authservice.logging.RequestLoggingFilter;
import ru.volunteerproject.authservice.service.RefreshCookieService;

import java.util.UUID;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private final RefreshCookieService refreshCookieService;

    public GlobalExceptionHandler (RefreshCookieService refreshCookieService){
        this.refreshCookieService = refreshCookieService;
    }

    @ExceptionHandler(InvalidRefreshTokenException.class)
    ResponseEntity<ErrorResponse> handleInvalidRefreshToken(HttpServletRequest request) {
        String requestId = requestId(request);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(REQUEST_ID_HEADER, requestId);

        if (request.getRequestURI().endsWith("/logout")) {
            response.header(
                    HttpHeaders.SET_COOKIE,
                    refreshCookieService.buildClearCookie().toString()
            );
        }

        return response.body(new ErrorResponse(
                "INVALID_REFRESH_TOKEN",
                "Сессия недействительна",
                requestId
        ));
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    ResponseEntity<ErrorResponse> handleInvalidCredentials(HttpServletRequest request) {
        return errorResponse(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Неверный email или пароль", requestId(request));
    }

    @ExceptionHandler(EmailAlreadyExistsException.class)
    ResponseEntity<ErrorResponse> handleEmailExists(HttpServletRequest request) {
        return errorResponse(HttpStatus.CONFLICT, "EMAIL_ALREADY_EXISTS", "Email уже занят", requestId(request));
    }

    @ExceptionHandler(AccountNotActiveException.class)
    ResponseEntity<ErrorResponse> handleAccountNotActive(HttpServletRequest request) {
        return errorResponse(HttpStatus.CONFLICT, "ACCOUNT_NOT_ACTIVE", "Аккаунт ещё не активирован", requestId(request));
    }

    @ExceptionHandler(RegistrationPendingException.class)
    ResponseEntity<ErrorResponse> handleRegistrationPending(HttpServletRequest request) {
        return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, "REGISTRATION_PENDING", "Регистрация ещё обрабатывается", requestId(request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> handleValidation(
            MethodArgumentNotValidException exception,
            HttpServletRequest request
    ) {
        String invalidFields = exception.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .collect(Collectors.joining(", "));
        String message = invalidFields.isEmpty()
                ? "Некорректные данные запроса"
                : "Некорректные поля: " + invalidFields;
        return errorResponse(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                message,
                requestId(request)
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> handleUnreadableBody(HttpServletRequest request) {
        return errorResponse(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Некорректное или пустое тело запроса (ожидается JSON)",
                requestId(request)
        );
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorResponse> handleUnsupportedMediaType(HttpServletRequest request) {
        return errorResponse(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "UNSUPPORTED_MEDIA_TYPE",
                "Неподдерживаемый Content-Type",
                requestId(request)
        );
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorResponse> handleNotFound(HttpServletRequest request) {
        return errorResponse(
                HttpStatus.NOT_FOUND,
                "NOT_FOUND",
                "Маршрут не найден",
                requestId(request)
        );
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> handleMethodNotAllowed(HttpServletRequest request) {
        return errorResponse(
                HttpStatus.METHOD_NOT_ALLOWED,
                "METHOD_NOT_ALLOWED",
                "Метод не поддерживается",
                requestId(request)
        );
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> handleUnexpected(
            Exception exception,
            HttpServletRequest request
    ) {
        String requestId = requestId(request);
        String causeType = exception.getCause() == null
                ? "none"
                : exception.getCause().getClass().getName();
        LOGGER.error(
                "auth_request_failed path={} requestId={} exceptionType={} causeType={}",
                request.getRequestURI(),
                requestId,
                exception.getClass().getName(),
                causeType
        );
        return errorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "Что-то пошло не так, попробуйте ещё раз",
                requestId
        );
    }

    private ResponseEntity<ErrorResponse> errorResponse(
            HttpStatus status,
            String code,
            String message,
            String requestId
    ) {
        return ResponseEntity.status(status)
                .header(REQUEST_ID_HEADER, requestId)
                .body(new ErrorResponse(code, message, requestId));
    }

    private String requestId(HttpServletRequest request) {
        Object requestAttribute = request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE);
        if (requestAttribute instanceof String requestId && !requestId.isBlank()) {
            return requestId;
        }
        String requestId = request.getHeader(REQUEST_ID_HEADER);
        return requestId == null || requestId.isBlank()
                ? UUID.randomUUID().toString()
                : requestId;
    }
}
