package dev.mockrift.shared.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Tripwire for ADR-0005: warn when the server binds a non-loopback address
 * while no authentication is configured. Phase 0 has no auth, so any
 * non-loopback bind (or unset address = all interfaces) warns.
 */
@Component
public class LoopbackWarnListener implements ApplicationListener<WebServerInitializedEvent> {

  private static final Logger log = LoggerFactory.getLogger(LoopbackWarnListener.class);

  @Override
  public void onApplicationEvent(WebServerInitializedEvent event) {
    Environment env = event.getApplicationContext().getEnvironment();
    String configured = env.getProperty("server.address");
    if (configured == null || configured.isBlank()) {
      log.warn("Server address not set: listening on all interfaces while no authentication is configured. "
          + "Mockrift is local-only software by default; network exposure is your responsibility.");
      return;
    }
    try {
      InetAddress address = InetAddress.getByName(configured);
      if (!address.isLoopbackAddress()) {
        log.warn("Server bound to non-loopback address [{}] while no authentication is configured. "
            + "Mockrift is local-only software by default; network exposure is your responsibility.", configured);
      }
    } catch (UnknownHostException e) {
      log.warn("Server address [{}] could not be resolved; cannot verify loopback posture "
          + "while no authentication is configured.", configured);
    }
  }
}
