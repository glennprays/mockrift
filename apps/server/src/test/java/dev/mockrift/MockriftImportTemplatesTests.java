package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Workbench v2 slice 6: templates that save for real, import analyze and apply, traffic feed, endpoint from a call. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftImportTemplatesTests {

  private static final String TOKEN = "import-v2-admin-token-0123456789";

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
    registry.add("mockrift.security.admin-token", () -> TOKEN);
    registry.add("mockrift.callbacks.allowed-hosts", () -> "127.0.0.1");
  }

  @Autowired Environment env;
  @Autowired dev.mockrift.mocks.MockListenerConfiguration.ListenerPortHolder listener;
  @Autowired dev.mockrift.mocks.StateMachine machine;
  @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> mgmt(String method, String path, String body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + path)).header("Authorization", "Bearer " + TOKEN);
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> call(String method, String slug, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + listener.port() + "/s/" + slug + path));
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode json(String s) throws Exception {
    return mapper.readTree(s);
  }

  private static final String OPENAPI = """
      {"openapi":"3.0.3","info":{"title":"Pets API","version":"1"},
       "servers":[{"url":"https://example.com"}],
       "paths":{
        "/pets":{
         "get":{"summary":"List pets","responses":{"200":{"description":"ok","content":{"application/json":{"example":{"data":[]}}}}}},
         "post":{"summary":"Add pet","responses":{"201":{"description":"created","content":{"application/json":{"example":{"id":"pet_1","name":"Rex"}}}},
                                                   "422":{"description":"bad","content":{"application/json":{"example":{"error":"bad"}}}}}}},
        "/pets/{id}":{
         "get":{"summary":"Get pet","responses":{"200":{"description":"ok","content":{"application/json":{"example":{"id":"pet_1","name":"Rex"}}}}}},
         "delete":{"summary":"Delete pet","responses":{"204":{"description":"gone"}}}},
        "/upload":{"post":{"summary":"Upload","callbacks":{"done":{}},"responses":{"200":{"description":"ok"}}}}}}
      """;

  @Test
  void everyTemplateCreatesASavedMockThatServesItsFirstEndpoint() throws Exception {
    JsonNode list = json(mgmt("GET", "/api/v1/mock-templates", null).body());
    assertThat(list.path("items")).extracting(n -> n.path("id").asText())
        .containsExactly("payment-transfer", "payout-webhook", "kyc-check", "crud-resource");
    for (JsonNode t : list.path("items")) {
      HttpResponse<String> r = mgmt("POST", "/api/v1/mocks/from-template", "{\"templateId\":\"" + t.path("id").asText() + "\"}");
      assertThat(r.statusCode()).as(t.path("id").asText() + " " + r.body()).isEqualTo(201);
      JsonNode started = json(r.body());
      String id = started.path("mock").path("id").asText();
      JsonNode view = json(mgmt("GET", "/api/v1/mocks/" + id, null).body());
      assertThat(view.path("endpoints").size()).isGreaterThan(0);
      assertThat(started.path("mainEndpointId").asText()).isEqualTo(view.path("endpoints").get(0).path("id").asText());
      assertThat(started.path("signingSecret").asText()).isNotBlank();
      JsonNode revisions = json(mgmt("GET", "/api/v1/mocks/" + id + "/revisions", null).body());
      assertThat(revisions.toString()).contains("template");
    }
  }

  @Test
  void paymentTemplateCreatesATransferThatSettlesAndInsufficientBalanceScenarioPointsAtItsSecondResponse() throws Exception {
    JsonNode started = json(mgmt("POST", "/api/v1/mocks/from-template", "{\"templateId\":\"payment-transfer\",\"name\":\"Pay tpl\"}").body());
    String slug = started.path("mock").path("slug").asText();
    String id = started.path("mock").path("id").asText();
    HttpResponse<String> created = call("POST", slug, "/transfers", "{\"amount\":\"10\",\"currency\":\"IDR\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    String transferId = json(created.body()).path("transferId").asText();
    assertThat(transferId).isNotBlank();
    assertThat(json(call("GET", slug, "/transfers/" + transferId, null).body()).path("status").asText()).isEqualTo("PROCESSING");
    JsonNode view = json(mgmt("GET", "/api/v1/mocks/" + id, null).body());
    JsonNode scenario = null;
    for (JsonNode s : view.path("scenarios")) {
      if ("insufficient-balance".equals(s.path("slug").asText())) {
        scenario = s;
      }
    }
    assertThat(scenario).isNotNull();
    String responseId = scenario.path("effects").get(0).path("params").path("responseId").asText();
    boolean found = false;
    for (JsonNode e : view.path("endpoints")) {
      for (JsonNode r : e.path("responses")) {
        found |= r.path("id").asText().equals(responseId) && r.path("status").asInt() == 402;
      }
    }
    assertThat(found).as("scenario effect points at the 402 response").isTrue();
    HttpResponse<String> declined = call("POST", slug, "/transfers", "{\"amount\":\"5\"}", "Mockrift-Scenario", "insufficient-balance");
    assertThat(declined.statusCode()).isEqualTo(402);
  }

  @Test
  void sendOnAnEndpointThatStoresDataWorksInAFreshPreviewSession() throws Exception {
    JsonNode started = json(mgmt("POST", "/api/v1/mocks/from-template", "{\"templateId\":\"crud-resource\"}").body());
    String id = started.path("mock").path("id").asText();
    JsonNode view = json(mgmt("GET", "/api/v1/mocks/" + id, null).body());
    JsonNode list = null;
    for (JsonNode e : view.path("endpoints")) {
      if (e.path("method").asText().equals("GET") && e.path("path").asText().equals("/items")) {
        list = e;
      }
    }
    assertThat(list).isNotNull();
    String body = mapper.writeValueAsString(java.util.Map.of("mockId", id, "endpointId", list.path("id").asText(), "endpoint", mapper.treeToValue(list, Object.class),
        "request", java.util.Map.of("method", "GET", "path", "/items")));
    HttpResponse<String> r = mgmt("POST", "/api/v1/preview", body);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(json(r.body()).path("status").asInt()).isEqualTo(200);
    assertThat(json(r.body()).path("body").asText()).contains("First item");
    assertThat(json(r.body()).path("sessionKey").asText()).startsWith("preview-");
  }

  @Test
  void serverInfoStatesWhoCanCallWhereWebhooksGoWhatIsBlockedAndRetention() throws Exception {
    JsonNode info = json(mgmt("GET", "/api/v1/server-info", null).body());
    assertThat(info.path("callers").asText()).isEqualTo("Only this machine can call mocks.");
    assertThat(info.path("webhookHosts").toString()).contains("127.0.0.1");
    assertThat(info.path("blockedRanges").toString()).contains("169.254.169.254");
    assertThat(info.path("retentionHours").asLong()).isEqualTo(168);
    assertThat(info.path("listenerBaseUrl").asText()).startsWith("http://");
    assertThat(info.path("listenerUrls").isArray()).isTrue();
    assertThat(info.path("listenerUrls").get(0).asText()).isEqualTo(info.path("listenerBaseUrl").asText());
    assertThat(info.toString()).doesNotContain("MOCKRIFT_");
  }

  @Test
  void importAnalyzeProposesResourcesEndpointsAndListsWhatIsUnsupported() throws Exception {
    JsonNode a = json(mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", OPENAPI))).body());
    assertThat(a.path("analysis").path("format").asText()).isEqualTo("OpenAPI 3");
    assertThat(a.path("analysis").path("title").asText()).isEqualTo("Pets API");
    assertThat(a.path("analysis").path("operations").asInt()).isEqualTo(5);
    java.util.List<String> keys = new java.util.ArrayList<>();
    a.path("analysis").path("rows").forEach(r -> keys.add(r.path("key").asText()));
    assertThat(keys).contains("resource:pets", "endpoint:GET /pets", "endpoint:POST /pets", "endpoint:GET /pets/{id}", "endpoint:DELETE /pets/{id}");
    assertThat(a.path("analysis").path("unsupported").toString()).contains("callbacks").contains("servers");
    for (JsonNode r : a.path("analysis").path("rows")) {
      if (r.path("key").asText().equals("endpoint:POST /pets")) {
        assertThat(r.path("detail").asText()).isEqualTo("2 responses");
      }
    }
  }

  @Test
  void applyingAnImportSavesOneRevisionOfKindImportAndTheEndpointsServe() throws Exception {
    JsonNode a = json(mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", OPENAPI))).body());
    String analysisId = a.path("analysisId").asText();
    HttpResponse<String> r = mgmt("POST", "/api/v1/import/apply", mapper.writeValueAsString(java.util.Map.of("analysisId", analysisId,
        "newMockName", "Pets imported", "include", java.util.List.of("resource:pets", "endpoint:GET /pets", "endpoint:POST /pets", "endpoint:GET /pets/{id}"))));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode applied = json(r.body());
    assertThat(applied.path("created").asInt()).isEqualTo(4);
    String slug = applied.path("mock").path("slug").asText();
    String id = applied.path("mock").path("id").asText();
    HttpResponse<String> list = call("GET", slug, "/pets", null);
    assertThat(list.statusCode()).isEqualTo(200);
    assertThat(call("POST", slug, "/pets", "{\"name\":\"Rex\"}").statusCode()).isEqualTo(201);
    JsonNode revisions = json(mgmt("GET", "/api/v1/mocks/" + id + "/revisions", null).body());
    assertThat(revisions.path("items").get(0).path("kind").asText()).isEqualTo("import");
    assertThat(mgmt("POST", "/api/v1/import/apply", mapper.writeValueAsString(java.util.Map.of("analysisId", analysisId,
        "newMockName", "Again", "include", java.util.List.of("endpoint:GET /pets")))).statusCode()).as("one analysis applies once").isEqualTo(410);
  }

  @Test
  void importingIntoAnExistingMockListsWhatExistsAndKeepsItUnlessReplaceIsSwitchedOn() throws Exception {
    String id = json(mgmt("POST", "/api/v1/mocks", "{\"name\":\"Target\"}").body()).path("mock").path("id").asText();
    String slug = json(mgmt("GET", "/api/v1/mocks/" + id, null).body()).path("mock").path("slug").asText();
    mgmt("POST", "/api/v1/mocks/" + id + "/items/endpoint", """
        {"item":{"name":"Mine","method":"GET","path":"/pets","data":{"action":"none"},
          "responses":[{"status":200,"body":{"mine":true}}]}}""");
    JsonNode a = json(mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", OPENAPI, "mockId", id))).body());
    boolean flagged = false;
    for (JsonNode row : a.path("analysis").path("rows")) {
      if (row.path("key").asText().equals("endpoint:GET /pets")) {
        flagged = row.path("exists").asBoolean();
      }
    }
    assertThat(flagged).isTrue();
    String analysisId = a.path("analysisId").asText();
    HttpResponse<String> kept = mgmt("POST", "/api/v1/import/apply", mapper.writeValueAsString(java.util.Map.of("analysisId", analysisId,
        "mockId", id, "include", java.util.List.of("endpoint:GET /pets", "endpoint:POST /pets"))));
    assertThat(json(kept.body()).path("created").asInt()).isEqualTo(1);
    assertThat(json(call("GET", slug, "/pets", null).body()).path("mine").asBoolean()).isTrue();
    JsonNode b = json(mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", OPENAPI, "mockId", id))).body());
    HttpResponse<String> replaced = mgmt("POST", "/api/v1/import/apply", mapper.writeValueAsString(java.util.Map.of("analysisId", b.path("analysisId").asText(),
        "mockId", id, "include", java.util.List.of("endpoint:GET /pets"), "replace", java.util.List.of("endpoint:GET /pets"))));
    assertThat(json(replaced.body()).path("replaced").asInt()).isEqualTo(1);
    assertThat(json(call("GET", slug, "/pets", null).body()).has("mine")).isFalse();
  }

  @Test
  void postmanCollectionsAreReadAndSwagger2IsRefusedWithATypedError() throws Exception {
    String postman = """
        {"info":{"name":"Orders","schema":"https://schema.getpostman.com/json/collection/v2.1.0/collection.json"},
         "item":[{"name":"Folder","item":[{"name":"Get order","request":{"method":"GET","url":{"path":["orders",":id"]}},
           "response":[{"name":"ok","code":200,"body":"{\\"id\\":\\"o1\\"}"}]}]}]}
        """;
    JsonNode a = json(mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", postman))).body());
    assertThat(a.path("analysis").path("format").asText()).isEqualTo("Postman collection v2.1");
    assertThat(a.path("analysis").path("rows").toString()).contains("GET /orders/{id}");
    HttpResponse<String> old = mgmt("POST", "/api/v1/import/analyze", "{\"text\":\"{\\\"swagger\\\":\\\"2.0\\\",\\\"paths\\\":{}}\"}");
    assertThat(old.statusCode()).isEqualTo(422);
    assertThat(json(old.body()).path("error").path("code").asText()).isEqualTo("IMPORT_UNSUPPORTED");
  }

  @Test
  void anImportThatCannotBeReadSaysWhyInPlainWordsAndNeverQuotesTheParser() throws Exception {
    java.util.function.Function<String, JsonNode> refused = text -> {
      try {
        HttpResponse<String> r = mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", text)));
        assertThat(r.statusCode()).isEqualTo(422);
        return json(r.body()).path("error");
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    };
    HttpResponse<String> blank = mgmt("POST", "/api/v1/import/analyze", "{\"text\":\"   \"}");
    assertThat(blank.statusCode()).isEqualTo(400);
    assertThat(json(blank.body()).path("error").path("message").asText()).isEqualTo("Paste the document, drop a file, or give a URL.");
    JsonNode prose = refused.apply("this is not an api description at all");
    assertThat(prose.path("code").asText()).isEqualTo("DOCUMENT_NOT_OBJECT");
    assertThat(prose.path("message").asText()).isEqualTo("This is not an OpenAPI 3 document or a Postman collection v2.1. A description starts with a JSON or YAML object.");
    JsonNode broken = refused.apply("{\"openapi\": \"3.0.0\", \"secret-token-in-the-body\": [");
    assertThat(broken.path("code").asText()).isEqualTo("DOCUMENT_UNPARSEABLE");
    assertThat(broken.path("message").asText()).startsWith("This is not valid JSON or YAML").doesNotContain("secret-token-in-the-body").doesNotContain("Unexpected");
    JsonNode alias = refused.apply("a: &x 1\nb: *x\n");
    assertThat(alias.path("message").asText()).isEqualTo("YAML anchors and aliases are not supported. Expand them first.");
  }

  @Test
  void urlImportGoesThroughTheOutboundGuard() throws Exception {
    HttpServer doc = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    doc.createContext("/api.json", ex -> {
      byte[] b = OPENAPI.getBytes(StandardCharsets.UTF_8);
      ex.getResponseHeaders().add("Content-Type", "application/json");
      ex.sendResponseHeaders(200, b.length);
      ex.getResponseBody().write(b);
      ex.close();
    });
    doc.start();
    try {
      String url = "http://127.0.0.1:" + doc.getAddress().getPort() + "/api.json";
      HttpResponse<String> ok = mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("url", url)));
      assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
      assertThat(json(ok.body()).path("analysis").path("title").asText()).isEqualTo("Pets API");
      HttpResponse<String> blocked = mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("url", "http://localhost:" + doc.getAddress().getPort() + "/api.json")));
      assertThat(json(blocked.body()).path("error").path("code").asText()).isEqualTo("HOST_NOT_ALLOWED");
      HttpResponse<String> metadata = mgmt("POST", "/api/v1/import/analyze", "{\"url\":\"http://169.254.169.254/latest/meta-data\"}");
      assertThat(json(metadata.body()).path("error").path("code").asText()).isEqualTo("HOST_NOT_ALLOWED");
    } finally {
      doc.stop(0);
    }
  }

  @Test
  void trafficListsCallsStateChangesAndWebhooksAndOffersAnEndpointFromAnUnmatchedCall() throws Exception {
    JsonNode started = json(mgmt("POST", "/api/v1/mocks/from-template", "{\"templateId\":\"payout-webhook\"}").body());
    String id = started.path("mock").path("id").asText();
    String slug = started.path("mock").path("slug").asText();
    JsonNode made = json(call("POST", slug, "/payouts", "{\"amount\":\"7\"}", "Mockrift-Session", "t1").body());
    String payoutId = made.path("payoutId").asText();
    jdbc.update("UPDATE mock_pending_changes SET due_at = now() - interval '1 second' WHERE mock_id = ?::uuid", id);
    machine.runDue(10);
    assertThat(call("GET", slug, "/payouts/" + payoutId + "/lines/9", null, "Mockrift-Session", "t1").statusCode()).isEqualTo(404);

    JsonNode all = json(mgmt("GET", "/api/v1/traffic?mockId=" + id, null).body());
    java.util.List<String> kinds = new java.util.ArrayList<>();
    all.path("items").forEach(r -> kinds.add(r.path("kind").asText()));
    assertThat(kinds).contains("call", "state");
    JsonNode state = null;
    for (JsonNode r : all.path("items")) {
      if (r.path("kind").asText().equals("state")) {
        state = r;
      }
    }
    assertThat(state.path("detail").asText()).isEqualTo("PENDING to PAID");
    assertThat(state.path("session").asText()).isEqualTo("t1");
    assertThat(all.path("sessions").toString()).contains("t1");

    JsonNode onlyState = json(mgmt("GET", "/api/v1/traffic?mockId=" + id + "&kind=state", null).body());
    assertThat(onlyState.path("items")).allMatch(r -> r.path("kind").asText().equals("state"));
    JsonNode bySession = json(mgmt("GET", "/api/v1/traffic?mockId=" + id + "&session=nope", null).body());
    assertThat(bySession.path("items").size()).isZero();

    JsonNode unmatched = json(mgmt("GET", "/api/v1/traffic?mockId=" + id + "&unmatched=true", null).body());
    assertThat(unmatched.path("items").size()).isEqualTo(1);
    JsonNode miss = unmatched.path("items").get(0);
    assertThat(miss.path("matched").asBoolean()).isFalse();
    HttpResponse<String> asEndpointResponse = mgmt("GET", "/api/v1/traffic/" + miss.path("key").asText() + "/as-endpoint", null);
    JsonNode asEndpoint = json(asEndpointResponse.body());
    assertThat(asEndpointResponse.statusCode()).as(asEndpointResponse.body()).isEqualTo(200);
    assertThat(asEndpoint.path("endpoint").path("method").asText()).isEqualTo("GET");
    assertThat(asEndpoint.path("endpoint").path("path").asText()).startsWith("/payouts/").contains("/lines/");
    assertThat(asEndpoint.path("endpoint").path("path").asText()).doesNotContain(payoutId);
    assertThat(asEndpoint.path("source").asText()).contains("/lines/9");
    assertThat(mgmt("GET", "/api/v1/traffic?kind=bogus", null).statusCode()).isEqualTo(400);
  }
}
