package dev.mockrift.sandboxes.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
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

  @Test
  void paymentExampleValidatesAgainstCurrentSchema() throws Exception {
    Map<String, Object> definition = new ObjectMapper().readValue(
        Path.of("..", "..", "examples", "payment-provider", "scenario.json").toFile(),
        new TypeReference<Map<String, Object>>() {});
    var result = new DefinitionValidator().validate(definition);
    assertThat(result.valid()).as("validation errors: %s", result.errors()).isTrue();
  }

  @Test
  void classpathSchemaMatchesContractFile() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    JsonNode contract = mapper.readTree(Path.of("..", "..", "contracts", "scenario-schema.json").toFile());
    JsonNode classpath;
    try (InputStream in = DefinitionValidatorTests.class.getResourceAsStream("/schema/scenario-schema.json")) {
      assertThat(in).as("classpath /schema/scenario-schema.json").isNotNull();
      classpath = mapper.readTree(in);
    }
    assertThat(classpath).isEqualTo(contract);
  }
}
