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
 * P1-01 acceptance: sandbox CRUD, draft lifecycle, optimistic editing
 * (If-Match), validation and immutable publish.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftSandboxCrudTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void datasourceProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    // Ephemeral mock-listener port: multiple cached Spring contexts coexist.
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
    // Cached contexts outlive this class's container; no background DB polling.
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
  }

  @Autowired
  Environment env;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private int port() {
    return Integer.parseInt(env.getProperty("local.server.port"));
  }

  private HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port() + path))
        .header("Content-Type", "application/json");
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    if (body != null) {
      b.method(method, HttpRequest.BodyPublishers.ofString(body));
    } else {
      b.method(method, HttpRequest.BodyPublishers.noBody());
    }
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode json(String body) throws Exception {
    return mapper.readTree(body);
  }

  private String validDefinition() {
    return """
        {"schemaVersion":"0.2","name":"pay mock","endpoints":[
          {"method":"POST","path":"/transfers","response":{"status":202,
           "headers":{"X-Mock":"1"},"bodyJson":{"transferId":"{{randomValue type='UUID'}}"},"delayMs":0}}]}
        """;
  }

  private String invalidDefinition() {
    // duplicate endpoint + disallowed helper + bad delay
    return """
        {"schemaVersion":"0.2","name":"pay mock","endpoints":[
          {"method":"POST","path":"/transfers","response":{"status":202,"delayMs":70000}},
          {"method":"POST","path":"/transfers/","response":{"status":200,"body":"{{java.lang.Runtime}}"}}]}
        """;
  }

  @Test
  void createListGetPatchFlow() throws Exception {
    HttpResponse<String> created = send("POST", "/api/v1/sandboxes",
        "{\"name\":\"Payments\",\"slug\":\"pay-crud\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    JsonNode sandbox = json(created.body());
    String id = sandbox.get("id").asText();

    // duplicate slug -> 409 DUPLICATE_SLUG
    HttpResponse<String> dup = send("POST", "/api/v1/sandboxes",
        "{\"name\":\"Other\",\"slug\":\"pay-crud\"}");
    assertThat(dup.statusCode()).isEqualTo(409);
    assertThat(json(dup.body()).get("error").get("code").asText()).isEqualTo("DUPLICATE_SLUG");

    // get
    HttpResponse<String> got = send("GET", "/api/v1/sandboxes/" + id, null);
    assertThat(got.statusCode()).isEqualTo(200);
    assertThat(json(got.body()).get("slug").asText()).isEqualTo("pay-crud");

    // patch name
    HttpResponse<String> patched = send("PATCH", "/api/v1/sandboxes/" + id,
        "{\"name\":\"Payments2\"}");
    assertThat(patched.statusCode()).isEqualTo(200);
    assertThat(json(patched.body()).get("name").asText()).isEqualTo("Payments2");

    // slug immutability attempt -> 400 SLUG_IMMUTABLE
    HttpResponse<String> slugChange = send("PATCH", "/api/v1/sandboxes/" + id,
        "{\"slug\":\"new-slug\"}");
    assertThat(slugChange.statusCode()).isEqualTo(400);
    assertThat(json(slugChange.body()).get("error").get("code").asText()).isEqualTo("SLUG_IMMUTABLE");

    // 404
    HttpResponse<String> missing = send("GET", "/api/v1/sandboxes/" + java.util.UUID.randomUUID(), null);
    assertThat(missing.statusCode()).isEqualTo(404);
    assertThat(json(missing.body()).get("error").get("code").asText()).isEqualTo("NOT_FOUND");

    // @Valid body violation -> canonical 400 (not 500 INTERNAL)
    HttpResponse<String> invalid = send("POST", "/api/v1/sandboxes",
        "{\"name\":\"\",\"slug\":\"Bad_Slug!\"}");
    assertThat(invalid.statusCode()).isEqualTo(400);
    assertThat(json(invalid.body()).get("error").get("code").asText()).isEqualTo("BAD_REQUEST");
  }

  @Test
  void draftLifecycleEditEtagPublishImmutable() throws Exception {
    String id = json(send("POST", "/api/v1/sandboxes",
        "{\"name\":\"Flow\",\"slug\":\"flow-lc\"}").body()).get("id").asText();

    // fresh draft is revision 1 with a valid empty definition
    HttpResponse<String> draft1 = send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    assertThat(draft1.statusCode()).isEqualTo(201);
    JsonNode d1 = json(draft1.body());
    assertThat(d1.get("revision").asInt()).isEqualTo(1);
    assertThat(d1.get("status").asText()).isEqualTo("DRAFT");
    String updatedAt = d1.get("updatedAt").asText();

    // second open draft -> 409 DRAFT_ALREADY_OPEN
    HttpResponse<String> second = send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    assertThat(second.statusCode()).isEqualTo(409);
    assertThat(json(second.body()).get("error").get("code").asText()).isEqualTo("DRAFT_ALREADY_OPEN");

    // update with wrong If-Match -> 412
    HttpResponse<String> stale = send("PUT", "/api/v1/sandboxes/" + id + "/drafts/1",
        validDefinition(), "If-Match", "1");
    assertThat(stale.statusCode()).isEqualTo(412);
    assertThat(json(stale.body()).get("error").get("code").asText()).isEqualTo("PRECONDITION_FAILED");

    // update with correct If-Match -> 200 and new ETag
    long expected = java.time.OffsetDateTime.parse(updatedAt).toInstant().toEpochMilli();
    HttpResponse<String> updated = send("PUT", "/api/v1/sandboxes/" + id + "/drafts/1",
        validDefinition(), "If-Match", String.valueOf(expected));
    assertThat(updated.statusCode()).isEqualTo(200);
    String newEtag = updated.headers().firstValue("ETag").orElseThrow();
    JsonNode updatedNode = json(updated.body());
    assertThat(updatedNode.get("checksum").asText()).hasSize(64);

    // publish -> 200 PUBLISHED
    HttpResponse<String> published = send("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(published.statusCode()).isEqualTo(200);
    assertThat(json(published.body()).get("status").asText()).isEqualTo("PUBLISHED");

    // further PUT on published -> 409 REVISION_IMMUTABLE
    HttpResponse<String> immutable = send("PUT", "/api/v1/sandboxes/" + id + "/drafts/1",
        validDefinition(), "If-Match", newEtag.replace("\"", ""));
    assertThat(immutable.statusCode()).isEqualTo(409);
    assertThat(json(immutable.body()).get("error").get("code").asText()).isEqualTo("REVISION_IMMUTABLE");

    // publish again -> 409
    HttpResponse<String> republish = send("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(republish.statusCode()).isEqualTo(409);

    // revision 2 as a copy of revision 1
    HttpResponse<String> draft2 = send("POST", "/api/v1/sandboxes/" + id + "/drafts",
        "{\"fromRevision\":1}");
    assertThat(draft2.statusCode()).isEqualTo(201);
    assertThat(json(draft2.body()).get("revision").asInt()).isEqualTo(2);
    assertThat(json(draft2.body()).get("definition").get("endpoints").size()).isEqualTo(1);
  }

  @Test
  void validateAnchorsErrorsAndPublishRejectsInvalidWith422() throws Exception {
    String id = json(send("POST", "/api/v1/sandboxes",
        "{\"name\":\"Val\",\"slug\":\"val-flow\"}").body()).get("id").asText();
    send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    send("PUT", "/api/v1/sandboxes/" + id + "/drafts/1",
        invalidDefinition(), "If-Match", getDraftEtag(id, 1));

    // validate endpoint returns pointer-anchored errors
    HttpResponse<String> v = send("POST", "/api/v1/sandboxes/" + id + "/drafts/1/validate", null);
    assertThat(v.statusCode()).isEqualTo(200);
    JsonNode result = json(v.body());
    assertThat(result.get("valid").asBoolean()).isFalse();
    JsonNode errors = result.get("errors");
    assertThat(errors.get(0).has("pointer")).isTrue();
    assertThat(errors.get(0).get("pointer").asText()).startsWith("/");
    assertThat(errors.get(0).has("code")).isTrue();
    assertThat(errors.get(0).has("message")).isTrue();
    assertThat(errors.size()).isGreaterThanOrEqualTo(3);
    String allPointers = errors.toString();
    assertThat(allPointers).contains("delayMs");
    assertThat(allPointers).contains("DUPLICATE_ENDPOINT");

    // publish -> 422 VALIDATION_ERROR with the same errors array
    HttpResponse<String> p = send("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(p.statusCode()).isEqualTo(422);
    JsonNode err = json(p.body()).get("error");
    assertThat(err.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(err.get("details").size()).isGreaterThanOrEqualTo(3);
  }

  @Test
  void archiveFlow() throws Exception {
    String id = json(send("POST", "/api/v1/sandboxes",
        "{\"name\":\"Arc\",\"slug\":\"arc-flow\"}").body()).get("id").asText();
    HttpResponse<String> archived = send("POST", "/api/v1/sandboxes/" + id + "/archive", null);
    assertThat(archived.statusCode()).isEqualTo(200);
    assertThat(json(archived.body()).get("status").asText()).isEqualTo("ARCHIVED");

    HttpResponse<String> again = send("POST", "/api/v1/sandboxes/" + id + "/archive", null);
    assertThat(again.statusCode()).isEqualTo(409);
    assertThat(json(again.body()).get("error").get("code").asText()).isEqualTo("SANDBOX_ARCHIVED");

    HttpResponse<String> draft = send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    assertThat(draft.statusCode()).isEqualTo(409);
  }

  @Test
  void listDefaultExcludesArchivedAndAllIsExplicit() throws Exception {
    String active = json(send("POST", "/api/v1/sandboxes",
        "{\"name\":\"ActiveOne\",\"slug\":\"list-active\"}").body()).get("id").asText();
    String archived = json(send("POST", "/api/v1/sandboxes",
        "{\"name\":\"ArchivedOne\",\"slug\":\"list-archived\"}").body()).get("id").asText();
    send("POST", "/api/v1/sandboxes/" + archived + "/archive", null);

    // default (no status param): ACTIVE only
    JsonNode def = json(send("GET", "/api/v1/sandboxes", null).body());
    assertThat(def.get("items").toString()).contains("list-active").doesNotContain("list-archived");

    // explicit ARCHIVED filter: only archived
    JsonNode arch = json(send("GET", "/api/v1/sandboxes?status=ARCHIVED", null).body());
    assertThat(arch.get("items").toString()).contains("list-archived").doesNotContain("list-active");

    // explicit ALL: both
    JsonNode all = json(send("GET", "/api/v1/sandboxes?status=ALL", null).body());
    assertThat(all.get("items").toString()).contains("list-active").contains("list-archived");

    assertThat(active).isNotBlank();
  }

  @Test
  void spaDeepLinkFallsBackToIndexHtml() throws Exception {
    HttpResponse<String> res = send("GET", "/sandboxes/deep-link-id/requests", null);
    assertThat(res.statusCode()).isEqualTo(200);
    assertThat(res.headers().firstValue("Content-Type").orElse("")).contains("text/html");
    assertThat(res.body()).contains("<div id=\"root\">");
  }

  @Test
  void newClientRoutesFallBackToIndexHtml() throws Exception {
    for (String path : new String[] {"/mocks/abc/endpoints/ep-1", "/traffic", "/faults", "/activity", "/sign-in"}) {
      HttpResponse<String> res = send("GET", path, null);
      assertThat(res.statusCode()).as(path).isEqualTo(200);
      assertThat(res.body()).as(path).contains("<div id=\"root\">");
    }
  }

  @Test
  void mockListShowsLiveAndDraftRevisions() throws Exception {
    String id = mapper.readTree(send("POST", "/api/v1/sandboxes", "{\"name\":\"Rev\",\"slug\":\"rev-summary\"}").body())
        .get("id").asText();
    assertThat(mapper.readTree(send("GET", "/api/v1/sandboxes/" + id, null).body()).get("liveRevision").isNull()).isTrue();
    send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    JsonNode afterDraft = mapper.readTree(send("GET", "/api/v1/sandboxes/" + id, null).body());
    assertThat(afterDraft.get("draftRevision").asInt()).isEqualTo(1);
    assertThat(afterDraft.get("liveRevision").isNull()).isTrue();

    String etag = getDraftEtag(id, 1);
    String def = "{\"schemaVersion\":\"0.3\",\"name\":\"m\",\"endpoints\":[{\"method\":\"GET\",\"path\":\"/a\","
        + "\"response\":{\"status\":200,\"body\":\"ok\"}}]}";
    assertThat(send("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", def, "If-Match", etag).statusCode()).isEqualTo(200);
    assertThat(send("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null).statusCode()).isEqualTo(200);
    send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{\"fromRevision\":1}");

    JsonNode listed = null;
    for (JsonNode item : mapper.readTree(send("GET", "/api/v1/sandboxes?size=100", null).body()).get("items")) {
      if (item.get("id").asText().equals(id)) {
        listed = item;
      }
    }
    assertThat(listed).isNotNull();
    assertThat(listed.get("liveRevision").asInt()).isEqualTo(1);
    assertThat(listed.get("draftRevision").asInt()).isEqualTo(2);
  }

  private static String def(String... endpoints) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"m\",\"endpoints\":[" + String.join(",", endpoints) + "]}";
  }

  private static String ep(String path, String id) {
    return "{" + (id == null ? "" : "\"id\":\"" + id + "\",") + "\"method\":\"GET\",\"path\":\"" + path
        + "\",\"response\":{\"status\":200,\"body\":\"ok\"}}";
  }

  private JsonNode saveAndPublish(String id, int revision, String definition) throws Exception {
    String etag = getDraftEtag(id, revision);
    assertThat(send("PUT", "/api/v1/sandboxes/" + id + "/drafts/" + revision, definition, "If-Match", etag).statusCode())
        .isEqualTo(200);
    HttpResponse<String> pub = send("POST", "/api/v1/sandboxes/" + id + "/drafts/" + revision + "/publish", null);
    assertThat(pub.statusCode()).as(pub.body()).isEqualTo(200);
    return json(pub.body());
  }

  private static java.util.List<String> ids(JsonNode revision) {
    java.util.List<String> out = new java.util.ArrayList<>();
    revision.get("definition").get("endpoints").forEach(e -> out.add(e.get("id").asText()));
    return out;
  }

  @Test
  void deletedEndpointIdsAreNeverReusedByANewEndpoint() throws Exception {
    String id = json(send("POST", "/api/v1/sandboxes", "{\"name\":\"Ids\",\"slug\":\"ids-stable\"}").body()).get("id").asText();
    send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    JsonNode r1 = saveAndPublish(id, 1, def(ep("/a", null), ep("/b", null), ep("/c", null)));
    assertThat(ids(r1)).containsExactly("ep-1", "ep-2", "ep-3");

    // delete the last endpoint (/c = ep-3) and add /d: it must not become ep-3 again
    send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{\"fromRevision\":1}");
    JsonNode r2 = saveAndPublish(id, 2, def(ep("/a", "ep-1"), ep("/b", "ep-2"), ep("/d", null)));
    assertThat(ids(r2)).containsExactly("ep-1", "ep-2", "ep-4");

    // deleting everything then adding keeps counting past the highest id ever issued
    send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{\"fromRevision\":2}");
    JsonNode r3 = saveAndPublish(id, 3, def(ep("/e", null)));
    assertThat(ids(r3)).containsExactly("ep-5");

    // existing published revisions are immutable
    JsonNode again = json(send("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null).body());
    assertThat(ids(again)).containsExactly("ep-1", "ep-2", "ep-3");
  }

  @Test
  void duplicateEndpointIdsAreRejectedOnPublishWithAPointer() throws Exception {
    String id = json(send("POST", "/api/v1/sandboxes", "{\"name\":\"Dup\",\"slug\":\"ids-dup\"}").body()).get("id").asText();
    send("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = getDraftEtag(id, 1);
    send("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", def(ep("/a", "ep-1"), ep("/b", "ep-1")), "If-Match", etag);
    HttpResponse<String> pub = send("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(pub.statusCode()).isEqualTo(422);
    JsonNode err = json(pub.body()).get("error");
    assertThat(err.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(err.get("details").get(0).get("pointer").asText()).isEqualTo("/endpoints/1/id");
    assertThat(err.get("details").get(0).get("code").asText()).isEqualTo("DUPLICATE_ENDPOINT_ID");
    assertThat(json(send("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null).body()).get("status").asText())
        .isEqualTo("DRAFT");
  }

  private String getDraftEtag(String id, int revision) throws Exception {
    HttpResponse<String> r = send("GET", "/api/v1/sandboxes/" + id + "/revisions/" + revision, null);
    return r.headers().firstValue("ETag").orElseThrow().replace("\"", "");
  }
}
