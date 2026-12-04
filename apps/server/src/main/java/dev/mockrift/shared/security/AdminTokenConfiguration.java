package dev.mockrift.shared.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Scopes the admin-token filter to the Tomcat management paths; the WireMock mock port is untouched. */
@Configuration
public class AdminTokenConfiguration {

  @Bean
  FilterRegistrationBean<AdminTokenFilter> adminTokenFilter(
      @Value("${mockrift.security.admin-token:}") String token) {
    FilterRegistrationBean<AdminTokenFilter> registration = new FilterRegistrationBean<>(new AdminTokenFilter(token));
    registration.addUrlPatterns("/api/*", "/actuator/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
    return registration;
  }
}
