package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** P2-03 import/export (ADR-0009). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ImportExportTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
  }

  @Autowired Environment env;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();
  private static final AtomicInteger counter = new AtomicInteger();

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
            "http://127.0.0.1:" + env.getProperty("local.server.port") + path))
        .header("Content-Type", "application/json");
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** Creates a sandbox with draft revision 1 and returns its id. */
  private String draft() throws Exception {
    String slug = "imp-" + counter.incrementAndGet();
    HttpResponse<String> created = mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"" + slug + "\"}");
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    String id = mapper.readTree(created.body())
        .get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    return id;
  }

  private String etag(String id) throws Exception {
    return mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
  }

  private HttpResponse<String> importDoc(String id, String content, String format) throws Exception {
    ObjectNode body = mapper.createObjectNode().put("content", content);
    if (format != null) {
      body.put("format", format);
    }
    return mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/import", body.toString(), "If-Match", etag(id));
  }

  private static final String MOCKRIFT_JSON = """
      {"schemaVersion":"0.3","name":"m","endpoints":[{"id":"ep-9","method":"GET","path":"/a","response":{"status":200,"body":"ok"}}]}""";

  private static final String MOCKRIFT_YAML = """
      schemaVersion: "0.3"
      name: m
      endpoints:
        - method: GET
          path: /a
          response:
            status: 200
            body: ok
      """;

  private static final String OPENAPI = """
      openapi: 3.0.3
      info:
        title: Pets
        version: "1"
      security:
        - key: []
      paths:
        /pets:
          get:
            parameters:
              - name: limit
                in: query
            responses:
              "200":
                description: ok
                content:
                  application/json:
                    schema:
                      $ref: "#/components/schemas/Pet"
          post:
            security:
              - key: []
            responses:
              "201":
                description: created
                content:
                  application/json:
                    example:
                      id: 7
        /pets/{id}:
          delete:
            responses:
              "204":
                description: gone
      components:
        schemas:
          Pet:
            type: object
            properties:
              name:
                type: string
              tag:
                $ref: "#/components/schemas/Pet"
      """;

  @Test
  void importsMockriftJsonAndDropsEndpointIds() throws Exception {
    String id = draft();
    HttpResponse<String> r = importDoc(id, MOCKRIFT_JSON, null);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode body = mapper.readTree(r.body());
    assertThat(body.get("detectedFormat").asText()).isEqualTo("mockrift");
    assertThat(body.at("/revision/definition/endpoints/0").has("id")).isFalse();
    assertThat(body.get("errors")).isEmpty();
    assertThat(r.headers().firstValue("ETag")).isPresent();
  }

  @Test
  void importsSameDefinitionAsYamlAndExportsRoundTrip() throws Exception {
    String id = draft();
    HttpResponse<String> r = importDoc(id, MOCKRIFT_YAML, "mockrift");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode imported = mapper.readTree(r.body()).at("/revision/definition");
    HttpResponse<String> yaml = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1/export?format=yaml", null);
    assertThat(yaml.statusCode()).isEqualTo(200);
    assertThat(yaml.headers().firstValue("Content-Type").orElse("")).startsWith("application/yaml");
    assertThat(yaml.headers().firstValue("Content-Disposition").orElse("")).contains("-rev1.yaml");
    String other = draft();
    HttpResponse<String> again = importDoc(other, yaml.body(), null);
    assertThat(again.statusCode()).as(again.body()).isEqualTo(200);
    assertThat(mapper.readTree(again.body()).at("/revision/definition")).isEqualTo(imported);
    JsonNode json = mapper.readTree(mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1/export", null).body());
    assertThat(json).isEqualTo(imported);
  }

  @Test
  void importsOpenApiWithWarningsAndPointers() throws Exception {
    String id = draft();
    HttpResponse<String> r = importDoc(id, OPENAPI, null);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode body = mapper.readTree(r.body());
    assertThat(body.get("detectedFormat").asText()).isEqualTo("openapi");
    JsonNode eps = body.at("/revision/definition/endpoints");
    assertThat(eps).hasSize(3);
    assertThat(eps.get(0).at("/response/bodyJson/name").asText()).isEqualTo("string");
    assertThat(eps.get(1).at("/response/status").asInt()).isEqualTo(201);
    assertThat(eps.get(1).at("/response/bodyJson/id").asInt()).isEqualTo(7);
    assertThat(eps.get(2).at("/response/status").asInt()).isEqualTo(204);
    java.util.List<String> warnings = new java.util.ArrayList<>();
    body.get("warnings").forEach(w -> warnings.add(w.asText()));
    assertThat(warnings).anyMatch(w -> w.startsWith("paths./pets.get.parameters:"));
    assertThat(warnings).anyMatch(w -> w.startsWith("paths./pets.post.security:"));
    assertThat(warnings).anyMatch(w -> w.startsWith("security:"));
    assertThat(warnings).anyMatch(w -> w.contains("cyclic"));
    assertThat(body.at("/revision/definition/warnings")).isNotEmpty();
  }

  @Test
  void rejectsUnusableDocuments() throws Exception {
    String id = draft();
    assertThat(code(importDoc(id, "swagger: \"2.0\"\ninfo: {title: x}\npaths: {}\n", null), 422))
        .isEqualTo("OPENAPI_VERSION_UNSUPPORTED");
    assertThat(code(importDoc(id, "schemaVersion: \"0.3\"\nname: a\nendpoints: []\nx: &a [1]\ny: *a\n", null), 422))
        .isEqualTo("YAML_ALIAS_NOT_SUPPORTED");
    assertThat(code(importDoc(id, "a: 1\na: 2\n", null), 422)).isEqualTo("DOCUMENT_UNPARSEABLE");
    assertThat(code(importDoc(id, "x".repeat(1_048_577), null), 422)).isEqualTo("DOCUMENT_TOO_LARGE");
    assertThat(code(importDoc(id, "name: nothing\n", null), 422)).isEqualTo("FORMAT_UNKNOWN");
  }

  @Test
  void rejectsPublishedMissingIfMatchAndBadFormats() throws Exception {
    String id = draft();
    assertThat(importDoc(id, MOCKRIFT_JSON, null).statusCode()).isEqualTo(200);
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null).statusCode()).isEqualTo(200);
    assertThat(code(importDoc(id, MOCKRIFT_JSON, null), 409)).isEqualTo("REVISION_IMMUTABLE");
    String other = draft();
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + other + "/drafts/1/import", "{\"content\":\"{}\"}").statusCode())
        .isEqualTo(400);
    assertThat(importDoc(other, MOCKRIFT_JSON, "xml").statusCode()).isEqualTo(400);
    assertThat(mgmt("GET", "/api/v1/sandboxes/" + other + "/revisions/1/export?format=xml", null).statusCode())
        .isEqualTo(400);
  }

  @Test
  void faultsExampleImportsAndValidates() throws Exception {
    String yaml = Files.readString(Path.of("../../examples/payment-provider/scenario-faults.yaml"));
    String id = draft();
    HttpResponse<String> r = importDoc(id, yaml, null);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(mapper.readTree(r.body()).get("errors")).isEmpty();
  }

  private String code(HttpResponse<String> r, int status) throws Exception {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
    return mapper.readTree(r.body()).at("/error/code").asText();
  }
}
