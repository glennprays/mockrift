package dev.mockrift.sandboxes.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Validator bean shared by validate and publish paths. */
@Configuration
public class ValidationConfiguration {

  @Bean
  public DefinitionValidator definitionValidator() {
    return new DefinitionValidator();
  }
}
