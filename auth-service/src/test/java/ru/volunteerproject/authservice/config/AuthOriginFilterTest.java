package ru.volunteerproject.authservice.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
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

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void skipsNonAuthPathsWithoutCheckingOrigin() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("http://localhost:8080"));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    void allowsConfiguredOrigin() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("http://localhost:8080"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.addHeader(HttpHeaders.ORIGIN, "http://localhost:8080");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void allowsOriginAfterTrimAndTrailingSlashNormalization() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("  http://localhost:8080/ ", "https://app.example.com"));

        MockHttpServletRequest requestWithoutSlash = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        requestWithoutSlash.addHeader(HttpHeaders.ORIGIN, "  http://localhost:8080  ");
        MockHttpServletResponse response1 = new MockHttpServletResponse();
        FilterChain chain1 = mock(FilterChain.class);

        filter.doFilter(requestWithoutSlash, response1, chain1);
        verify(chain1).doFilter(requestWithoutSlash, response1);

        MockHttpServletRequest requestWithSlash = new MockHttpServletRequest("POST", "/api/v1/auth/refresh");
        requestWithSlash.addHeader(HttpHeaders.ORIGIN, "https://app.example.com/");
        MockHttpServletResponse response2 = new MockHttpServletResponse();
        FilterChain chain2 = mock(FilterChain.class);

        filter.doFilter(requestWithSlash, response2, chain2);
        verify(chain2).doFilter(requestWithSlash, response2);
    }

    @Test
    void rejectsMissingOriginWith403AndErrorBody() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("http://localhost:8080"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        verifyNoInteractions(filterChain);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.getCharacterEncoding()).isEqualTo(StandardCharsets.UTF_8.name());

        String requestId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(requestId).isNotBlank();
        assertThat(UUID.fromString(requestId)).isNotNull();

        ErrorResponse body = objectMapper.readValue(response.getContentAsString(StandardCharsets.UTF_8), ErrorResponse.class);
        assertThat(body).isEqualTo(new ErrorResponse("ORIGIN_NOT_ALLOWED", "Origin запроса не разрешен", requestId));
    }

    @Test
    void rejectsBlankOrigin() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("http://localhost:8080"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.addHeader(HttpHeaders.ORIGIN, "   ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        verifyNoInteractions(filterChain);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    void rejectsDisallowedOrigin() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("http://localhost:8080"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        request.addHeader(HttpHeaders.ORIGIN, "https://evil.example");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        verifyNoInteractions(filterChain);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    void rejectsOriginWhenAllowedOriginsPropertyIsNull() throws Exception {
        AuthOriginFilter filter = createFilter(null);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.addHeader(HttpHeaders.ORIGIN, "http://localhost:8080");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        verifyNoInteractions(filterChain);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    void prefersRequestIdFromRequestAttributeOverHeader() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("http://localhost:8080"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE, "attr-req-id");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "header-req-id");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo("attr-req-id");
        ErrorResponse body = objectMapper.readValue(response.getContentAsString(StandardCharsets.UTF_8), ErrorResponse.class);
        assertThat(body.requestId()).isEqualTo("attr-req-id");
    }

    @Test
    void fallsBackToRequestIdHeaderWhenAttributeIsAbsent() throws Exception {
        AuthOriginFilter filter = createFilter(List.of("http://localhost:8080"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "header-req-id");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain filterChain = mock(FilterChain.class);

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo("header-req-id");
        ErrorResponse body = objectMapper.readValue(response.getContentAsString(StandardCharsets.UTF_8), ErrorResponse.class);
        assertThat(body.requestId()).isEqualTo("header-req-id");
    }

    private AuthOriginFilter createFilter(List<String> allowedOrigins) {
        return new AuthOriginFilter(new AuthOriginProperties(allowedOrigins), objectMapper);
    }
}
