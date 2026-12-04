package dev.mockrift.shared.api;

import dev.mockrift.shared.security.AccessFilter;
import dev.mockrift.shared.security.AccessPolicy;
import dev.mockrift.shared.security.LoginRateLimiter;
import dev.mockrift.shared.security.SessionService;
import dev.mockrift.shared.security.TeamPasswordService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Browser sign-in (ADR-0011). The session id travels only in an HttpOnly SameSite=Lax cookie, Secure unless the
 * request is plain HTTP on a loopback address. The server never trusts forwarded headers: HTTPS is known only from
 * the connection itself or from the configured public management URL.
 */
@RestController
@RequestMapping("/api/v1/session")
public class SessionController {

  public record SignInRequest(String name, String password) {}

  public record SessionDto(boolean authRequired, boolean signedIn, String displayName, String csrfToken,
      String serverName) {}

  private static final int MAX_NAME = 64;

  private final SessionService sessions;
  private final TeamPasswordService team;
  private final AccessPolicy policy;
  private final LoginRateLimiter limiter;
  private final dev.mockrift.activity.ActivityService activity;
  private final String serverName;

  public SessionController(SessionService sessions, TeamPasswordService team, AccessPolicy policy,
      LoginRateLimiter limiter, dev.mockrift.activity.ActivityService activity,
      @org.springframework.beans.factory.annotation.Value("${mockrift.public.server-name:}") String serverName) {
    this.serverName = serverName == null || serverName.isBlank() ? "Mockrift" : serverName.trim();
    this.sessions = sessions;
    this.team = team;
    this.policy = policy;
    this.limiter = limiter;
    this.activity = activity;
  }

  @PostMapping
  public SessionDto signIn(@RequestBody SignInRequest body, HttpServletRequest request, HttpServletResponse response) {
    if (!team.configured()) {
      throw new ApiException(HttpStatus.CONFLICT, "NO_TEAM_PASSWORD", "no team password has been set up on this server");
    }
    String address = request.getRemoteAddr();
    long wait = limiter.retryAfterSeconds(address);
    if (wait > 0) {
      response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
      throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
          "too many failed sign-ins; try again in " + wait + " seconds");
    }
    String name = body.name() == null ? "" : body.name().trim();
    if (name.isEmpty() || name.length() > MAX_NAME || name.chars().anyMatch(Character::isISOControl)) {
      throw ApiException.badRequest("BAD_REQUEST", "name must be 1 to " + MAX_NAME + " printable characters");
    }
    if (!team.matches(body.password())) {
      limiter.recordFailure(address);
      throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "the name or password is not correct");
    }
    SessionService.Issued issued = sessions.create(name);
    response.addHeader(HttpHeaders.SET_COOKIE, cookie(issued.sessionId(), issued.maxAge(), request).toString());
    activity.record(dev.mockrift.shared.security.Actor.user(name), null, "session.sign_in", null, Map.of());
    return new SessionDto(true, true, name, issued.session().csrfToken(), serverName);
  }

  @GetMapping
  public SessionDto restore(HttpServletRequest request) {
    String cookie = AccessFilter.sessionCookie(request);
    return (cookie == null ? java.util.Optional.<SessionService.Session>empty() : sessions.find(cookie))
        .map(s -> new SessionDto(true, true, s.displayName(), s.csrfToken(), serverName))
        .orElseGet(() -> new SessionDto(policy.authRequired(), false, null, null, serverName));
  }

  @DeleteMapping
  public org.springframework.http.ResponseEntity<Void> signOut(HttpServletRequest request) {
    String cookie = AccessFilter.sessionCookie(request);
    if (cookie != null) {
      var session = sessions.find(cookie);
      if (session.isPresent()) {
        if (!csrfOk(request, session.get())) {
          throw new ApiException(HttpStatus.FORBIDDEN, "CSRF_REJECTED", "the request did not come from this application");
        }
        sessions.invalidate(cookie);
      }
    }
    return org.springframework.http.ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO, request).toString()).build();
  }

  private static boolean csrfOk(HttpServletRequest request, SessionService.Session session) {
    String presented = request.getHeader(AccessFilter.CSRF_HEADER);
    return presented != null && java.security.MessageDigest.isEqual(
        presented.getBytes(java.nio.charset.StandardCharsets.UTF_8),
        session.csrfToken().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  /** Secure everywhere except plain HTTP to a loopback peer on a loopback host. */
  ResponseCookie cookie(String value, Duration maxAge, HttpServletRequest request) {
    boolean loopbackHttp = !request.isSecure() && !policy.publicIsHttps() && isLoopback(request);
    return ResponseCookie.from(AccessFilter.SESSION_COOKIE, value)
        .httpOnly(true).secure(!loopbackHttp).sameSite("Lax").path("/").maxAge(maxAge).build();
  }

  /**
   * The Secure flag decides whether the browser stores the cookie, and browsers treat http://localhost and
   * http://127.0.0.1 as secure contexts regardless of the network path. So the rule is about the host the browser
   * addressed, not the peer address (behind Docker's port mapping the peer is the bridge, never loopback).
   * A client that fakes this Host only affects its own cookie jar; the cookie remains HttpOnly and bound to the
   * server-side session, so nothing is gained by lying.
   */
  private static boolean isLoopback(HttpServletRequest request) {
    String host = request.getServerName();
    if (host == null) {
      return false;
    }
    if ("localhost".equalsIgnoreCase(host) || host.toLowerCase(java.util.Locale.ROOT).endsWith(".localhost")) {
      return true;
    }
    // literal addresses only: never trigger a DNS lookup from a request header
    boolean literal = host.matches("\\d{1,3}(\\.\\d{1,3}){3}") || host.startsWith("[") || host.contains(":");
    if (!literal) {
      return false;
    }
    try {
      return java.net.InetAddress.getByName(host.replaceAll("^\\[|]$", "")).isLoopbackAddress();
    } catch (java.net.UnknownHostException e) {
      return false;
    }
  }
}
