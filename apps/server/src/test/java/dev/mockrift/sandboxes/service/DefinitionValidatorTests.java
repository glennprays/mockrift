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
}
