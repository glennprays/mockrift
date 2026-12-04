package dev.mockrift.shared.api;

import dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Facts the UI shows next to every mock: the server's name and the public base URL of the mock listener.
 * The listener URL is the configured public URL, or else the host the browser used plus the listener port.
 * Forwarded headers are never read.
 */
@RestController
@RequestMapping("/api/v1/server-info")
public class ServerInfoController {

  public record ServerInfo(String serverName, String listenerBaseUrl) {}

  private final ListenerPortHolder listener;
  private final String serverName;
  private final String configuredListenerUrl;

  public ServerInfoController(ListenerPortHolder listener,
      @Value("${mockrift.public.server-name:}") String serverName,
      @Value("${mockrift.public.listener-base-url:}") String configuredListenerUrl) {
    this.listener = listener;
    this.serverName = serverName == null || serverName.isBlank() ? "Mockrift" : serverName.trim();
    this.configuredListenerUrl = configuredListenerUrl == null ? "" : configuredListenerUrl.trim();
  }

  @GetMapping
  public ServerInfo get(HttpServletRequest request) {
    return new ServerInfo(serverName, listenerBaseUrl(request));
  }

  private String listenerBaseUrl(HttpServletRequest request) {
    if (!configuredListenerUrl.isEmpty()) {
      return configuredListenerUrl.replaceAll("/+$", "");
    }
    String host = request.getServerName();
    if (host.contains(":") && !host.startsWith("[")) {
      host = "[" + host + "]"; // IPv6 literal
    }
    return URI.create(request.getScheme() + "://" + host + ":" + listener.port()).toString();
  }
}
