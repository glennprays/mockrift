package dev.mockrift.shared.api;

import dev.mockrift.mocks.MockListenerConfiguration.ListenerPortHolder;
import dev.mockrift.outbound.CallbackHostPolicy;
import dev.mockrift.shared.config.PublicUrls;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Facts the UI shows next to every mock: the server's name and the public base URLs of the mock listener.
 * The listener URL is the configured public URL matching the addressed host, or else the host the browser used plus the
 * listener port. Forwarded headers are never read.
 */
@RestController
@RequestMapping("/api/v1/server-info")
public class ServerInfoController {

  /**
   * The read-only Server section of Settings. listenerUrls: every configured mock base URL (listenerBaseUrl is the one
   * for this request). callers: who can reach mocks on the network. webhookHosts: where webhooks may be sent (operator
   * list; empty means none). blockedRanges: never callable, whatever the list says. retentionHours: how long calls, state
   * changes and webhook attempts are kept. Values come from server configuration, never from the UI.
   */
  public record ServerInfo(String serverName, String listenerBaseUrl, List<String> listenerUrls, String callers,
      List<String> webhookHosts, List<String> blockedRanges, long retentionHours) {}

  private final ListenerPortHolder listener;
  private final String serverName;
  private final PublicUrls publicUrls;
  private final boolean loopbackListener;
  private final CallbackHostPolicy hosts;
  private final Duration retention;

  public ServerInfoController(ListenerPortHolder listener,
      @Value("${mockrift.public.server-name:}") String serverName, PublicUrls publicUrls,
      @Value("${mockrift.mock-listener.bind-address:127.0.0.1}") String bindAddress,
      @Value("${mockrift.request-log.retention:7d}") Duration retention, CallbackHostPolicy hosts) {
    this.loopbackListener = allLoopback(bindAddress == null ? "127.0.0.1" : bindAddress.trim());
    this.retention = retention;
    this.hosts = hosts;
    this.listener = listener;
    this.publicUrls = publicUrls;
    this.serverName = serverName == null || serverName.isBlank() ? "Mockrift" : serverName.trim();
  }

  @GetMapping
  public ServerInfo get(HttpServletRequest request) {
    String callers = loopbackListener ? "Only this machine can call mocks."
        : "Anything that can reach this server's mock port can call mocks. Network access is controlled by whoever runs the server.";
    int port = listener.port();
    return new ServerInfo(serverName, publicUrls.listenerBaseUrl(request, port),
        publicUrls.effectiveListenerUrls(request, port), callers, hosts.allowedHosts(),
        List.of("Link-local addresses (including the cloud metadata address 169.254.169.254)", "The unspecified address (0.0.0.0, ::)", "Multicast addresses"),
        retention.toHours());
  }

  private static boolean allLoopback(String address) {
    if (address.isEmpty()) {
      return false;
    }
    try {
      for (InetAddress a : InetAddress.getAllByName(address)) {
        if (!a.isLoopbackAddress()) {
          return false;
        }
      }
      return true;
    } catch (UnknownHostException e) {
      return false;
    }
  }
}
