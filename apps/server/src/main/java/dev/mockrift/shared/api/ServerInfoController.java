package dev.mockrift.shared.api;

import dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder;
import jakarta.servlet.http.HttpServletRequest;
import dev.mockrift.simulation.delivery.CallbackHostPolicy;
import java.net.URI;
import java.time.Duration;
import java.util.List;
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

  /**
   * The read-only Server section of Settings. callers: who can reach mocks on the network. webhookHosts: where webhooks may
   * be sent (operator list; empty means none). blockedRanges: never callable, whatever the list says. retentionHours:
   * how long calls, state changes and webhook attempts are kept. Values come from server configuration, never from the UI.
   */
  public record ServerInfo(String serverName, String listenerBaseUrl, String callers, List<String> webhookHosts,
      List<String> blockedRanges, long retentionHours) {}

  private final ListenerPortHolder listener;
  private final String serverName;
  private final String configuredListenerUrl;
  private final String bindAddress;
  private final CallbackHostPolicy hosts;
  private final Duration retention;

  public ServerInfoController(ListenerPortHolder listener,
      @Value("${mockrift.public.server-name:}") String serverName,
      @Value("${mockrift.public.listener-base-url:}") String configuredListenerUrl,
      @Value("${mockrift.mock-listener.bind-address:127.0.0.1}") String bindAddress,
      @Value("${mockrift.request-log.retention:7d}") Duration retention, CallbackHostPolicy hosts) {
    this.bindAddress = bindAddress == null ? "127.0.0.1" : bindAddress.trim();
    this.retention = retention;
    this.hosts = hosts;
    this.listener = listener;
    this.serverName = serverName == null || serverName.isBlank() ? "Mockrift" : serverName.trim();
    this.configuredListenerUrl = configuredListenerUrl == null ? "" : configuredListenerUrl.trim();
  }

  @GetMapping
  public ServerInfo get(HttpServletRequest request) {
    boolean loopback = bindAddress.equals("127.0.0.1") || bindAddress.equals("::1") || bindAddress.equalsIgnoreCase("localhost");
    String callers = loopback ? "Only this machine can call mocks."
        : "Anything that can reach this server's mock port can call mocks. Network access is controlled by whoever runs the server.";
    return new ServerInfo(serverName, listenerBaseUrl(request), callers, hosts.allowedHosts(),
        List.of("Link-local addresses (including the cloud metadata address 169.254.169.254)", "The unspecified address (0.0.0.0, ::)", "Multicast addresses"),
        retention.toHours());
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
