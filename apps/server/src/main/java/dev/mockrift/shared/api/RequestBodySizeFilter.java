package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Caps management-API request bodies. A declared Content-Length above the cap is answered with 413 immediately;
 * a body without Content-Length (chunked) is read through a counting stream that throws
 * {@link PayloadTooLargeException} once the cap is crossed. Registered by
 * {@link dev.mockrift.shared.security.AdminTokenConfiguration}; never a component.
 */
public class RequestBodySizeFilter extends OncePerRequestFilter {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Set<String> BODYLESS = Set.of("GET", "HEAD", "OPTIONS");

  private final long maxBytes;

  public RequestBodySizeFilter(long maxBytes) {
    this.maxBytes = maxBytes;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (BODYLESS.contains(request.getMethod())) {
      chain.doFilter(request, response);
      return;
    }
    long declared = request.getContentLengthLong();
    if (declared > maxBytes) {
      response.setStatus(413);
      response.setContentType("application/json");
      response.setCharacterEncoding("UTF-8");
      MAPPER.writeValue(response.getOutputStream(),
          Map.of("error", ApiError.of("PAYLOAD_TOO_LARGE", "request body exceeds " + maxBytes + " bytes")));
      return;
    }
    // a declared length within the cap cannot overflow; only undeclared (chunked) bodies need counting
    chain.doFilter(declared < 0 ? new Counting(request, maxBytes) : request, response);
  }

  static final class Counting extends HttpServletRequestWrapper {

    private final long maxBytes;
    private ServletInputStream stream;

    Counting(HttpServletRequest request, long maxBytes) {
      super(request);
      this.maxBytes = maxBytes;
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
      if (stream == null) {
        stream = new CountingStream(super.getInputStream(), maxBytes);
      }
      return stream;
    }

    @Override
    public BufferedReader getReader() throws IOException {
      String encoding = getCharacterEncoding();
      Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
      return new BufferedReader(new InputStreamReader(getInputStream(), charset));
    }
  }

  static final class CountingStream extends ServletInputStream {

    private final ServletInputStream delegate;
    private final long maxBytes;
    private long count;

    CountingStream(ServletInputStream delegate, long maxBytes) {
      this.delegate = delegate;
      this.maxBytes = maxBytes;
    }

    private void add(long n) throws PayloadTooLargeException {
      if (n > 0) {
        count += n;
        if (count > maxBytes) {
          throw new PayloadTooLargeException(maxBytes);
        }
      }
    }

    @Override
    public int read() throws IOException {
      int b = delegate.read();
      if (b >= 0) {
        add(1);
      }
      return b;
    }

    @Override
    public int read(byte[] buf, int off, int len) throws IOException {
      int n = delegate.read(buf, off, len);
      add(n);
      return n;
    }

    @Override
    public boolean isFinished() {
      return delegate.isFinished();
    }

    @Override
    public boolean isReady() {
      return delegate.isReady();
    }

    @Override
    public void setReadListener(ReadListener listener) {
      delegate.setReadListener(listener);
    }
  }
}
