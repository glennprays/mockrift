package dev.mockrift.shared.time;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Single source of wall-clock time. Every timestamp the server writes is read
 * from this bean, so tests can substitute a controllable clock.
 */
@Configuration
public class ClockConfiguration {

  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
