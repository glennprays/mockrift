package dev.mockrift.shared.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * Tripwire for ADR-0005: warn when the Workbench listens beyond localhost while no authentication is configured.
 * With a team password or admin token configured there is nothing to warn about.
 */
@Component
public class LoopbackWarnListener implements ApplicationListener<WebServerInitializedEvent> {

  static final String MESSAGE = "Mockrift is listening beyond localhost without authentication. "
      + "Set MOCKRIFT_TEAM_PASSWORD or MOCKRIFT_ADMIN_TOKEN, or set MOCKRIFT_BIND_ADDRESS=127.0.0.1.";

  private static final Logger log = LoggerFactory.getLogger(LoopbackWarnListener.class);

  @Override
  public void onApplicationEvent(WebServerInitializedEvent event) {
    if (event.getApplicationContext().getBean(AccessPolicy.class).authRequired()) {
      return;
    }
    String configured = event.getApplicationContext().getEnvironment().getProperty("server.address");
    if (configured == null || configured.isBlank()) {
      log.warn(MESSAGE);
      return;
    }
    try {
      for (InetAddress address : InetAddress.getAllByName(configured.trim())) {
        if (!address.isLoopbackAddress()) {
          log.warn(MESSAGE);
          return;
        }
      }
    } catch (UnknownHostException e) {
      log.warn(MESSAGE);
    }
  }
}
