package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.simulation.infrastructure.MockListenerConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.yaml.snakeyaml.Yaml;

/**
 * P0-01 acceptance evidence (ADR-0003): proves Spring Boot 4.1.2,
 * WireMock 3.13.2 standalone, Spring AI 2.0.2 and PostgreSQL coexist
 * in a single booting application.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftApplicationTests {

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
  ApplicationContext context;

  @Autowired
  Environment env;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private int serverPort() {
    return Integer.parseInt(env.getProperty("local.server.port"));
  }

  private HttpResponse<String> get(int port, String path) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void contextLoads() {
    assertThat(context).isNotNull();
    assertThat(context.getBean(MockListenerConfiguration.class)).isNotNull();
  }

  @Test
  void healthEndpointReturnsUp() throws Exception {
    HttpResponse<String> response = get(serverPort(), "/api/v1/health");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("{\"status\":\"UP\"}");
  }

  @Test
  void actuatorHealthShowsDatabaseUp() throws Exception {
    HttpResponse<String> response = get(serverPort(), "/actuator/health");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode body = mapper.readTree(response.body());
    assertThat(body.path("status").asText()).isEqualTo("UP");
    assertThat(body.path("components").path("db").path("status").asText()).isEqualTo("UP");
  }

  @Autowired
  dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listenerPortHolder;

  @Test
  void wireMockListenerServesHealthAndDefaultsTo404() throws Exception {
    int port = listenerPortHolder.port();

    HttpResponse<String> health = get(port, "/s/__health");
    assertThat(health.statusCode()).isEqualTo(200);
    assertThat(health.body()).isEqualTo("{\"listener\":\"mockrift\"}");

    HttpResponse<String> unknown = get(port, "/s/unknown");
    assertThat(unknown.statusCode()).isEqualTo(404);
  }

  @Test
  void mockListenerRejectsWireMockAdminApi() throws Exception {
    int port = listenerPortHolder.port();

    assertThat(get(port, "/__admin/mappings").statusCode()).isEqualTo(401);
    assertThat(get(port, "/__admin/requests").statusCode()).isEqualTo(401);
    assertThat(post(port, "/__admin/mappings", "{}").statusCode()).isEqualTo(401);
    assertThat(post(port, "/__admin/shutdown", "").statusCode()).isEqualTo(401);

    assertThat(get(port, "/s/__health").statusCode()).isEqualTo(200);
  }

  private HttpResponse<String> post(int port, String path, String body) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void springAiOnClasspathButChatModelDisabledWithoutProviderKey() throws Exception {
    // The starter's classes are present...
    ClassLoader cl = MockriftApplicationTests.class.getClassLoader();
    assertThat(cl.getResource("org/springframework/ai/chat/model/ChatModel.class")).isNotNull();
    // ...but no chat model bean is autoconfigured while spring.ai.model.chat=none.
    assertThat(context.getBeansOfType(ChatModel.class)).isEmpty();
  }

  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  RequestMappingHandlerMapping handlerMapping;

  private static final Set<String> HTTP_METHOD_KEYS = Set.of("get", "post", "put", "patch", "delete");

  @Test
  void managementContractListsExactlyTheImplementedOperations() throws Exception {
    Set<String> implemented = new HashSet<>();
    for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
      for (String pattern : info.getPatternValues()) {
        if (!pattern.startsWith("/api/v1/")) {
          continue;
        }
        for (RequestMethod method : info.getMethodsCondition().getMethods()) {
          implemented.add(method.name() + " " + pattern);
        }
      }
    }

    Map<String, Object> contract = new Yaml().load(
        Files.readString(Path.of("..", "..", "contracts", "management-openapi.yaml")));
    @SuppressWarnings("unchecked")
    Map<String, Map<String, Object>> paths = (Map<String, Map<String, Object>>) contract.get("paths");
    Set<String> declared = new HashSet<>();
    paths.forEach((path, item) -> item.keySet().stream()
        .filter(HTTP_METHOD_KEYS::contains)
        .forEach(method -> declared.add(method.toUpperCase(Locale.ROOT) + " " + path)));

    assertThat(declared).containsExactlyInAnyOrderElementsOf(implemented);
  }
}
