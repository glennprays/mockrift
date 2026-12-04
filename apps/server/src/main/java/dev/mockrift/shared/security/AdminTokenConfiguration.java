package dev.mockrift.shared.security;

import dev.mockrift.shared.api.RequestBodySizeFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Scopes the access filter to the Tomcat management paths; the WireMock mock port is untouched. */
@Configuration
public class AdminTokenConfiguration {

  @Bean
  FilterRegistrationBean<AccessFilter> accessFilter(AccessPolicy policy, SessionService sessions,
      ApiTokenService tokens) {
    FilterRegistrationBean<AccessFilter> registration =
        new FilterRegistrationBean<>(new AccessFilter(policy, sessions, tokens));
    registration.addUrlPatterns("/api/*", "/actuator/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
    return registration;
  }

  /** Runs after the access filter so an unauthenticated oversized request gets 401, not 413. */
  @Bean
  FilterRegistrationBean<RequestBodySizeFilter> requestBodySizeFilter(
      @Value("${mockrift.security.max-body-bytes:5242880}") long maxBytes) {
    FilterRegistrationBean<RequestBodySizeFilter> registration =
        new FilterRegistrationBean<>(new RequestBodySizeFilter(maxBytes));
    registration.addUrlPatterns("/api/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 11);
    return registration;
  }
}
