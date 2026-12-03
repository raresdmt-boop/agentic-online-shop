package ro.mycode.onlineshop.ai.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void putsTheReceivedIdInTheMdcDuringTheRequest() throws Exception {
        // Arrange
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/products");
        request.addHeader("X-Request-Id", "9f1c2d3e4a5b6c7d8e9f0a1b2c3d4e5f");
        AtomicReference<String> seen = new AtomicReference<>();

        // Act
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(MDC.get("requestId")));

        // Assert
        assertThat(seen.get()).isEqualTo("9f1c2d3e4a5b6c7d8e9f0a1b2c3d4e5f");
    }

    @Test
    void generatesAnIdWhenTheHeaderIsMissing() throws Exception {
        // Arrange
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/products");
        AtomicReference<String> seen = new AtomicReference<>();

        // Act
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(MDC.get("requestId")));

        // Assert
        assertThat(UUID.fromString(seen.get())).isNotNull();
    }

    @Test
    void replacesAnIdWithUnsafeCharacters() throws Exception {
        // Arrange
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/products");
        request.addHeader("X-Request-Id", "abc\" injected=1");
        AtomicReference<String> seen = new AtomicReference<>();

        // Act
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(MDC.get("requestId")));

        // Assert
        assertThat(seen.get()).doesNotContain(" ", "\"").hasSize(36);
    }

    @Test
    void replacesAnIdLongerThanSixtyFourCharacters() throws Exception {
        // Arrange
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/products");
        request.addHeader("X-Request-Id", "a".repeat(65));
        AtomicReference<String> seen = new AtomicReference<>();

        // Act
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(MDC.get("requestId")));

        // Assert
        assertThat(seen.get()).hasSize(36);
    }

    @Test
    void clearsTheMdcAfterTheRequest() throws Exception {
        // Arrange
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/products");
        request.addHeader("X-Request-Id", "abc123");

        // Act
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> { });

        // Assert
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void clearsTheMdcWhenTheRequestFails() {
        // Arrange
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/products");
        request.addHeader("X-Request-Id", "abc123");

        // Act + Assert
        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        // Assert
        assertThat(MDC.get("requestId")).isNull();
    }
}
