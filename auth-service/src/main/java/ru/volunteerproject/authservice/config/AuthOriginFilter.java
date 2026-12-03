package ru.volunteerproject.authservice.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.volunteerproject.authservice.error.ErrorResponse;
import ru.volunteerproject.authservice.logging.RequestLoggingFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class AuthOriginFilter extends OncePerRequestFilter {

    private final Set<String> allowedOrigins;
    private final ObjectMapper objectMapper;

    public AuthOriginFilter(AuthOriginProperties properties, ObjectMapper objectMapper) {
        this.allowedOrigins = properties.allowedOrigins() == null
                ? Set.of()
                : properties.allowedOrigins().stream()
                .map(AuthOriginFilter::normalize)
                .collect(Collectors.toUnmodifiableSet());
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/v1/auth/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);

        if (origin == null || origin.isBlank() || !allowedOrigins.contains(normalize(origin))) {
            String requestId = resolveRequestId(request);
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setHeader(RequestLoggingFilter.REQUEST_ID_HEADER, requestId);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(
                    response.getWriter(),
                    new ErrorResponse("ORIGIN_NOT_ALLOWED", "Origin запроса не разрешен", requestId)
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String resolveRequestId(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE);
        if (attr instanceof String id && !id.isBlank()) {
            return id;
        }
        String header = request.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        return (header == null || header.isBlank()) ? UUID.randomUUID().toString() : header;
    }

    private static String normalize(String origin) {
        String trimmed = origin.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
