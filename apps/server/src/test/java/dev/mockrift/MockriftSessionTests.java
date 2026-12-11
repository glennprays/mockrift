package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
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

/** Redesign stage 1: team password, sessions, CSRF, rate limit, API tokens, Activity. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftSessionTests {

  private static final String PASSWORD = "correct horse battery";
  private static final String LEGACY = "legacy-admin-token-0123456789";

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
    registry.add("mockrift.security.team-password", () -> PASSWORD);
    registry.add("mockrift.security.admin-token", () -> LEGACY);
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> call(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
        "http://127.0.0.1:" + env.getProperty("local.server.port") + path));
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private record Login(String cookie, String csrf, String setCookie) {
    String[] writeHeaders() {
      return new String[] {"Cookie", cookie, "X-CSRF-Token", csrf};
    }
  }

  private Login signIn() throws Exception {
    HttpResponse<String> r = call("POST", "/api/v1/session", "{\"password\":\"" + PASSWORD + "\"}");
    assertThat(r.statusCode()).isEqualTo(200);
    String setCookie = r.headers().firstValue("Set-Cookie").orElseThrow();
    return new Login(setCookie.split(";")[0], mapper.readTree(r.body()).get("csrfToken").asText(), setCookie);
  }

  /** Server-side key of a login: SHA-256 hex of the opaque cookie id. */
  private String sessionKey(Login login) {
    String id = login.cookie().substring(login.cookie().indexOf('=') + 1);
    return jdbc.queryForObject("SELECT encode(sha256(convert_to(?, 'UTF8')), 'hex')", String.class, id);
  }

  private static String bearer(String token) {
    return "Bearer " + token;
  }

  private String code(HttpResponse<String> r) throws Exception {
    return mapper.readTree(r.body()).path("error").path("code").asText();
  }

  @Test
  void everyBrowserSignInIsAttributedToTeamButGetsItsOwnRandomSession() throws Exception {
    Login first = signIn();
    Login second = signIn();
    assertThat(first.cookie()).isNotEqualTo(second.cookie());
    assertThat(first.csrf()).isNotEqualTo(second.csrf());
    assertThat(jdbc.queryForObject("SELECT count(DISTINCT id_hash) FROM auth_sessions WHERE id_hash IN (?, ?)",
        Integer.class, sessionKey(first), sessionKey(second))).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT display_name FROM auth_sessions WHERE id_hash = ?", String.class,
        sessionKey(first))).isEqualTo("Team");
    // a body still carrying a name does not change attribution
    HttpResponse<String> named = call("POST", "/api/v1/session",
        "{\"name\":\"Mallory\",\"password\":\"" + PASSWORD + "\"}");
    assertThat(mapper.readTree(named.body()).get("displayName").asText()).isEqualTo("Team");
  }

  @Test
  void signInSetsAnHttpOnlyLaxCookieAndRestoresTheSession() throws Exception {
    Login login = signIn();
    assertThat(login.setCookie()).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/");
    // loopback HTTP: not Secure (browsers accept Secure cookies on localhost only for some engines)
    assertThat(login.setCookie()).doesNotContain("Secure");
    assertThat(login.csrf()).isNotBlank();

    JsonNode restored = mapper.readTree(call("GET", "/api/v1/session", null, "Cookie", login.cookie()).body());
    assertThat(restored.get("signedIn").asBoolean()).isTrue();
    assertThat(restored.get("displayName").asText()).isEqualTo("Team");

    JsonNode anonymous = mapper.readTree(call("GET", "/api/v1/session", null).body());
    assertThat(anonymous.get("signedIn").asBoolean()).isFalse();
    assertThat(anonymous.get("authRequired").asBoolean()).isTrue();

    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", login.cookie()).statusCode()).isEqualTo(200);
    // the session id is stored only as a hash
    String id = login.cookie().substring(login.cookie().indexOf('=') + 1);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_sessions WHERE id_hash = ?", Integer.class, id))
        .isZero();
  }

  @Test
  void cookieWritesNeedTheCsrfTokenAndAMatchingOrigin() throws Exception {
    Login login = signIn();
    String body = "{\"name\":\"CSRF\",\"slug\":\"csrf-mock\"}";
    HttpResponse<String> noToken = call("POST", "/api/v1/mocks", body, "Cookie", login.cookie());
    assertThat(noToken.statusCode()).isEqualTo(403);
    assertThat(code(noToken)).isEqualTo("CSRF_REJECTED");
    HttpResponse<String> wrongToken =
        call("POST", "/api/v1/mocks", body, "Cookie", login.cookie(), "X-CSRF-Token", "nope");
    assertThat(wrongToken.statusCode()).isEqualTo(403);
    List<String> evil = new ArrayList<>(List.of(login.writeHeaders()));
    evil.addAll(List.of("Origin", "http://evil.example"));
    // java.net.http forbids setting Host; Origin mismatch alone must be rejected
    assertThat(call("POST", "/api/v1/mocks", body, evil.toArray(String[]::new)).statusCode()).isEqualTo(403);

    HttpResponse<String> ok = call("POST", "/api/v1/mocks", body, login.writeHeaders());
    assertThat(ok.statusCode()).isEqualTo(201);
    assertThat(mapper.readTree(ok.body()).get("signingSecret").asText()).startsWith("whsec_");
    // reads never need CSRF
    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", login.cookie()).statusCode()).isEqualTo(200);
  }

  @Test
  void signOutAndExpiredSessionsStopWorking() throws Exception {
    Login out = signIn();
    HttpResponse<String> bye = call("DELETE", "/api/v1/session", null, out.writeHeaders());
    assertThat(bye.statusCode()).isEqualTo(204);
    assertThat(bye.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0");
    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", out.cookie()).statusCode()).isEqualTo(401);

    Login idle = signIn();
    jdbc.update("UPDATE auth_sessions SET last_seen_at = now() - interval '13 hours' WHERE id_hash = ?", sessionKey(idle));
    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", idle.cookie()).statusCode()).isEqualTo(401);

    Login absolute = signIn();
    jdbc.update("UPDATE auth_sessions SET expires_at = now() - interval '1 second' WHERE id_hash = ?", sessionKey(absolute));
    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", absolute.cookie()).statusCode()).isEqualTo(401);
  }

  @Test
  void apiTokensAreShownOnceHashedAttributedAndRevocable() throws Exception {
    Login login = signIn();
    HttpResponse<String> created = call("POST", "/api/v1/access/tokens", "{\"name\":\"ci-main\"}",
        login.writeHeaders());
    assertThat(created.statusCode()).isEqualTo(201);
    JsonNode body = mapper.readTree(created.body());
    String secret = body.get("secret").asText();
    String id = body.get("token").get("id").asText();
    assertThat(secret).startsWith("mrk_");
    assertThat(call("POST", "/api/v1/access/tokens", "{\"name\":\"CI-Main\"}", login.writeHeaders()).statusCode())
        .isEqualTo(409);

    HttpResponse<String> list = call("GET", "/api/v1/access/tokens", null, "Cookie", login.cookie());
    assertThat(list.body()).doesNotContain(secret);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM api_tokens WHERE token_hash = ?", Integer.class, secret))
        .isZero();

    // a token calls the API without CSRF and its actions carry its name
    HttpResponse<String> made = call("POST", "/api/v1/mocks", "{\"name\":\"By CI\",\"slug\":\"by-ci\"}",
        "Authorization", bearer(secret));
    assertThat(made.statusCode()).isEqualTo(201);
    assertThat(jdbc.queryForMap("SELECT actor_kind, actor_name FROM activity WHERE action = 'mock.create' "
        + "AND details->>'slug' = 'by-ci'")).containsEntry("actor_kind", "token").containsEntry("actor_name", "ci-main");
    // a token cannot manage access
    assertThat(call("GET", "/api/v1/access/tokens", null, "Authorization", bearer(secret)).statusCode())
        .isEqualTo(403);

    assertThat(call("DELETE", "/api/v1/access/tokens/" + id, null, login.writeHeaders()).statusCode())
        .isEqualTo(204);
    assertThat(call("GET", "/api/v1/mocks", null, "Authorization", bearer(secret)).statusCode()).isEqualTo(401);
  }

  @Test
  void legacyAdminTokenStillWorksAndIsAttributed() throws Exception {
    assertThat(call("GET", "/api/v1/mocks", null).statusCode()).isEqualTo(401);
    assertThat(call("GET", "/api/v1/mocks", null, "Authorization", bearer("wrong")).statusCode()).isEqualTo(401);
    HttpResponse<String> made = call("POST", "/api/v1/mocks", "{\"name\":\"Legacy\",\"slug\":\"legacy-mock\"}",
        "Authorization", bearer(LEGACY));
    assertThat(made.statusCode()).isEqualTo(201);
    assertThat(jdbc.queryForObject("SELECT actor_kind FROM activity WHERE details->>'slug' = 'legacy-mock'",
        String.class)).isEqualTo("admin-token");
    assertThat(call("GET", "/api/v1/health", null).statusCode()).isEqualTo(200);
    assertThat(call("GET", "/actuator/health", null).statusCode()).isEqualTo(200);
  }

  @Test
  void signingSecretIsGeneratedOnceRotatedAndNeverReturnedAgain() throws Exception {
    String auth = bearer(LEGACY);
    JsonNode created = mapper.readTree(call("POST", "/api/v1/mocks",
        "{\"name\":\"Sig\",\"slug\":\"sig-mock\"}", "Authorization", auth).body());
    String first = created.get("signingSecret").asText();
    String id = created.get("mock").get("id").asText();
    assertThat(first).hasSizeGreaterThan(40);
    assertThat(call("GET", "/api/v1/mocks/" + id, null, "Authorization", auth).body()).doesNotContain(first);
    // stored encrypted, bound to the mock
    String stored = jdbc.queryForObject("SELECT signing_secret_enc FROM mocks WHERE id = ?::uuid", String.class, id);
    assertThat(stored).startsWith("v2:").doesNotContain(first);

    String second = mapper.readTree(call("POST", "/api/v1/mocks/" + id + "/signing-secret/rotate", null,
        "Authorization", auth).body()).get("signingSecret").asText();
    assertThat(second).isNotEqualTo(first);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM activity WHERE action = 'signing_secret.rotate' "
        + "AND sandbox_id = ?::uuid", Integer.class, id)).isEqualTo(1);
    // the activity trail never holds a secret
    assertThat(jdbc.queryForList("SELECT details::text FROM activity", String.class))
        .noneMatch(d -> d.contains(first) || d.contains(second) || d.contains(PASSWORD) || d.contains(LEGACY));
  }

  @Test
  void activityIsAppendOnlyAndPassworChangeRevokesEverySession() throws Exception {
    Login a = signIn();
    Login b = signIn();
    assertThat(call("GET", "/api/v1/activity", null, "Cookie", a.cookie()).statusCode()).isEqualTo(200);
    org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataAccessException.class,
        () -> jdbc.update("DELETE FROM activity"));
    org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataAccessException.class,
        () -> jdbc.update("UPDATE activity SET action = 'x'"));

    HttpResponse<String> weak = call("PUT", "/api/v1/access/password",
        "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"short\"}", a.writeHeaders());
    assertThat(weak.statusCode()).isEqualTo(400);
    assertThat(weak.body()).contains("\"PASSWORD_POLICY\"").contains("The new password must be 12 to 128 characters.");
    HttpResponse<String> wrong = call("PUT", "/api/v1/access/password",
        "{\"currentPassword\":\"not the password\",\"newPassword\":\"a brand new password\"}", a.writeHeaders());
    assertThat(wrong.statusCode()).isEqualTo(403);
    assertThat(wrong.body()).contains("\"PASSWORD_INCORRECT\"").contains("The current password is not correct.");
    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", a.cookie()).statusCode()).isEqualTo(200);

    String replacement = "a brand new password";
    assertThat(call("PUT", "/api/v1/access/password",
        "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + replacement + "\"}", a.writeHeaders())
        .statusCode()).isEqualTo(204);
    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", a.cookie()).statusCode()).isEqualTo(401);
    assertThat(call("GET", "/api/v1/mocks", null, "Cookie", b.cookie()).statusCode()).isEqualTo(401);
    // the old password no longer signs in; restore for other tests via a direct change back
    HttpResponse<String> old = call("POST", "/api/v1/session",
        "{\"password\":\"" + PASSWORD + "\"}");
    assertThat(old.statusCode()).isEqualTo(401);
    HttpResponse<String> fresh = call("POST", "/api/v1/session",
        "{\"password\":\"" + replacement + "\"}");
    assertThat(fresh.statusCode()).isEqualTo(200);
    String cookie = fresh.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    String csrf = mapper.readTree(fresh.body()).get("csrfToken").asText();
    assertThat(call("PUT", "/api/v1/access/password",
        "{\"currentPassword\":\"" + replacement + "\",\"newPassword\":\"" + PASSWORD + "\"}",
        "Cookie", cookie, "X-CSRF-Token", csrf).statusCode()).isEqualTo(204);
    assertThat(jdbc.queryForObject("SELECT password_hash FROM team_credentials", String.class))
        .startsWith("$argon2id$").doesNotContain(PASSWORD);
  }
}
