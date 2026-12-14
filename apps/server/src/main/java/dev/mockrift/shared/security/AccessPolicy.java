package dev.mockrift.shared.security;

import dev.mockrift.shared.config.PublicUrls;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether the management API requires authentication, and the transport rules for session cookies.
 * Authentication is required once a team password is stored or a legacy admin token is configured;
 * with neither, the server is the loopback-only local default (ADR-0005) and callers are {@link Actor#LOCAL}.
 */
@Component
public class AccessPolicy {

  private final byte[] adminToken;
  private final TeamPasswordService team;
  private final PublicUrls publicUrls;

  public AccessPolicy(@Value("${mockrift.security.admin-token:}") String adminToken, TeamPasswordService team,
      PublicUrls publicUrls) {
    this.adminToken = adminToken == null || adminToken.isBlank() ? null : adminToken.getBytes(StandardCharsets.UTF_8);
    this.team = team;
    this.publicUrls = publicUrls;
  }

  public boolean authRequired() {
    return adminToken != null || team.configured();
  }

  public boolean adminTokenConfigured() {
    return adminToken != null;
  }

  public boolean isAdminToken(String presented) {
    return adminToken != null && presented != null
        && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), adminToken);
  }

  /** True iff the Origin is one of the configured Workbench origins (MOCKRIFT_URL). */
  public boolean isAllowedOrigin(String origin) {
    return publicUrls.isAllowedOrigin(origin);
  }

  public boolean isHttpsForRequest(HttpServletRequest request) {
    return publicUrls.isHttpsForRequest(request);
  }
}
