package dev.mockrift.shared.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * SPA history fallback: management UI deep links (/mocks/{id}, legacy /sandboxes/{id}, …) are
 * client-side routes, so any unknown non-API GET forwards to static index.html.
 * API paths, actuator, and files with extensions keep their normal handling.
 * No-ops in dev where static assets are absent (Boot then 404s as before).
 */
@Configuration
public class SpaFallbackConfig implements WebMvcConfigurer {

  @Override
  public void addViewControllers(ViewControllerRegistry registry) {
    registry.addViewController("/sandboxes/**").setViewName("forward:/index.html");
    for (String route : new String[] {"/settings", "/traffic", "/faults", "/scenarios", "/activity", "/sign-in"}) {
      registry.addViewController(route).setViewName("forward:/index.html");
    }
    registry.addViewController("/mocks/**").setViewName("forward:/index.html");
  }
}
