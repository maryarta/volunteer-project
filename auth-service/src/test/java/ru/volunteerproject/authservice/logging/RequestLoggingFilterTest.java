package ru.volunteerproject.authservice.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void preservesValidRequestIdAndClearsMdcAfterRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "req-12345");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> mdcInsideChain.set(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY));

        filter.doFilter(request, response, chain);

        assertThat(mdcInsideChain.get()).isEqualTo("req-12345");
        assertThat(request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE)).isEqualTo("req-12345");
        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo("req-12345");
        assertThat(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)).isNull();
    }

    @Test
    void preservesRequestIdAtExactMaxLength() throws Exception {
        String maxLengthId = "a".repeat(128);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, maxLengthId);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {});

        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo(maxLengthId);
        assertThat(request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE)).isEqualTo(maxLengthId);
    }

    @Test
    void generatesUuidWhenRequestIdHeaderIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> mdcInsideChain.set(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)));

        String generatedId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(generatedId).isNotBlank();
        assertThat(UUID.fromString(generatedId)).isNotNull();
        assertThat(mdcInsideChain.get()).isEqualTo(generatedId);
        assertThat(request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE)).isEqualTo(generatedId);
        assertThat(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)).isNull();
    }

    @Test
    void generatesUuidWhenRequestIdIsBlank() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/login");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "   ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {});

        String generatedId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(generatedId).isNotBlank();
        assertThat(UUID.fromString(generatedId)).isNotNull();
    }

    @Test
    void generatesUuidWhenRequestIdExceedsMaxLength() throws Exception {
        String tooLongId = "a".repeat(129);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/login");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, tooLongId);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {});

        String generatedId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(generatedId).isNotEqualTo(tooLongId);
        assertThat(UUID.fromString(generatedId)).isNotNull();
    }

    @Test
    void generatesUuidWhenRequestIdContainsIsoControlCharacter() throws Exception {
        String invalidId = "req-123\ninjected";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/login");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, invalidId);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {});

        String generatedId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(generatedId).isNotEqualTo(invalidId);
        assertThat(UUID.fromString(generatedId)).isNotNull();
    }

    @Test
    void clearsMdcEvenWhenFilterChainThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "req-err");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        FilterChain failingChain = (req, res) -> {
            mdcInsideChain.set(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY));
            throw new ServletException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, failingChain))
                .isInstanceOf(ServletException.class)
                .hasMessage("boom");

        assertThat(mdcInsideChain.get()).isEqualTo("req-err");
        assertThat(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)).isNull();
    }
}
