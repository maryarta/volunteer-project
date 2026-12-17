package ru.volunteerproject.authservice.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import ru.volunteerproject.authservice.error.ErrorResponse;
import ru.volunteerproject.authservice.logging.RequestLoggingFilter;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class AuthOriginFilterTest {

    private static final String ALLOWED_ORIGIN = "http://localhost:8080";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AuthOriginFilter filter;
    private MockHttpServletResponse response;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        filter = new AuthOriginFilter(new AuthOriginProperties(List.of(ALLOWED_ORIGIN)), objectMapper);
        response = new MockHttpServletResponse();
        filterChain = mock(FilterChain.class);
    }

    @Test
    void skipsNonAuthPathsWithoutCheckingOrigin() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    void allowsConfiguredOrigin() throws Exception {
        MockHttpServletRequest request = postAuth("/api/v1/auth/login", ALLOWED_ORIGIN);

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"  http://localhost:8080  ", "https://app.example.com/"})
    void allowsOriginAfterTrimAndTrailingSlashNormalization(String requestOrigin) throws Exception {
        AuthOriginFilter customFilter = new AuthOriginFilter(new AuthOriginProperties(List.of("  http://localhost:8080/ ", "https://app.example.com")), objectMapper);
        MockHttpServletRequest request = postAuth("/api/v1/auth/login", requestOrigin);

        customFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void rejectsMissingOriginWith403JsonErrorAndGeneratedRequestId() throws Exception {
        MockHttpServletRequest request = postAuth("/api/v1/auth/login", null);

        filter.doFilter(request, response, filterChain);

        verifyNoInteractions(filterChain);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.getCharacterEncoding()).isEqualTo(StandardCharsets.UTF_8.name());

        String requestId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(requestId).isNotBlank();
        assertThat(UUID.fromString(requestId)).isNotNull();
        ErrorResponse body = objectMapper.readValue(response.getContentAsString(StandardCharsets.UTF_8), ErrorResponse.class);
        assertThat(body).isEqualTo(
                new ErrorResponse("ORIGIN_NOT_ALLOWED", "Origin запроса не разрешен", requestId)
        );
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "https://evil.example"})
    void rejectsInvalidOrDisallowedOrigin(String origin) throws Exception {
        filter.doFilter(postAuth("/api/v1/auth/login", origin), response, filterChain);

        verifyNoInteractions(filterChain);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @ParameterizedTest
    @NullAndEmptySource
    void rejectsOriginWhenNoAllowedOriginsConfigured(List<String> allowedOrigins) throws Exception {
        AuthOriginFilter customFilter = new AuthOriginFilter(new AuthOriginProperties(allowedOrigins), objectMapper);

        customFilter.doFilter(postAuth("/api/v1/auth/login", ALLOWED_ORIGIN), response, filterChain);

        verifyNoInteractions(filterChain);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    void prefersRequestIdFromRequestAttributeOverHeader() throws Exception {
        MockHttpServletRequest request = postAuth("/api/v1/auth/login", null);
        request.setAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE, "attr-req-id");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "header-req-id");

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo("attr-req-id");
        ErrorResponse body = objectMapper.readValue(response.getContentAsString(StandardCharsets.UTF_8), ErrorResponse.class);
        assertThat(body.requestId()).isEqualTo("attr-req-id");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void fallsBackToRequestIdHeaderWhenAttributeIsMissingOrBlank(String attributeValue) throws Exception {
        MockHttpServletRequest request = postAuth("/api/v1/auth/login", null);
        if (attributeValue != null) {
            request.setAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE, attributeValue);
        }
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "header-req-id");

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo("header-req-id");
        ErrorResponse body = objectMapper.readValue(response.getContentAsString(StandardCharsets.UTF_8), ErrorResponse.class);
        assertThat(body.requestId()).isEqualTo("header-req-id");
    }

    @Test
    void generatesUuidWhenRequestIdHeaderIsBlank() throws Exception {
        MockHttpServletRequest request = postAuth("/api/v1/auth/login", null);
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "   ");

        filter.doFilter(request, response, filterChain);

        String requestId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(requestId).isNotBlank();
        assertThat(UUID.fromString(requestId)).isNotNull();
        ErrorResponse body = objectMapper.readValue(response.getContentAsString(StandardCharsets.UTF_8), ErrorResponse.class);
        assertThat(body.requestId()).isEqualTo(requestId);
    }

    private MockHttpServletRequest postAuth(String path, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        if (origin != null) {
            request.addHeader(HttpHeaders.ORIGIN, origin);
        }
        return request;
    }
}