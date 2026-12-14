package dev.mockrift.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** MOCKRIFT_URL / MOCKRIFT_LISTENER_URL: normalization, origin checks, HTTPS detection and per-domain mock URLs. */
class PublicUrlsTests {

  private static MockHttpServletRequest request(String host, boolean secure) {
    MockHttpServletRequest r = new MockHttpServletRequest();
    r.setServerName(host);
    r.setSecure(secure);
    r.setScheme(secure ? "https" : "http");
    return r;
  }

  @Test
  void entriesNormalizeToOriginsInOrderWithoutDuplicates() {
    PublicUrls u = new PublicUrls(" HTTPS://Mockrift.Example.com:443/ , http://10.0.0.5:80,https://mockrift.example.com,,http://[::1]:8080",
        "https://Mocks.Example.com/base/,http://mocks.internal:8081");
    assertThat(u.managementOrigins()).containsExactly("https://mockrift.example.com", "http://10.0.0.5", "http://[::1]:8080");
    assertThat(u.listenerUrls()).containsExactly("https://mocks.example.com/base", "http://mocks.internal:8081");
    assertThat(new PublicUrls("", " ").managementOrigins()).isEmpty();
  }

  @Test
  void invalidEntriesFailStartupNamingTheVariable() {
    for (String bad : new String[] {"ftp://x", "mockrift.example.com", "https://user:pw@x", "https://x?a=1", "https://x#f", "https://"}) {
      assertThatThrownBy(() -> new PublicUrls(bad, "")).hasMessageStartingWith("MOCKRIFT_URL entry must be");
      assertThatThrownBy(() -> new PublicUrls("", bad)).hasMessageStartingWith("MOCKRIFT_LISTENER_URL entry must be");
    }
  }

  @Test
  void anyConfiguredOriginIsAllowedAndNothingElse() {
    PublicUrls u = new PublicUrls("https://first.example.com,https://second.example.com", "");
    assertThat(u.isAllowedOrigin("https://second.example.com")).isTrue();
    assertThat(u.isAllowedOrigin("HTTPS://First.Example.com:443")).isTrue();
    assertThat(u.isAllowedOrigin("http://first.example.com")).isFalse();
    assertThat(u.isAllowedOrigin("https://evil.example.com")).isFalse();
    assertThat(u.isAllowedOrigin("https://first.example.com.evil.com")).isFalse();
    assertThat(u.isAllowedOrigin("null")).isFalse();
    assertThat(u.isAllowedOrigin("::not a url")).isFalse();
    assertThat(new PublicUrls("", "").isAllowedOrigin("http://localhost:8080")).isFalse();
  }

  @Test
  void httpsIsDecidedByTheAddressedHost() {
    PublicUrls single = new PublicUrls("https://mockrift.example.com", "");
    assertThat(single.isHttpsForRequest(request("mockrift.example.com", false))).isTrue();
    assertThat(single.isHttpsForRequest(request("localhost", false))).as("unconfigured host behind a TLS proxy").isTrue();

    PublicUrls mixed = new PublicUrls("https://mockrift.example.com,http://localhost:8080", "");
    assertThat(mixed.isHttpsForRequest(request("mockrift.example.com", false))).isTrue();
    assertThat(mixed.isHttpsForRequest(request("localhost", false))).isFalse();
    assertThat(mixed.isHttpsForRequest(request("localhost", true))).isTrue();

    PublicUrls none = new PublicUrls("", "");
    assertThat(none.isHttpsForRequest(request("localhost", false))).isFalse();
    assertThat(new PublicUrls("http://a.example.com", "").isHttpsForRequest(request("b.example.com", false))).isFalse();
  }

  @Test
  void listenerUrlFollowsTheAddressedDomain() {
    PublicUrls u = new PublicUrls("", "https://mocks.internal,https://mocks.company.com,https://api.company.com");
    assertThat(u.listenerBaseUrl(request("api.company.com", false), 8081)).isEqualTo("https://api.company.com");
    assertThat(u.listenerBaseUrl(request("mockrift.company.com", false), 8081)).isEqualTo("https://mocks.company.com");
    assertThat(u.listenerBaseUrl(request("mockrift.other.org", false), 8081)).isEqualTo("https://mocks.internal");
    assertThat(u.listenerBaseUrl(request("127.0.0.1", false), 8081)).isEqualTo("https://mocks.internal");
    assertThat(u.effectiveListenerUrls(request("x", false), 8081)).hasSize(3);

    assertThat(new PublicUrls("", "https://mocks.example.com/").listenerBaseUrl(request("anything.org", false), 8081))
        .isEqualTo("https://mocks.example.com");
  }

  @Test
  void withoutListenerUrlsTheAddressedHostAndListenerPortAreUsed() {
    PublicUrls u = new PublicUrls("", "");
    assertThat(u.listenerBaseUrl(request("10.0.0.5", false), 9081)).isEqualTo("http://10.0.0.5:9081");
    assertThat(u.listenerBaseUrl(request("::1", false), 8081)).isEqualTo("http://[::1]:8081");
    assertThat(u.effectiveListenerUrls(request("localhost", true), 8081)).containsExactly("https://localhost:8081");
  }
}
