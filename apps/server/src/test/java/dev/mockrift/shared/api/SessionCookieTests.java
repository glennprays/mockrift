package dev.mockrift.shared.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import dev.mockrift.shared.config.PublicUrls;
import dev.mockrift.shared.security.AccessPolicy;
import dev.mockrift.shared.security.TeamPasswordService;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** Cookie flags: Secure everywhere except plain HTTP to a loopback peer; forwarded headers are never trusted. */
class SessionCookieTests {

  private static SessionController controller(String publicUrl) {
    AccessPolicy policy = new AccessPolicy("", mock(TeamPasswordService.class), new PublicUrls(publicUrl, ""));
    return new SessionController(null, null, policy, null, null, "");
  }

  private static MockHttpServletRequest request(String remote, String host, boolean secure) {
    MockHttpServletRequest r = new MockHttpServletRequest();
    r.setRemoteAddr(remote);
    r.setServerName(host);
    r.setSecure(secure);
    return r;
  }

  private static String cookie(SessionController c, MockHttpServletRequest r) {
    return c.cookie("abc", Duration.ofHours(1), r).toString();
  }

  @Test
  void loopbackHttpIsNotSecureButAlwaysHttpOnlyLax() {
    String c = cookie(controller(""), request("127.0.0.1", "localhost", false));
    assertThat(c).contains("HttpOnly").contains("SameSite=Lax").doesNotContain("Secure");
    assertThat(cookie(controller(""), request("0:0:0:0:0:0:0:1", "127.0.0.1", false))).doesNotContain("Secure");
  }

  @Test
  void httpsConnectionOrConfiguredHttpsOriginIsSecure() {
    assertThat(cookie(controller(""), request("127.0.0.1", "localhost", true))).contains("Secure");
    assertThat(cookie(controller("https://mockrift.example.com"), request("127.0.0.1", "localhost", false)))
        .contains("Secure");
  }

  @Test
  void everyConfiguredHttpsDomainIsSecureAndAConfiguredLoopbackHttpOriginIsNot() {
    SessionController multi = controller("https://mockrift.example.com,https://mockrift.internal");
    assertThat(cookie(multi, request("10.1.2.3", "mockrift.internal", false))).contains("Secure");
    assertThat(cookie(multi, request("127.0.0.1", "localhost", false))).contains("Secure");
    SessionController mixed = controller("https://mockrift.example.com,http://localhost:8080");
    assertThat(cookie(mixed, request("127.0.0.1", "localhost", false))).doesNotContain("Secure");
    assertThat(cookie(mixed, request("10.1.2.3", "mockrift.example.com", false))).contains("Secure");
  }

  @Test
  void nonLoopbackHostIsSecureEvenOverHttp() {
    assertThat(cookie(controller(""), request("10.1.2.3", "mockrift.internal", false))).contains("Secure");
    assertThat(cookie(controller(""), request("127.0.0.1", "mockrift.internal", false))).contains("Secure");
    assertThat(cookie(controller(""), request("172.18.0.1", "10.0.0.5", false))).contains("Secure");
    assertThat(cookie(controller(""), request("127.0.0.1", "localhost.evil.example", false))).contains("Secure");
  }

  /** Behind Docker's port mapping the peer is the bridge gateway; the browser still addressed loopback. */
  @Test
  void loopbackHostThroughAContainerPortMappingIsNotSecure() {
    assertThat(cookie(controller(""), request("172.18.0.1", "127.0.0.1", false))).doesNotContain("Secure");
    assertThat(cookie(controller(""), request("172.18.0.1", "localhost", false))).doesNotContain("Secure");
    assertThat(cookie(controller(""), request("172.18.0.1", "[::1]", false))).doesNotContain("Secure");
  }

  @Test
  void forwardedProtoFromAnUntrustedPeerCannotDowngradeOrUpgrade() {
    MockHttpServletRequest r = request("10.1.2.3", "mockrift.internal", false);
    r.addHeader("X-Forwarded-Proto", "http");
    r.addHeader("X-Forwarded-For", "127.0.0.1");
    r.addHeader("Forwarded", "for=127.0.0.1;proto=http");
    assertThat(cookie(controller(""), r)).contains("Secure");
  }
}
