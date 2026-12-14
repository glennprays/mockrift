package dev.mockrift.shared.config;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The public addresses operators configure: MOCKRIFT_URL (the Workbench, comma-separated origins) and
 * MOCKRIFT_LISTENER_URL (the mock API, comma-separated base URLs). The one place that parses them, for CSRF origin
 * checks, cookie Secure flags, the mock URL shown in the UI, and exports. Forwarded headers are never read.
 */
@Component
public class PublicUrls {

  private final List<String> managementOrigins;
  private final List<String> listenerUrls;

  public PublicUrls(@Value("${mockrift.public.urls:}") String managementUrlsRaw,
      @Value("${mockrift.public.listener-urls:}") String listenerUrlsRaw) {
    this.managementOrigins = parse(managementUrlsRaw, "MOCKRIFT_URL", false);
    this.listenerUrls = parse(listenerUrlsRaw, "MOCKRIFT_LISTENER_URL", true);
  }

  public List<String> managementOrigins() {
    return managementOrigins;
  }

  public List<String> listenerUrls() {
    return listenerUrls;
  }

  /** True iff the browser Origin header names one of the configured Workbench origins. */
  public boolean isAllowedOrigin(String origin) {
    if (origin == null || managementOrigins.isEmpty()) {
      return false;
    }
    try {
      URI uri = new URI(origin.trim());
      return uri.getHost() != null && managementOrigins.contains(origin(uri));
    } catch (URISyntaxException | IllegalArgumentException e) {
      return false;
    }
  }

  /**
   * Whether the browser reached the Workbench over HTTPS. A configured origin for the addressed host decides;
   * an unconfigured host is treated as HTTPS when any configured origin is (a TLS proxy terminates in front).
   */
  public boolean isHttpsForRequest(HttpServletRequest request) {
    if (request.isSecure()) {
      return true;
    }
    String host = hostOf(request);
    boolean matched = false;
    for (String origin : managementOrigins) {
      URI uri = URI.create(origin);
      if (uri.getHost().equals(host)) {
        matched = true;
        if ("https".equals(uri.getScheme())) {
          return true;
        }
      }
    }
    return !matched && managementOrigins.stream().anyMatch(o -> o.startsWith("https://"));
  }

  /**
   * The mock base URL for this request: the only configured listener URL, the one matching the addressed host (exact,
   * then same parent domain), the first configured one, or else the addressed host plus the listener port.
   */
  public String listenerBaseUrl(HttpServletRequest request, int listenerPort) {
    if (listenerUrls.isEmpty()) {
      return request.getScheme() + "://" + bracket(request.getServerName()) + ":" + listenerPort;
    }
    if (listenerUrls.size() == 1) {
      return listenerUrls.get(0);
    }
    String host = hostOf(request);
    for (String url : listenerUrls) {
      if (URI.create(url).getHost().equals(host)) {
        return url;
      }
    }
    String parent = parentDomain(host);
    if (parent != null) {
      for (String url : listenerUrls) {
        if (parent.equals(parentDomain(URI.create(url).getHost()))) {
          return url;
        }
      }
    }
    return listenerUrls.get(0);
  }

  public List<String> effectiveListenerUrls(HttpServletRequest request, int listenerPort) {
    return listenerUrls.isEmpty() ? List.of(listenerBaseUrl(request, listenerPort)) : listenerUrls;
  }

  private static String hostOf(HttpServletRequest request) {
    String host = request.getServerName();
    return host == null ? "" : bracket(host.toLowerCase(Locale.ROOT));
  }

  private static String bracket(String host) {
    return host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
  }

  /** "mockrift.company.com" -> ".company.com"; null for single-label hosts and IP literals. */
  private static String parentDomain(String host) {
    if (host == null || host.startsWith("[") || host.matches("[0-9.]+")) {
      return null;
    }
    int dot = host.indexOf('.');
    return dot < 0 || host.indexOf('.', dot + 1) < 0 ? null : host.substring(dot);
  }

  private static List<String> parse(String raw, String envName, boolean keepPath) {
    if (raw == null || raw.isBlank()) {
      return List.of();
    }
    Set<String> out = new LinkedHashSet<>();
    for (String part : raw.split(",")) {
      String entry = part.trim();
      if (entry.isEmpty()) {
        continue;
      }
      URI uri;
      try {
        uri = new URI(entry);
      } catch (URISyntaxException e) {
        throw invalid(envName, entry);
      }
      String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null || uri.getHost().isBlank()
          || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
        throw invalid(envName, entry);
      }
      String path = keepPath && uri.getRawPath() != null ? uri.getRawPath().replaceAll("/+$", "") : "";
      out.add(origin(uri) + path);
    }
    return List.copyOf(out);
  }

  private static IllegalArgumentException invalid(String envName, String entry) {
    return new IllegalArgumentException(
        envName + " entry must be an http:// or https:// URL without credentials or query: " + entry);
  }

  /** scheme://host[:port], lowercase, default port omitted. */
  private static String origin(URI uri) {
    String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
    String host = uri.getHost().toLowerCase(Locale.ROOT);
    int port = uri.getPort();
    boolean defaultPort = port < 0 || (scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443);
    return scheme + "://" + host + (defaultPort ? "" : ":" + port);
  }
}
