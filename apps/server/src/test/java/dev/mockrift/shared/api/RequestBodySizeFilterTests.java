package dev.mockrift.shared.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletInputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestBodySizeFilterTests {

  private static MockHttpServletRequest post(byte[] body, boolean chunked) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/sandboxes") {
      @Override
      public long getContentLengthLong() {
        return chunked ? -1 : super.getContentLengthLong();
      }
    };
    request.setContent(body);
    return request;
  }

  private static MockFilterChain capture(AtomicReference<jakarta.servlet.ServletRequest> seen) {
    return new MockFilterChain(new jakarta.servlet.http.HttpServlet() {}, (req, res, c) -> seen.set(req));
  }

  @Test
  void declaredLengthOverCapIsRejectedWithoutReachingTheChain() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    new RequestBodySizeFilter(10).doFilter(post(new byte[11], false), response, chain);
    assertThat(response.getStatus()).isEqualTo(413);
    assertThat(response.getContentType()).startsWith("application/json");
    assertThat(response.getContentAsString()).contains("\"code\":\"PAYLOAD_TOO_LARGE\"");
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void declaredLengthAtCapPassesUnwrapped() throws Exception {
    MockHttpServletRequest request = post(new byte[10], false);
    MockFilterChain chain = new MockFilterChain();
    new RequestBodySizeFilter(10).doFilter(request, new MockHttpServletResponse(), chain);
    assertThat(chain.getRequest()).isSameAs(request);
  }

  @Test
  void getRequestsAreNeverChecked() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/sandboxes");
    request.setContent(new byte[100]);
    MockFilterChain chain = new MockFilterChain();
    new RequestBodySizeFilter(10).doFilter(request, new MockHttpServletResponse(), chain);
    assertThat(chain.getRequest()).isSameAs(request);
  }

  @Test
  void chunkedBodyOverCapThrowsWhileReadingAndUnderCapReadsFully() throws Exception {
    AtomicReference<jakarta.servlet.ServletRequest> seen = new AtomicReference<>();
    new RequestBodySizeFilter(10).doFilter(post(new byte[11], true), new MockHttpServletResponse(), capture(seen));
    ServletInputStream over = seen.get().getInputStream();
    assertThatThrownBy(over::readAllBytes).isInstanceOf(PayloadTooLargeException.class);

    new RequestBodySizeFilter(10).doFilter(post(new byte[10], true), new MockHttpServletResponse(), capture(seen));
    assertThat(seen.get().getInputStream().readAllBytes()).hasSize(10);
  }

  @Test
  void countingStreamCountsSingleByteReadsToo() throws IOException {
    ServletInputStream source = new MockHttpServletRequest() {
      {
        setContent(new byte[5]);
      }
    }.getInputStream();
    RequestBodySizeFilter.CountingStream stream = new RequestBodySizeFilter.CountingStream(source, 4);
    for (int i = 0; i < 4; i++) {
      assertThat(stream.read()).isZero();
    }
    assertThatThrownBy(stream::read).isInstanceOf(PayloadTooLargeException.class);
  }
}
