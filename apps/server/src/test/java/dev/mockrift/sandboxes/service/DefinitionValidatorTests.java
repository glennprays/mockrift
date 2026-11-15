package dev.mockrift.sandboxes.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DefinitionValidatorTests {

  @Test
  void convertsSchemaValidatorLocationsToJsonPointers() {
    assertThat(DefinitionValidator.toJsonPointer("$.endpoints[0].response.delayMs"))
        .isEqualTo("/endpoints/0/response/delayMs");
    assertThat(DefinitionValidator.toJsonPointer("$"))
        .isEqualTo("");
  }

  @Test
  void uuidHelperIsWhitelisted() {
    DefinitionValidator validator = new DefinitionValidator();
    var result = validator.validate(java.util.Map.of(
        "schemaVersion", "0.2",
        "name", "uuid ok",
        "endpoints", java.util.List.of(
            java.util.Map.of(
                "method", "GET",
                "path", "/x",
                "response", java.util.Map.of(
                    "status", 200,
                    "bodyJson", java.util.Map.of("id", "{{uuid}}"))))));
    org.assertj.core.api.Assertions.assertThat(result.valid()).isTrue();
  }

  @Test
  void randomValueAndNowRemainWhitelisted() {
    DefinitionValidator validator = new DefinitionValidator();
    var result = validator.validate(java.util.Map.of(
        "schemaVersion", "0.2",
        "name", "helpers ok",
        "endpoints", java.util.List.of(
            java.util.Map.of(
                "method", "GET",
                "path", "/x",
                "response", java.util.Map.of(
                    "status", 200,
                    "bodyJson", java.util.Map.of(
                        "a", "{{randomValue type='ALPHANUMERIC' length=8}}",
                        "b", "{{now}}"))))));
    org.assertj.core.api.Assertions.assertThat(result.valid()).isTrue();
  }
}
