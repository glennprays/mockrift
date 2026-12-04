package dev.mockrift.shared.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.shared.api.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Static bearer-token gate for the management API (ADR-0005, P4-02).
 * A blank configured token disables the gate (loopback-only local default).
 * Registered by {@link AdminTokenConfiguration}; never a component.
 */
public class AdminTokenFilter extends OncePerRequestFilter {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String SCHEME = "bearer ";

  private final byte[] expected;

  public AdminTokenFilter(String token) {
    this.expected = token == null || token.isBlank() ? null : token.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (expected == null || isPublicHealth(request) || authorized(request)) {
      chain.doFilter(request, response);
      return;
    }
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    response.setContentType("application/json");
    response.setCharacterEncoding("UTF-8");
    MAPPER.writeValue(response.getOutputStream(),
        Map.of("error", ApiError.of("UNAUTHORIZED", "a valid admin token is required")));
  }

  private static boolean isPublicHealth(HttpServletRequest request) {
    if (!"GET".equals(request.getMethod())) {
      return false;
    }
    String path = request.getRequestURI();
    return "/api/v1/health".equals(path) || "/actuator/health".equals(path);
  }

  private boolean authorized(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null || header.length() <= SCHEME.length()
        || !header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      return false;
    }
    String value = header.substring(SCHEME.length());
    if (value.isBlank()) {
      return false;
    }
    return MessageDigest.isEqual(value.getBytes(StandardCharsets.UTF_8), expected);
  }
}
