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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * P1-02 acceptance: published definitions serve on the embedded listener —
 * exact match with templated body, specificity precedence, declaration-order
 * tiebreak, NO_MATCH fallback, delay, republish swap, archive removal.
 * P2-01: the real background transition worker commits a due transition.
 *
 * The worker polls the database, so this context is closed after the class
 * (@DirtiesContext) instead of staying cached against a stopped container.
 * @Testcontainers is declared first so its afterAll (container stop) runs
 * after Spring's (context close).
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.test.annotation.DirtiesContext
class MockriftServingTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void datasourceProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
  }

  @Autowired
  Environment env;

  @Autowired
  dev.mockrift.simulation.service.ServingService servingService;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private int mgmtPort() {
    return Integer.parseInt(env.getProperty("local.server.port"));
  }

  @Autowired
  dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listenerPortHolder;

  private int listenerPort() {
    return listenerPortHolder.port();
  }

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + mgmtPort() + path))
        .header("Content-Type", "application/json");
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> mock(HttpRequest request) throws Exception {
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode json(String body) throws Exception {
    return mapper.readTree(body);
  }

  /** Creates a sandbox, opens a draft, uploads the definition, publishes. Returns sandbox id. */
  private String publishDefinition(String slug, String definition) throws Exception {
    String id = json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"" + slug + "\"}").body())
        .get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    HttpResponse<String> put = mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", definition, "If-Match", etag);
    assertThat(put.statusCode()).isEqualTo(200);
    HttpResponse<String> publish = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    if (publish.statusCode() != 200) {
      throw new IllegalStateException("publish failed " + publish.statusCode() + ": " + publish.body());
    }
    return id;
  }

  @Test
  void exactMatchTemplatedBodyAndFallback() throws Exception {
    publishDefinition("serving-basic", """
        {"schemaVersion":"0.2","name":"basic","endpoints":[
          {"method":"POST","path":"/transfers","response":{"status":202,
           "headers":{"X-Mock":"1"},
           "bodyJson":{"transferId":"{{randomValue type='UUID'}}","got":"{{request.query.msg}}"},"delayMs":0}}]}
        """);

    // matched POST with query param -> 202 + templated body
    HttpResponse<String> hit = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-basic/transfers?msg=hi"))
        .POST(HttpRequest.BodyPublishers.ofString("{}")).build());
    assertThat(hit.statusCode()).isEqualTo(202);
    assertThat(hit.headers().firstValue("X-Mock").orElse("")).isEqualTo("1");
    assertThat(hit.headers().firstValue("Content-Type").orElse("")).contains("application/json");
    JsonNode body = json(hit.body());
    assertThat(body.get("got").asText()).isEqualTo("hi");
    assertThat(body.get("transferId").asText()).isNotBlank();

    // unmatched path -> NO_MATCH envelope with a fresh requestId per response
    HttpResponse<String> miss = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-basic/nope")).GET().build());
    assertThat(miss.statusCode()).isEqualTo(404);
    JsonNode missBody = json(miss.body());
    assertThat(missBody.get("error").get("code").asText()).isEqualTo("NO_MATCH");
    String firstRequestId = missBody.get("error").get("requestId").asText();

    HttpResponse<String> missAgain = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-basic/nope")).GET().build());
    assertThat(missAgain.statusCode()).isEqualTo(404);
    JsonNode missAgainBody = json(missAgain.body());
    assertThat(missAgainBody.get("error").get("code").asText()).isEqualTo("NO_MATCH");
    String secondRequestId = missAgainBody.get("error").get("requestId").asText();

    assertThat(java.util.UUID.fromString(firstRequestId)).isNotNull();
    assertThat(java.util.UUID.fromString(secondRequestId)).isNotNull();
    assertThat(secondRequestId).isNotEqualTo(firstRequestId);
  }

  @Test
  void specificityBeatsGenericAndTiebreaksByDeclarationOrder() throws Exception {
    publishDefinition("serving-prec", """
        {"schemaVersion":"0.2","name":"prec","endpoints":[
          {"method":"GET","path":"/things","response":{"status":200,"body":"generic"}},
          {"method":"GET","path":"/things","match":{"query":{"color":"red"}},
           "response":{"status":200,"body":"specific"}}
        ]}
        """);

    HttpResponse<String> specific = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-prec/things?color=red")).GET().build());
    assertThat(specific.statusCode()).isEqualTo(200);
    assertThat(specific.body()).isEqualTo("specific");

    HttpResponse<String> generic = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-prec/things?color=blue")).GET().build());
    assertThat(generic.statusCode()).isEqualTo(200);
    assertThat(generic.body()).isEqualTo("generic");

    // equal condition count (1 each), different conditions -> equal priority;
    // WireMock serves the earlier declaration
    publishDefinition("serving-tie", """
        {"schemaVersion":"0.2","name":"tie","endpoints":[
          {"method":"GET","path":"/t","match":{"query":{"a":"1"}},
           "response":{"status":200,"body":"first"}},
          {"method":"GET","path":"/t","match":{"headers":{"X-B":"2"}},
           "response":{"status":410,"body":"second"}}
        ]}
        """);
    HttpResponse<String> tie = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-tie/t?a=1"))
        .header("X-B", "2").GET().build());
    assertThat(tie.statusCode()).isEqualTo(200);
    assertThat(tie.body()).isEqualTo("first");
  }

  @Test
  void headerAndBodyJsonPathMatchingApply() throws Exception {
    publishDefinition("serving-match", """
        {"schemaVersion":"0.2","name":"match","endpoints":[
          {"method":"POST","path":"/pay",
           "match":{"headers":{"X-Channel":"app"},"bodyJsonPath":{"$.currency":"IDR"}},
           "response":{"status":200,"body":"matched"}}
        ]}
        """);

    HttpResponse<String> hit = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-match/pay"))
        .header("X-Channel", "app")
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString("{\"currency\":\"IDR\",\"amount\":10}")).build());
    assertThat(hit.statusCode()).isEqualTo(200);
    assertThat(hit.body()).isEqualTo("matched");

    // wrong currency -> falls through to NO_MATCH
    HttpResponse<String> wrong = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-match/pay"))
        .header("X-Channel", "app")
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString("{\"currency\":\"USD\"}")).build());
    assertThat(wrong.statusCode()).isEqualTo(404);
    assertThat(json(wrong.body()).get("error").get("code").asText()).isEqualTo("NO_MATCH");
  }

  @Test
  void delayIsApplied() throws Exception {
    publishDefinition("serving-delay", """
        {"schemaVersion":"0.2","name":"delay","endpoints":[
          {"method":"GET","path":"/slow","response":{"status":200,"body":"ok","delayMs":400}}
        ]}
        """);
    long start = System.nanoTime();
    HttpResponse<String> slow = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-delay/slow")).GET().build());
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;
    assertThat(slow.statusCode()).isEqualTo(200);
    assertThat(elapsedMs).isGreaterThanOrEqualTo(350);
  }

  @Test
  void republishSwapsDefinitionsAndArchiveRemovesStubs() throws Exception {
    String id = publishDefinition("serving-swap", """
        {"schemaVersion":"0.2","name":"swap","endpoints":[
          {"method":"GET","path":"/status","response":{"status":200,"body":"v1"}}
        ]}
        """);

    HttpResponse<String> v1 = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-swap/status")).GET().build());
    assertThat(v1.body()).isEqualTo("v1");

    // draft revision 2 copied from 1, edit, publish -> new behavior served
    HttpResponse<String> draft2 = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{\"fromRevision\":1}");
    assertThat(draft2.statusCode()).isEqualTo(201);
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/2", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    HttpResponse<String> put = mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/2", """
        {"schemaVersion":"0.2","name":"swap","endpoints":[
          {"method":"GET","path":"/status","response":{"status":200,"body":"v2"}}
        ]}
        """, "If-Match", etag);
    assertThat(put.statusCode()).isEqualTo(200);
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/2/publish", null).statusCode()).isEqualTo(200);

    HttpResponse<String> v2 = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-swap/status")).GET().build());
    assertThat(v2.body()).isEqualTo("v2");

    // archive -> stubs removed -> NO_MATCH envelope
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/archive", null).statusCode()).isEqualTo(200);
    HttpResponse<String> archived = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-swap/status")).GET().build());
    assertThat(archived.statusCode()).isEqualTo(404);
    assertThat(json(archived.body()).get("error").get("code").asText()).isEqualTo("NO_MATCH");

    // archive must remove ALL sandbox stubs (metadata key consistency: endpoint
    // stubs are tagged with the sandbox UUID, not slug)
    long remaining = servingService.allSandboxStubs(java.util.UUID.fromString(id)).size();
    assertThat(remaining).as("stubs remaining after archive").isZero();
  }

  @Test
  void republishDoesNotAccumulateStubs() throws Exception {
    String id = publishDefinition("serving-accum", """
        {"schemaVersion":"0.2","name":"accum","endpoints":[
          {"method":"GET","path":"/one","response":{"status":200,"body":"1"}}
        ]}
        """);
    // republish once more (draft 2 from 1, publish unchanged)
    HttpResponse<String> draft2 = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{\"fromRevision\":1}");
    assertThat(draft2.statusCode()).isEqualTo(201);
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/2/publish", null).statusCode()).isEqualTo(200);

    // exactly one endpoint stub
    assertThat(servingService.allSandboxStubs(java.util.UUID.fromString(id))).hasSize(1);
  }

  @Test
  void pathTemplateEndpointsRoute() throws Exception {
    publishDefinition("serving-tpl", """
        {"schemaVersion":"0.2","name":"tpl","endpoints":[
          {"method":"GET","path":"/transfers/{id}","response":{"status":200,"bodyJson":{"id":"{{request.path.id}}"}}}
        ]}
        """);
    HttpResponse<String> hit = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-tpl/transfers/abc")).GET().build());
    assertThat(hit.statusCode()).isEqualTo(200);
    JsonNode body = json(hit.body());
    assertThat(body.get("id").asText()).isEqualTo("abc");
  }

  @Test
  void backgroundWorkerCommitsTransitions() throws Exception {
    publishDefinition("serving-worker", """
        {"schemaVersion":"0.3","name":"worker",
         "entities":[{"type":"job","states":["QUEUED","DONE"],"initialState":"QUEUED",
           "transitions":[{"from":"QUEUED","to":"DONE","afterMs":300}]}],
         "endpoints":[
           {"method":"POST","path":"/jobs","entity":{"type":"job","action":"create"},
            "response":{"status":202,"bodyJson":{"id":"{{instance.key}}","state":"{{instance.state}}"}}},
           {"method":"GET","path":"/jobs/{id}","entity":{"type":"job","action":"read","keyPathParam":"id"},
            "response":{"status":200,"bodyJson":{"state":"{{instance.state}}"}}}]}
        """);
    HttpResponse<String> created = mock(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-worker/jobs"))
        .POST(HttpRequest.BodyPublishers.ofString("{}")).build());
    assertThat(created.statusCode()).isEqualTo(202);
    String id = json(created.body()).get("id").asText();

    org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5)).untilAsserted(() -> {
      HttpResponse<String> read = mock(HttpRequest.newBuilder(
          URI.create("http://127.0.0.1:" + listenerPort() + "/s/serving-worker/jobs/" + id)).GET().build());
      assertThat(read.statusCode()).isEqualTo(200);
      assertThat(json(read.body()).get("state").asText()).isEqualTo("DONE");
    });
  }
}
