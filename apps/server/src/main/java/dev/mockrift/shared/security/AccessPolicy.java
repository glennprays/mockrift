package dev.mockrift.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.net.URI;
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
  private final URI publicBaseUrl;

  public AccessPolicy(@Value("${mockrift.security.admin-token:}") String adminToken, TeamPasswordService team,
      @Value("${mockrift.public.management-base-url:}") String publicBaseUrl) {
    this.adminToken = adminToken == null || adminToken.isBlank() ? null : adminToken.getBytes(StandardCharsets.UTF_8);
    this.team = team;
    this.publicBaseUrl = publicBaseUrl == null || publicBaseUrl.isBlank() ? null : URI.create(publicBaseUrl.trim());
  }

  public boolean authRequired() {
    return adminToken != null || team.configured();
  }

  public boolean isAdminToken(String presented) {
    return adminToken != null && presented != null
        && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), adminToken);
  }

  /** The configured public origin (scheme://authority) or null. */
  public String publicOrigin() {
    return publicBaseUrl == null ? null : publicBaseUrl.getScheme() + "://" + publicBaseUrl.getRawAuthority();
  }

  public boolean publicIsHttps() {
    return publicBaseUrl != null && "https".equalsIgnoreCase(publicBaseUrl.getScheme());
  }
}
