package dev.mockrift.shared.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Fail-closed counterpart of {@link LoopbackWarnListener}: without an admin token the
 * management server must only be bound to loopback addresses (ADR-0005).
 */
@Component
public class AdminTokenBindEnforcer implements ApplicationListener<WebServerInitializedEvent> {

  static final String MESSAGE = "MOCKRIFT_ADMIN_TOKEN is required when server.address is not loopback";

  @Override
  public void onApplicationEvent(WebServerInitializedEvent event) {
    Environment env = event.getApplicationContext().getEnvironment();
    String token = env.getProperty("mockrift.security.admin-token");
    if (token != null && !token.isBlank()) {
      return;
    }
    String configured = env.getProperty("server.address");
    if (configured == null || configured.isBlank()) {
      throw new IllegalStateException(MESSAGE);
    }
    try {
      for (InetAddress address : InetAddress.getAllByName(configured)) {
        if (!address.isLoopbackAddress()) {
          throw new IllegalStateException(MESSAGE);
        }
      }
    } catch (UnknownHostException e) {
      throw new IllegalStateException(MESSAGE, e);
    }
  }
}
