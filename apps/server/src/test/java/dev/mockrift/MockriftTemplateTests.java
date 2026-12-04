package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Stage 3: templates, import-at-creation, address preview, receiver host check on publish. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftTemplateTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
    registry.add("mockrift.callbacks.allowed-hosts", () -> "receiver.allowed.test");
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> call(String method, String path, String body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
        "http://127.0.0.1:" + env.getProperty("local.server.port") + path)).header("Content-Type", "application/json");
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static String code(JsonNode body) {
    return body.path("error").path("code").asText();
  }

  @Test
  void listsFiveTemplates() throws Exception {
    JsonNode items = mapper.readTree(call("GET", "/api/v1/templates", null).body()).get("items");
    assertThat(items).hasSize(5);
    assertThat(items.findValuesAsText("id")).containsExactly(
        "payment-transfer", "payout-webhook", "card-charge-3ds", "kyc-check", "webhook-only");
  }

  @Test
  void everyTemplateCreatesAValidDraftAndPublishesWithAnAllowedReceiver() throws Exception {
    int n = 0;
    for (String id : new String[] {"payment-transfer", "payout-webhook", "card-charge-3ds", "kyc-check", "webhook-only"}) {
      String name = "From " + id;
      HttpResponse<String> made = call("POST", "/api/v1/sandboxes/from-template",
          "{\"templateId\":\"" + id + "\",\"name\":\"" + name + "\",\"receiverUrl\":\"https://receiver.allowed.test/h\"}");
      assertThat(made.statusCode()).as(made.body()).isEqualTo(201);
      JsonNode body = mapper.readTree(made.body());
      String mockId = body.get("mock").get("id").asText();
      assertThat(body.get("mock").get("draftRevision").asInt()).isEqualTo(1);
      assertThat(body.get("mock").get("signingSecret").asText()).startsWith("whsec_");
      assertThat(body.get("problems")).isEmpty();
      JsonNode validate = mapper.readTree(call("POST", "/api/v1/sandboxes/" + mockId + "/drafts/1/validate", null).body());
      assertThat(validate.get("valid").asBoolean()).as(id + " " + validate).isTrue();
      HttpResponse<String> pub = call("POST", "/api/v1/sandboxes/" + mockId + "/drafts/1/publish", null);
      assertThat(pub.statusCode()).as(id + " " + pub.body()).isEqualTo(200);
      n++;
    }
    assertThat(n).isEqualTo(5);
  }

  @Test
  void aTemplateWithAWebhookCanBeDraftedWithoutAnAllowedHostButNotPublished() throws Exception {
    HttpResponse<String> made = call("POST", "/api/v1/sandboxes/from-template",
        "{\"templateId\":\"payment-transfer\",\"name\":\"Needs receiver\",\"receiverUrl\":\"https://elsewhere.test/h\"}");
    assertThat(made.statusCode()).isEqualTo(201);
    JsonNode body = mapper.readTree(made.body());
    assertThat(body.get("problems").get(0).get("code").asText()).isEqualTo("RECEIVER_NOT_ALLOWED");
    assertThat(body.get("problems").get(0).get("pointer").asText()).isEqualTo("/webhooks/0/url");
    assertThat(body.get("problems").get(0).get("message").asText()).contains("elsewhere.test");

    String id = body.get("mock").get("id").asText();
    HttpResponse<String> pub = call("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(pub.statusCode()).isEqualTo(422);
    JsonNode detail = mapper.readTree(pub.body()).get("error").get("details").get(0);
    assertThat(detail.get("code").asText()).isEqualTo("RECEIVER_NOT_ALLOWED");
    assertThat(detail.get("pointer").asText()).isEqualTo("/webhooks/0/url");
    assertThat(mapper.readTree(call("GET", "/api/v1/sandboxes/" + id, null).body()).get("liveRevision").isNull()).isTrue();
  }

  @Test
  void aTemplateWithoutAWebhookNeedsNoReceiver() throws Exception {
    HttpResponse<String> made = call("POST", "/api/v1/sandboxes/from-template",
        "{\"templateId\":\"kyc-check\",\"name\":\"No receiver\"}");
    assertThat(made.statusCode()).isEqualTo(201);
    String id = mapper.readTree(made.body()).get("mock").get("id").asText();
    assertThat(call("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null).statusCode()).isEqualTo(200);
  }

  @Test
  void anInvalidReceiverUrlIsRejectedBeforeAnythingIsCreated() throws Exception {
    int before = jdbc.queryForObject("SELECT count(*) FROM sandboxes", Integer.class);
    for (String bad : new String[] {"ftp://x.test/h", "https://user:pw@x.test/h", "not a url"}) {
      HttpResponse<String> r = call("POST", "/api/v1/sandboxes/from-template",
          "{\"templateId\":\"payout-webhook\",\"name\":\"Bad receiver\",\"receiverUrl\":\"" + bad + "\"}");
      assertThat(r.statusCode()).as(bad).isEqualTo(400);
      assertThat(code(mapper.readTree(r.body()))).isEqualTo("RECEIVER_URL_INVALID");
    }
    assertThat(jdbc.queryForObject("SELECT count(*) FROM sandboxes", Integer.class)).isEqualTo(before);
    assertThat(code(mapper.readTree(call("POST", "/api/v1/sandboxes/from-template",
        "{\"templateId\":\"nope\",\"name\":\"X\"}").body()))).isEqualTo("TEMPLATE_UNKNOWN");
  }

  @Test
  void slugPreviewSuggestsAFreeAddressAndCreationRejectsACollisionRecoverably() throws Exception {
    JsonNode fresh = mapper.readTree(call("GET", "/api/v1/sandboxes/slug-check?name=Café%20Pay%20(Staging)", null).body());
    assertThat(fresh.get("slug").asText()).isEqualTo("cafe-pay-staging");
    assertThat(fresh.get("available").asBoolean()).isTrue();

    assertThat(call("POST", "/api/v1/sandboxes/from-template",
        "{\"templateId\":\"kyc-check\",\"name\":\"Taken Name\"}").statusCode()).isEqualTo(201);
    JsonNode taken = mapper.readTree(call("GET", "/api/v1/sandboxes/slug-check?name=Taken%20Name", null).body());
    assertThat(taken.get("available").asBoolean()).isFalse();
    assertThat(taken.get("suggestion").asText()).isEqualTo("taken-name-2");

    HttpResponse<String> clash = call("POST", "/api/v1/sandboxes/from-template",
        "{\"templateId\":\"kyc-check\",\"name\":\"Taken Name\"}");
    assertThat(clash.statusCode()).isEqualTo(409);
    JsonNode error = mapper.readTree(clash.body()).get("error");
    assertThat(error.get("code").asText()).isEqualTo("DUPLICATE_SLUG");
    assertThat(error.get("message").asText()).contains("taken-name-2");

    assertThat(mapper.readTree(call("GET", "/api/v1/sandboxes/slug-check?name=%21%21%21", null).body())
        .get("available").asBoolean()).isFalse();
  }

  @Test
  void importCreatesTheMockAndItsFirstDraftAtomicallyOrNothing() throws Exception {
    String openapi = """
        {"openapi":"3.0.3","info":{"title":"x","version":"1"},"paths":{"/pets":{"get":{"responses":{"200":{"description":"ok"}}}}}}""";
    HttpResponse<String> made = call("POST", "/api/v1/sandboxes/from-import",
        mapper.writeValueAsString(java.util.Map.of("name", "Imported pets", "content", openapi, "format", "openapi")));
    assertThat(made.statusCode()).as(made.body()).isEqualTo(201);
    JsonNode body = mapper.readTree(made.body());
    String id = body.get("mock").get("id").asText();
    assertThat(body.get("mock").get("draftRevision").asInt()).isEqualTo(1);
    JsonNode rev = mapper.readTree(call("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null).body());
    assertThat(rev.get("definition").get("endpoints")).hasSize(1);

    int before = jdbc.queryForObject("SELECT count(*) FROM sandboxes", Integer.class);
    HttpResponse<String> bad = call("POST", "/api/v1/sandboxes/from-import",
        mapper.writeValueAsString(java.util.Map.of("name", "Broken import", "content", "{not json", "format", "auto")));
    assertThat(bad.statusCode()).isGreaterThanOrEqualTo(400);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM sandboxes", Integer.class)).isEqualTo(before);
  }
}
