package dev.mockrift.sandboxes.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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

  private static String webhookDefinition(String webhooks, String emits) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"w\",\"webhooks\":[" + webhooks + "],"
        + "\"entities\":[{\"type\":\"transfer\",\"states\":[\"PROCESSING\",\"SUCCESS\"],"
        + "\"initialState\":\"PROCESSING\",\"transitions\":[{\"from\":\"PROCESSING\",\"to\":\"SUCCESS\","
        + "\"afterMs\":1000" + emits + "}]}],\"endpoints\":[]}";
  }

  private static final String HOOK = "{\"name\":\"main\",\"url\":\"http://receiver.test:9000/hook\"}";
  private static final String EMITS = ",\"emits\":{\"webhook\":\"main\",\"eventType\":\"transfer.completed\"}";

  static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> webhookRules() {
    return java.util.stream.Stream.of(
        org.junit.jupiter.params.provider.Arguments.of(webhookDefinition(HOOK, ",\"emits\":{\"webhook\":\"nope\",\"eventType\":\"x\"}"),
            "UNKNOWN_WEBHOOK", "/entities/0/transitions/0/emits/webhook"),
        org.junit.jupiter.params.provider.Arguments.of(webhookDefinition(HOOK + "," + HOOK, EMITS),
            "DUPLICATE_WEBHOOK_NAME", "/webhooks/1/name"),
        org.junit.jupiter.params.provider.Arguments.of(
            webhookDefinition("{\"name\":\"main\",\"url\":\"ftp://receiver.test/x\"}", EMITS),
            "INVALID_WEBHOOK_URL", "/webhooks/0/url"),
        org.junit.jupiter.params.provider.Arguments.of(
            webhookDefinition("{\"name\":\"main\",\"url\":\"http://user:pw@receiver.test/x\"}", EMITS),
            "INVALID_WEBHOOK_URL", "/webhooks/0/url"),
        org.junit.jupiter.params.provider.Arguments.of(
            webhookDefinition("{\"name\":\"main\",\"url\":\"http:///x\"}", EMITS),
            "INVALID_WEBHOOK_URL", "/webhooks/0/url"),
        org.junit.jupiter.params.provider.Arguments.of(
            webhookDefinition("{\"name\":\"main\",\"url\":\"http://receiver.test/x\","
                + "\"retry\":{\"initialDelayMs\":5000,\"maxDelayMs\":1000}}", EMITS),
            "RETRY_RANGE", "/webhooks/0/retry/maxDelayMs"));
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.MethodSource("webhookRules")
  void webhookRulesReportCodeAndPointer(String definition, String code, String pointer) throws Exception {
    var result = validate(definition);
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .containsExactly(org.assertj.core.groups.Tuple.tuple(code, pointer));
  }

  @Test
  void validWebhookDefinitionPasses() throws Exception {
    assertThat(validate(webhookDefinition(HOOK, EMITS)).valid()).isTrue();
  }

  @Test
  void rejectsWebhooksOnSchema02() throws Exception {
    var result = validate("{\"schemaVersion\":\"0.2\",\"name\":\"w\",\"webhooks\":[" + HOOK + "],\"endpoints\":[]}");
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .contains(org.assertj.core.groups.Tuple.tuple("SCHEMA_VIOLATION", "/webhooks"));
  }

  private static String faultEndpoint(String faults) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"f\",\"endpoints\":[{\"method\":\"GET\",\"path\":\"/x\","
        + "\"faults\":" + faults + ",\"response\":{\"status\":200}}]}";
  }

  static Stream<Arguments> faultRules() {
    return Stream.of(
        Arguments.of(faultEndpoint("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"status\"}]}"),
            "FAULT_STATUS_REQUIRED", "/endpoints/0/faults/steps/0/status"),
        Arguments.of(faultEndpoint("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"delay\"}]}"),
            "FAULT_DELAY_REQUIRED", "/endpoints/0/faults/steps/0/delayMs"),
        Arguments.of(faultEndpoint("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"delay\",\"delayMs\":5,\"status\":500}]}"),
            "FAULT_FIELD_NOT_ALLOWED", "/endpoints/0/faults/steps/0/status"),
        Arguments.of(faultEndpoint("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"empty_response\",\"delayMs\":5}]}"),
            "FAULT_FIELD_NOT_ALLOWED", "/endpoints/0/faults/steps/0/delayMs"),
        Arguments.of(faultEndpoint("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"timeout\",\"commit\":true}]}"),
            "FAULT_FIELD_NOT_ALLOWED", "/endpoints/0/faults/steps/0/commit"),
        Arguments.of(faultEndpoint("{\"mode\":\"probability\",\"steps\":[{\"kind\":\"none\"}]}"),
            "FAULT_WEIGHT_REQUIRED", "/endpoints/0/faults/steps/0/weight"),
        Arguments.of(faultEndpoint("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"none\",\"weight\":2}]}"),
            "FAULT_WEIGHT_NOT_ALLOWED", "/endpoints/0/faults/steps/0/weight"),
        Arguments.of(faultEndpoint("{\"mode\":\"probability\",\"repeat\":true,\"steps\":[{\"kind\":\"none\",\"weight\":1}]}"),
            "FAULT_REPEAT_NOT_ALLOWED", "/endpoints/0/faults/repeat"));
  }

  @ParameterizedTest
  @MethodSource("faultRules")
  void faultRulesReportCodeAndPointer(String definition, String code, String pointer) throws Exception {
    var result = validate(definition);
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .containsExactly(org.assertj.core.groups.Tuple.tuple(code, pointer));
  }

  @Test
  void validFaultDefinitionPasses() throws Exception {
    assertThat(validate("""
        {"schemaVersion":"0.3","name":"f","endpoints":[
          {"method":"GET","path":"/a","response":{"status":200},
           "faults":{"mode":"sequence","repeat":true,"steps":[{"kind":"status","status":503,"retryAfterSeconds":1},{"kind":"none"}]}},
          {"method":"GET","path":"/b","response":{"status":200},
           "faults":{"mode":"probability","steps":[{"kind":"none","weight":9},{"kind":"delay","delayMs":2000,"weight":1}]}}]}
        """).valid()).isTrue();
  }

  @Test
  void rejectsFaultsOnSchema02() throws Exception {
    var result = validate("""
        {"schemaVersion":"0.2","name":"old","endpoints":[
          {"method":"GET","path":"/x","response":{"status":200},
           "faults":{"mode":"sequence","steps":[{"kind":"none"}]}}]}
        """);
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .contains(org.assertj.core.groups.Tuple.tuple("SCHEMA_VIOLATION", "/endpoints/0/faults"));
  }

  private static final String ENTITY = """
      {"type":"transfer","states":["PROCESSING","SUCCESS"],"initialState":"PROCESSING",
       "transitions":[{"from":"PROCESSING","to":"SUCCESS","afterMs":1000}]}""";

  private static String withEntities(String entities) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"s\",\"entities\":[" + entities + "],\"endpoints\":[]}";
  }

  private static String withEndpoint(String endpoint) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"s\",\"entities\":[" + ENTITY + "],\"endpoints\":[" + endpoint + "]}";
  }

  static Stream<Arguments> entityRuleViolations() {
    return Stream.of(
        Arguments.of(withEntities(ENTITY + "," + ENTITY),
            "DUPLICATE_ENTITY_TYPE", "/entities/1/type"),
        Arguments.of(withEntities("{\"type\":\"t\",\"states\":[\"A\",\"B\"],\"initialState\":\"C\"}"),
            "UNKNOWN_STATE", "/entities/0/initialState"),
        Arguments.of(withEntities("{\"type\":\"t\",\"states\":[\"A\",\"B\"],\"initialState\":\"A\","
                + "\"transitions\":[{\"from\":\"C\",\"to\":\"B\",\"afterMs\":1}]}"),
            "UNKNOWN_STATE", "/entities/0/transitions/0/from"),
        Arguments.of(withEntities("{\"type\":\"t\",\"states\":[\"A\",\"B\"],\"initialState\":\"A\","
                + "\"transitions\":[{\"from\":\"A\",\"to\":\"C\",\"afterMs\":1}]}"),
            "UNKNOWN_STATE", "/entities/0/transitions/0/to"),
        Arguments.of(withEntities("{\"type\":\"t\",\"states\":[\"A\",\"B\"],\"initialState\":\"A\","
                + "\"transitions\":[{\"from\":\"A\",\"to\":\"A\",\"afterMs\":1}]}"),
            "SELF_TRANSITION", "/entities/0/transitions/0/to"),
        Arguments.of(withEntities("{\"type\":\"t\",\"states\":[\"A\",\"B\",\"C\"],\"initialState\":\"A\","
                + "\"transitions\":[{\"from\":\"A\",\"to\":\"B\",\"afterMs\":1},{\"from\":\"A\",\"to\":\"C\",\"afterMs\":1}]}"),
            "AMBIGUOUS_TRANSITION", "/entities/0/transitions/1/from"),
        Arguments.of(withEntities("{\"type\":\"t\",\"states\":[\"A\",\"B\"],\"initialState\":\"A\","
                + "\"transitions\":[{\"from\":\"A\",\"to\":\"B\",\"afterMs\":1},{\"from\":\"B\",\"to\":\"A\",\"afterMs\":1}]}"),
            "TRANSITION_CYCLE", "/entities/0/transitions"),
        Arguments.of(withEndpoint("{\"method\":\"POST\",\"path\":\"/t\",\"entity\":{\"type\":\"payout\",\"action\":\"create\"},"
                + "\"response\":{\"status\":202}}"),
            "UNKNOWN_ENTITY_TYPE", "/endpoints/0/entity/type"),
        Arguments.of(withEndpoint("{\"method\":\"GET\",\"path\":\"/t/{id}\",\"entity\":{\"type\":\"transfer\",\"action\":\"read\"},"
                + "\"response\":{\"status\":200}}"),
            "KEY_PARAM_REQUIRED", "/endpoints/0/entity/keyPathParam"),
        Arguments.of(withEndpoint("{\"method\":\"GET\",\"path\":\"/t/{id}\","
                + "\"entity\":{\"type\":\"transfer\",\"action\":\"read\",\"keyPathParam\":\"ref\"},"
                + "\"response\":{\"status\":200}}"),
            "KEY_PARAM_NOT_IN_PATH", "/endpoints/0/entity/keyPathParam"),
        Arguments.of(withEndpoint("{\"method\":\"POST\",\"path\":\"/t\","
                + "\"entity\":{\"type\":\"transfer\",\"action\":\"create\",\"keyPathParam\":\"id\"},"
                + "\"response\":{\"status\":202}}"),
            "KEY_PARAM_NOT_ALLOWED", "/endpoints/0/entity/keyPathParam"),
        Arguments.of(withEndpoint("{\"method\":\"PUT\",\"path\":\"/t\",\"entity\":{\"type\":\"transfer\",\"action\":\"create\"},"
                + "\"response\":{\"status\":202}}"),
            "ENTITY_METHOD_NOT_ALLOWED", "/endpoints/0/method"),
        Arguments.of(withEndpoint("{\"method\":\"POST\",\"path\":\"/t\",\"entity\":{\"type\":\"transfer\",\"action\":\"create\"},"
                + "\"match\":{\"query\":{\"a\":\"1\"}},\"response\":{\"status\":202}}"),
            "ENTITY_MATCH_NOT_ALLOWED", "/endpoints/0/match"),
        Arguments.of(withEndpoint("{\"method\":\"GET\",\"path\":\"/t/{id}\","
                + "\"entity\":{\"type\":\"transfer\",\"action\":\"read\",\"keyPathParam\":\"id\",\"idempotencyKey\":\"required\"},"
                + "\"response\":{\"status\":200}}"),
            "IDEMPOTENCY_KEY_NOT_ALLOWED", "/endpoints/0/entity/idempotencyKey"));
  }

  @ParameterizedTest(name = "{1} at {2}")
  @MethodSource("entityRuleViolations")
  void entityRulesReportCodeAndPointer(String definition, String code, String pointer) throws Exception {
    var result = validate(definition);
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .containsExactly(org.assertj.core.groups.Tuple.tuple(code, pointer));
  }

  @Test
  void instanceTemplateRequiresEntityEndpoint() throws Exception {
    var result = validate(withEndpoint(
        "{\"method\":\"GET\",\"path\":\"/x\",\"response\":{\"status\":200,\"bodyJson\":{\"s\":\"{{instance.state}}\"}}}"));
    assertThat(result.errors())
        .extracting(DefinitionValidator.ValidationError::code, DefinitionValidator.ValidationError::pointer)
        .containsExactly(org.assertj.core.groups.Tuple.tuple(
            "INSTANCE_TEMPLATE_WITHOUT_ENTITY", "/endpoints/0/response/bodyJson/s"));

    var unknownField = validate(withEndpoint(
        "{\"method\":\"POST\",\"path\":\"/t\",\"entity\":{\"type\":\"transfer\",\"action\":\"create\"},"
            + "\"response\":{\"status\":202,\"bodyJson\":{\"s\":\"{{instance.secret}}\"}}}"));
    assertThat(unknownField.errors())
        .extracting(DefinitionValidator.ValidationError::code)
        .containsExactly("TEMPLATE_HELPER_NOT_ALLOWED");
  }

  @Test
  void validStatefulDefinitionPasses() throws Exception {
    var result = validate("""
        {"schemaVersion":"0.3","name":"payments",
         "entities":[{"type":"transfer","states":["PROCESSING","SETTLING","SUCCESS"],"initialState":"PROCESSING",
           "transitions":[{"from":"PROCESSING","to":"SETTLING","afterMs":10000},
                          {"from":"SETTLING","to":"SUCCESS","afterMs":2000}]}],
         "endpoints":[
           {"method":"POST","path":"/transfers","entity":{"type":"transfer","action":"create","idempotencyKey":"required"},
            "response":{"status":202,"bodyJson":{"transferId":"{{instance.key}}","status":"{{instance.state}}",
              "referenceId":"{{jsonPath request.body '$.referenceId'}}"}}},
           {"method":"GET","path":"/transfers/{id}","entity":{"type":"transfer","action":"read","keyPathParam":"id"},
            "response":{"status":200,"bodyJson":{"transferId":"{{instance.key}}","status":"{{instance.state}}",
              "updatedAt":"{{instance.updatedAt}}"}}}]}
        """);
    assertThat(result.valid()).as("validation errors: %s", result.errors()).isTrue();
  }

  private static DefinitionValidator.ValidationResult validate(String json) throws Exception {
    Map<String, Object> definition = new ObjectMapper().readValue(json, new TypeReference<Map<String, Object>>() {});
    return new DefinitionValidator().validate(definition);
  }
}
