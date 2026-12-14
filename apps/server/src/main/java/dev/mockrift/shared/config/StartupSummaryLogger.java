package dev.mockrift.shared.config;

import dev.mockrift.mocks.MockListenerConfiguration.ListenerPortHolder;
import dev.mockrift.outbound.CallbackHostPolicy;
import dev.mockrift.shared.security.AccessPolicy;
import dev.mockrift.shared.security.TeamPasswordService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** One readable block once Mockrift is ready: where it listens, which database, how access works. Names no secrets. */
@Component
public class StartupSummaryLogger implements ApplicationListener<ApplicationReadyEvent> {

  private static final Logger log = LoggerFactory.getLogger(StartupSummaryLogger.class);

  @Override
  public void onApplicationEvent(ApplicationReadyEvent event) {
    if (!(event.getApplicationContext() instanceof WebServerApplicationContext web) || web.getWebServer() == null) {
      return;
    }
    ApplicationContext ctx = event.getApplicationContext();
    Environment env = ctx.getEnvironment();
    PublicUrls urls = ctx.getBean(PublicUrls.class);
    String bind = host(env.getProperty("server.address", "0.0.0.0"));
    String listenerBind = host(env.getProperty("mockrift.mock-listener.bind-address", "127.0.0.1"));
    int listenerPort = ctx.getBean(ListenerPortHolder.class).port();
    List<String> webhooks = ctx.getBean(CallbackHostPolicy.class).allowedHosts();

    log.info("""
        Mockrift ready
          Workbench:  http://{}:{}{}
          Mocks:      http://{}:{}/s/<slug>{}
          Database:   {}
          Auth:       {}
          Webhooks:   {}""",
        bind, web.getWebServer().getPort(), publicSuffix(urls.managementOrigins()),
        listenerBind, listenerPort, publicSuffix(urls.listenerUrls()),
        databaseTarget(env), authMode(ctx),
        webhooks.isEmpty() ? "blocked (set MOCKRIFT_CALLBACKS_ALLOWED_HOSTS to allow)" : String.join(", ", webhooks));
  }

  private static String host(String address) {
    String a = address.trim();
    return a.contains(":") && !a.startsWith("[") ? "[" + a + "]" : a;
  }

  private static String publicSuffix(List<String> urls) {
    return urls.isEmpty() ? "" : "  [public: " + String.join(", ", urls) + "]";
  }

  /** host:port/db only: the JDBC URL may carry credentials in its query, so it is never printed as is. */
  static String databaseTarget(Environment env) {
    String target = env.getProperty(MockriftEnvironmentPostProcessor.DB_TARGET);
    if (target != null) {
      return target;
    }
    String url = env.getProperty("spring.datasource.url", "");
    String stripped = url.replaceFirst("^jdbc:postgresql://", "");
    int q = stripped.indexOf('?');
    return q < 0 ? stripped : stripped.substring(0, q);
  }

  private static String authMode(ApplicationContext ctx) {
    boolean team = ctx.getBean(TeamPasswordService.class).configured();
    boolean token = ctx.getBean(AccessPolicy.class).adminTokenConfigured();
    if (team && token) {
      return "team password + admin token";
    }
    return team ? "team password" : token ? "admin token" : "open (localhost only)";
  }
}
