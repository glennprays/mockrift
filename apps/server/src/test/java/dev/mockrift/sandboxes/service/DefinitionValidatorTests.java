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

  @Test
  void acceptsStatelessDefinitionOnSchema03() throws Exception {
    var result = validate("""
        {"schemaVersion":"0.3","name":"stateless","endpoints":[
          {"method":"GET","path":"/x","response":{"status":200}}]}
        """);
    assertThat(result.valid()).as("validation errors: %s", result.errors()).isTrue();
  }

  @Test
  void rejectsEntitiesOnSchema02() throws Exception {
    var result = validate("""
        {"schemaVersion":"0.2","name":"old","endpoints":[],
         "entities":[{"type":"transfer","states":["A"],"initialState":"A"}]}
        """);
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .contains(org.assertj.core.groups.Tuple.tuple("SCHEMA_VIOLATION", "/entities"));
  }

  @Test
  void rejectsEndpointEntityOnSchema02() throws Exception {
    var result = validate("""
        {"schemaVersion":"0.2","name":"old","endpoints":[
          {"method":"POST","path":"/t","entity":{"type":"transfer","action":"create"},
           "response":{"status":202}}]}
        """);
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .contains(org.assertj.core.groups.Tuple.tuple("SCHEMA_VIOLATION", "/endpoints/0/entity"));
  }

  @Test
  void rejectsUnknownSchemaVersion() throws Exception {
    var result = validate("""
        {"schemaVersion":"0.4","name":"future","endpoints":[]}
        """);
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .contains(org.assertj.core.groups.Tuple.tuple("SCHEMA_VIOLATION", "/schemaVersion"));
  }

  private static DefinitionValidator.ValidationResult validate(String json) throws Exception {
    Map<String, Object> definition = new ObjectMapper().readValue(json, new TypeReference<Map<String, Object>>() {});
    return new DefinitionValidator().validate(definition);
  }
}
