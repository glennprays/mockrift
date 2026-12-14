package dev.mockrift.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** Database variables: URL forms, split fields, precedence, and errors that never echo a credential. */
class MockriftEnvironmentPostProcessorTests {

  private static Map<String, Object> resolve(String... kv) {
    Map<String, String> env = new HashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      env.put(kv[i], kv[i + 1]);
    }
    return MockriftEnvironmentPostProcessor.resolve(env::get);
  }

  @Test
  void nothingSetLeavesTheLocalDefaultsAlone() {
    assertThat(resolve()).isEmpty();
  }

  @Test
  void postgresAndPostgresqlUrlsBecomeTheDatasource() {
    for (String scheme : new String[] {"postgres", "postgresql", "PostgreSQL"}) {
      Map<String, Object> p = resolve("MOCKRIFT_DATABASE_URL", scheme + "://app:secret@db.internal:6543/mocks");
      assertThat(p).containsEntry("spring.datasource.url", "jdbc:postgresql://db.internal:6543/mocks")
          .containsEntry("spring.datasource.username", "app").containsEntry("spring.datasource.password", "secret")
          .containsEntry("mockrift.internal.db-target", "db.internal:6543/mocks");
    }
  }

  @Test
  void percentEncodedCredentialsDecodeWithoutTurningPlusIntoSpace() {
    Map<String, Object> p = resolve("MOCKRIFT_DATABASE_URL", "postgres://us%65r:p%40ss+1%3A%2F@db/mockrift");
    assertThat(p).containsEntry("spring.datasource.username", "user")
        .containsEntry("spring.datasource.password", "p@ss+1:/");
  }

  @Test
  void underscoreContainerHostnamesParse() {
    assertThat(resolve("MOCKRIFT_DATABASE_URL", "postgres://u:p%2B@my_db:5544/mockrift"))
        .containsEntry("spring.datasource.url", "jdbc:postgresql://my_db:5544/mockrift")
        .containsEntry("spring.datasource.password", "p+");
    assertThat(resolve("MOCKRIFT_DATABASE_URL", "postgres://my_db/mockrift").get("spring.datasource.url"))
        .isEqualTo("jdbc:postgresql://my_db:5432/mockrift");
  }

  @Test
  void portDefaultsIpv6IsKeptAndQueryIsPreservedVerbatim() {
    assertThat(resolve("DATABASE_URL", "postgres://u:p@db/mockrift").get("spring.datasource.url"))
        .isEqualTo("jdbc:postgresql://db:5432/mockrift");
    Map<String, Object> p = resolve("MOCKRIFT_DATABASE_URL",
        "postgres://u:p@[::1]:5433/mockrift?sslmode=require&connectTimeout=5", "MOCKRIFT_DB_SSLMODE", "disable");
    assertThat(p).containsEntry("spring.datasource.url",
        "jdbc:postgresql://[::1]:5433/mockrift?sslmode=require&connectTimeout=5")
        .containsEntry("mockrift.internal.db-target", "[::1]:5433/mockrift?sslmode=require");
  }

  @Test
  void missingUserInfoFallsBackToSplitCredentialsThenDefaults() {
    assertThat(resolve("MOCKRIFT_DATABASE_URL", "postgres://db/mockrift"))
        .containsEntry("spring.datasource.username", "mockrift").containsEntry("spring.datasource.password", "mockrift");
    assertThat(resolve("MOCKRIFT_DATABASE_URL", "postgres://db/mockrift", "MOCKRIFT_DB_USER", "ops",
        "MOCKRIFT_DB_PASSWORD", "pw")).containsEntry("spring.datasource.username", "ops")
        .containsEntry("spring.datasource.password", "pw");
  }

  @Test
  void precedenceIsMockriftUrlThenDatabaseUrlThenSplitFields() {
    assertThat(resolve("MOCKRIFT_DATABASE_URL", "postgres://u:p@first/a", "DATABASE_URL", "postgres://u:p@second/b",
        "MOCKRIFT_DB_HOST", "third").get("spring.datasource.url")).isEqualTo("jdbc:postgresql://first:5432/a");
    assertThat(resolve("DATABASE_URL", "postgres://u:p@second/b", "MOCKRIFT_DB_HOST", "third")
        .get("spring.datasource.url")).isEqualTo("jdbc:postgresql://second:5432/b");
  }

  @Test
  void splitFieldsBuildTheUrlWithDefaults() {
    assertThat(resolve("MOCKRIFT_DB_PASSWORD", "only-this")).containsEntry("spring.datasource.url",
        "jdbc:postgresql://localhost:5432/mockrift").containsEntry("spring.datasource.username", "mockrift")
        .containsEntry("spring.datasource.password", "only-this");
    Map<String, Object> p = resolve("MOCKRIFT_DB_HOST", "fd00::5", "MOCKRIFT_DB_PORT", "6000", "MOCKRIFT_DB_NAME", "mk",
        "MOCKRIFT_DB_USER", "ops", "MOCKRIFT_DB_SSLMODE", "Verify-Full");
    assertThat(p).containsEntry("spring.datasource.url", "jdbc:postgresql://[fd00::5]:6000/mk?sslmode=verify-full")
        .containsEntry("spring.datasource.username", "ops")
        .containsEntry("mockrift.internal.db-target", "[fd00::5]:6000/mk?sslmode=verify-full");
  }

  @Test
  void invalidValuesFailWithTheVariableNameAndNeverTheSecret() {
    String secret = "hunter2-secret";
    assertThatThrownBy(() -> resolve("MOCKRIFT_DATABASE_URL", "mysql://u:" + secret + "@db/x"))
        .hasMessage("MOCKRIFT_DATABASE_URL must start with postgres:// or postgresql://");
    assertThatThrownBy(() -> resolve("DATABASE_URL", "postgres://u:" + secret + "@/x"))
        .hasMessage("DATABASE_URL must include a host");
    assertThatThrownBy(() -> resolve("MOCKRIFT_DATABASE_URL", "postgres://u:" + secret + "@db"))
        .hasMessage("MOCKRIFT_DATABASE_URL must include a database name in the path");
    assertThatThrownBy(() -> resolve("MOCKRIFT_DATABASE_URL", "postgres://u:" + secret + " x@db/x"))
        .hasMessageNotContaining(secret);
    assertThatThrownBy(() -> resolve("MOCKRIFT_DATABASE_URL", "postgres://u:" + secret + "%zz@db/x"))
        .hasMessageNotContaining(secret);
    assertThatThrownBy(() -> resolve("MOCKRIFT_DB_PORT", "70000", "MOCKRIFT_DB_PASSWORD", secret))
        .hasMessage("MOCKRIFT_DB_PORT must be a port number from 1 to 65535");
    assertThatThrownBy(() -> resolve("MOCKRIFT_DB_PORT", "abc"))
        .hasMessage("MOCKRIFT_DB_PORT must be a port number from 1 to 65535");
    assertThatThrownBy(() -> resolve("MOCKRIFT_DB_NAME", "a/b"))
        .hasMessage("MOCKRIFT_DB_NAME contains invalid characters");
    assertThatThrownBy(() -> resolve("MOCKRIFT_DB_SSLMODE", "on", "MOCKRIFT_DB_PASSWORD", secret))
        .hasMessage("MOCKRIFT_DB_SSLMODE must be one of: disable, allow, prefer, require, verify-ca, verify-full");
  }

  @Test
  void theSourceOutranksTheOsEnvironmentButNotCommandLineProperties() {
    StandardEnvironment env = new StandardEnvironment();
    env.getPropertySources().replace("systemEnvironment", new SystemEnvironmentPropertySource("systemEnvironment",
        Map.of("MOCKRIFT_DATABASE_URL", "postgres://u:p@env-db/a", "SPRING_DATASOURCE_URL", "jdbc:postgresql://stale/x")));
    env.getPropertySources().addFirst(new SimpleCommandLinePropertySource("--spring.datasource.username=cli-user"));
    new MockriftEnvironmentPostProcessor().postProcessEnvironment(env, null);
    assertThat(env.getProperty("spring.datasource.url")).isEqualTo("jdbc:postgresql://env-db:5432/a");
    assertThat(env.getProperty("spring.datasource.username")).isEqualTo("cli-user");
  }

  @Test
  void aPasswordWithAPlaceholderIsTakenLiterally() {
    StandardEnvironment env = new StandardEnvironment();
    env.getPropertySources().addFirst(new MapPropertySource("t", Map.of("MOCKRIFT_DB_PASSWORD", "${nope}x")));
    new MockriftEnvironmentPostProcessor().postProcessEnvironment(env, null);
    assertThat(env.getPropertySources().get("mockrift-env").getProperty("spring.datasource.password")).isEqualTo("${nope}x");
  }
}
