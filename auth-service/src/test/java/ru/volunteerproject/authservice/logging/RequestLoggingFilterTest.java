package ru.volunteerproject.authservice.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validRequestIds")
    void preservesValidRequestIdAndClearsMdcAfterRequest(String caseName, String requestId) throws Exception {
        MockHttpServletRequest request = requestWithId("POST", "/api/v1/auth/login", requestId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                mdcInsideChain.set(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)));

        assertThat(mdcInsideChain.get()).isEqualTo(requestId);
        assertThat(request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE)).isEqualTo(requestId);
        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo(requestId);
        assertThat(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRequestIds")
    void generatesUuidWhenRequestIdHeaderIsMissingOrInvalid(String caseName, String invalidId) throws Exception {
        MockHttpServletRequest request = requestWithId("GET", "/api/v1/auth/login", invalidId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                mdcInsideChain.set(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)));

        String generatedId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(generatedId).isNotBlank();
        assertThat(generatedId).isNotEqualTo(invalidId);
        assertThat(UUID.fromString(generatedId)).isNotNull();
        assertThat(mdcInsideChain.get()).isEqualTo(generatedId);
        assertThat(request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE)).isEqualTo(generatedId);
        assertThat(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)).isNull();
    }

    @Test
    void clearsMdcEvenWhenFilterChainThrows() {
        MockHttpServletRequest request = requestWithId("POST", "/api/v1/auth/login", "req-err");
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
        assertThat(request.getAttribute(RequestLoggingFilter.REQUEST_ID_ATTRIBUTE)).isEqualTo("req-err");
        assertThat(response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER)).isEqualTo("req-err");
        assertThat(MDC.get(RequestLoggingFilter.REQUEST_ID_MDC_KEY)).isNull();
    }

    private static MockHttpServletRequest requestWithId(String method, String uri, String requestId) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        if (requestId != null) {
            request.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, requestId);
        }
        return request;
    }

    private static Stream<Arguments> validRequestIds() {
        return Stream.of(
                Arguments.of("regular request id", "req-12345"),
                Arguments.of("exact max length (128)", "a".repeat(128))
        );
    }

    private static Stream<Arguments> invalidRequestIds() {
        return Stream.of(
                Arguments.of("missing header", null),
                Arguments.of("empty header", ""),
                Arguments.of("blank header", "   "),
                Arguments.of("exceeds max length (129)", "a".repeat(129)),
                Arguments.of("contains newline", "req-123\ninjected"),
                Arguments.of("contains carriage return", "req-123\rinjected"),
                Arguments.of("contains tab", "req-123\tinjected")
        );
    }
}
