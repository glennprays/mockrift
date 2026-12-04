package dev.mockrift.shared.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.shared.api.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Optional;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gate for the management API (ADR-0005, ADR-0011). Accepts, in order: a bearer credential (the legacy admin
 * token or a named API token; no CSRF), or a session cookie (CSRF token and Origin checked on writes). With
 * no password and no admin token configured the caller is the local operator. Sets {@link ActorContext}.
 * Registered by {@link AdminTokenConfiguration}; never a component.
 */
public class AccessFilter extends OncePerRequestFilter {

  public static final String SESSION_COOKIE = "mockrift_session";
  public static final String CSRF_HEADER = "X-CSRF-Token";
  public static final String SESSION_ID_ATTRIBUTE = "mockrift.sessionId";

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String SCHEME = "bearer ";

  private final AccessPolicy policy;
  private final SessionService sessions;
  private final ApiTokenService tokens;

  public AccessFilter(AccessPolicy policy, SessionService sessions, ApiTokenService tokens) {
    this.policy = policy;
    this.sessions = sessions;
    this.tokens = tokens;
  }

  public static String sessionCookie(HttpServletRequest request) {
    Cookie[] cookies = request.getCookies();
    if (cookies != null) {
      for (Cookie cookie : cookies) {
        if (SESSION_COOKIE.equals(cookie.getName())) {
          return cookie.getValue();
        }
      }
    }
    return null;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (isPublic(request)) {
      chain.doFilter(request, response);
      return;
    }
    String bearer = bearer(request);
    Actor actor;
    if (bearer != null) {
      actor = policy.isAdminToken(bearer) ? Actor.ADMIN_TOKEN
          : tokens.authenticate(bearer).map(Actor::token).orElse(null);
      if (actor == null) {
        reject(response, 401, "UNAUTHORIZED", "authentication is required");
        return;
      }
    } else {
      String cookie = sessionCookie(request);
      Optional<SessionService.Session> session = cookie == null ? Optional.empty() : sessions.find(cookie);
      if (session.isPresent()) {
        if (isWrite(request) && !csrfAndOriginValid(request, session.get())) {
          reject(response, 403, "CSRF_REJECTED", "the request did not come from this application");
          return;
        }
        request.setAttribute(SESSION_ID_ATTRIBUTE, cookie);
        actor = Actor.user(session.get().displayName());
      } else if (!policy.authRequired()) {
        actor = Actor.LOCAL;
      } else {
        reject(response, 401, "UNAUTHORIZED", "authentication is required");
        return;
      }
    }
    if (actor.kind() == Actor.Kind.TOKEN && request.getRequestURI().startsWith("/api/v1/access/")) {
      reject(response, 403, "FORBIDDEN", "API tokens cannot manage access");
      return;
    }
    ActorContext.set(actor);
    try {
      chain.doFilter(request, response);
    } finally {
      ActorContext.clear();
    }
  }

  private static boolean isPublic(HttpServletRequest request) {
    String path = request.getRequestURI();
    String method = request.getMethod();
    if ("GET".equals(method) && ("/api/v1/health".equals(path) || "/actuator/health".equals(path))) {
      return true;
    }
    // sign-in is public; restoring a session answers 200 either way so the UI can pick sign-in or workbench
    return "/api/v1/session".equals(path) && ("POST".equals(method) || "GET".equals(method));
  }

  private static boolean isWrite(HttpServletRequest request) {
    String m = request.getMethod();
    return !("GET".equals(m) || "HEAD".equals(m) || "OPTIONS".equals(m));
  }

  private boolean csrfAndOriginValid(HttpServletRequest request, SessionService.Session session) {
    String presented = request.getHeader(CSRF_HEADER);
    if (presented == null
        || !MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8),
            session.csrfToken().getBytes(StandardCharsets.UTF_8))) {
      return false;
    }
    String origin = request.getHeader("Origin");
    return origin == null || originMatches(origin, request);
  }

  private boolean originMatches(String origin, HttpServletRequest request) {
    if (origin.equals(policy.publicOrigin())) {
      return true;
    }
    try {
      URI uri = URI.create(origin);
      String host = request.getHeader("Host");
      return uri.getRawAuthority() != null && host != null && uri.getRawAuthority().equalsIgnoreCase(host)
          && uri.getScheme() != null && uri.getScheme().equalsIgnoreCase(request.getScheme());
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static String bearer(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null) {
      return null;
    }
    if (header.length() <= SCHEME.length() || !header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      return "";
    }
    return header.substring(SCHEME.length()).trim();
  }

  private static void reject(HttpServletResponse response, int status, String code, String message)
      throws IOException {
    response.setStatus(status);
    response.setContentType("application/json");
    response.setCharacterEncoding("UTF-8");
    MAPPER.writeValue(response.getOutputStream(), Map.of("error", ApiError.of(code, message)));
  }
}
