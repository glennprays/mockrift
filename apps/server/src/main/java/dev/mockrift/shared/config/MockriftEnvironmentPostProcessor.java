package dev.mockrift.shared.config;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;

/**
 * Translates Mockrift's database variables into the datasource settings. Precedence: MOCKRIFT_DATABASE_URL, then
 * DATABASE_URL, then the split MOCKRIFT_DB_* fields, then the local default in application.yml. The source sits just
 * above the OS environment, so explicit command-line and test properties still win. Error messages name the variable,
 * never its value.
 */
public class MockriftEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

  static final String SOURCE_NAME = "mockrift-env";
  static final String DB_TARGET = "mockrift.internal.db-target";

  private static final List<String> PART_NAMES = List.of("MOCKRIFT_DB_HOST", "MOCKRIFT_DB_PORT", "MOCKRIFT_DB_NAME",
      "MOCKRIFT_DB_USER", "MOCKRIFT_DB_PASSWORD", "MOCKRIFT_DB_SSLMODE");
  private static final Set<String> SSL_MODES = Set.of("disable", "allow", "prefer", "require", "verify-ca", "verify-full");
  private static final String DEFAULT = "mockrift";

  @Override
  public int getOrder() {
    return ConfigDataEnvironmentPostProcessor.ORDER + 1;
  }

  @Override
  public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
    Map<String, Object> props = resolve(name -> raw(env, name));
    if (props.isEmpty()) {
      return;
    }
    MapPropertySource source = new MapPropertySource(SOURCE_NAME, props);
    if (env.getPropertySources().contains("systemEnvironment")) {
      env.getPropertySources().addBefore("systemEnvironment", source);
    } else {
      env.getPropertySources().addLast(source);
    }
  }

  /** The unresolved value (no placeholder expansion: a password may contain "${"), trimmed; blank means absent. */
  private static String raw(ConfigurableEnvironment env, String name) {
    for (PropertySource<?> ps : env.getPropertySources()) {
      if ("configurationProperties".equals(ps.getName())) {
        continue; // the relaxed-binding view over every other source
      }
      Object v = ps.getProperty(name);
      if (v != null) {
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
      }
    }
    return null;
  }

  interface Lookup {
    String get(String name);
  }

  static Map<String, Object> resolve(Lookup env) {
    String url = env.get("MOCKRIFT_DATABASE_URL");
    if (url != null) {
      return parsePostgresUrl(url, "MOCKRIFT_DATABASE_URL", env);
    }
    url = env.get("DATABASE_URL");
    if (url != null) {
      return parsePostgresUrl(url, "DATABASE_URL", env);
    }
    for (String part : PART_NAMES) {
      if (env.get(part) != null) {
        return buildFromParts(env);
      }
    }
    return Map.of();
  }

  static Map<String, Object> parsePostgresUrl(String raw, String envName, Lookup env) {
    String lower = raw.toLowerCase(Locale.ROOT);
    if (!lower.startsWith("postgres://") && !lower.startsWith("postgresql://")) {
      throw new IllegalArgumentException(envName + " must start with postgres:// or postgresql://");
    }
    URI uri;
    try {
      uri = new URI(raw);
    } catch (URISyntaxException e) {
      throw new IllegalArgumentException(envName + " is not a valid URL");
    }
    String host = uri.getHost();
    int port = uri.getPort();
    String userInfo = uri.getRawUserInfo();
    if (host == null && uri.getRawAuthority() != null) {
      // Java only parses RFC 2396 hostnames; Docker names such as "my_db" need a manual split of user@host:port
      String authority = uri.getRawAuthority();
      int at = authority.lastIndexOf('@');
      userInfo = at < 0 ? null : authority.substring(0, at);
      String hostPort = authority.substring(at + 1);
      int colon = hostPort.lastIndexOf(':');
      host = hostPort;
      if (colon > 0 && !hostPort.endsWith("]")) {
        host = hostPort.substring(0, colon);
        try {
          port = Integer.parseInt(hostPort.substring(colon + 1));
        } catch (NumberFormatException e) {
          throw new IllegalArgumentException(envName + " has an invalid port");
        }
      }
    }
    if (host == null || host.isBlank()) {
      throw new IllegalArgumentException(envName + " must include a host");
    }
    String path = uri.getRawPath();
    String db = path == null ? "" : path.replaceFirst("^/", "");
    if (db.isEmpty()) {
      throw new IllegalArgumentException(envName + " must include a database name in the path");
    }
    port = port <= 0 ? 5432 : port;
    String query = uri.getRawQuery();

    String user = null;
    String password = null;
    if (userInfo != null && !userInfo.isEmpty()) {
      int colon = userInfo.indexOf(':');
      user = percentDecode(colon < 0 ? userInfo : userInfo.substring(0, colon), envName);
      password = colon < 0 ? null : percentDecode(userInfo.substring(colon + 1), envName);
    }
    if (user == null || user.isEmpty()) {
      user = orDefault(env.get("MOCKRIFT_DB_USER"));
    }
    if (password == null) {
      password = orDefault(env.get("MOCKRIFT_DB_PASSWORD"));
    }

    String target = host + ":" + port + "/" + db;
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("spring.datasource.url", "jdbc:postgresql://" + target + (query != null ? "?" + query : ""));
    props.put("spring.datasource.username", user);
    props.put("spring.datasource.password", password);
    String sslmode = query == null ? null : queryParam(query, "sslmode");
    props.put(DB_TARGET, target + (sslmode != null ? "?sslmode=" + sslmode : ""));
    return props;
  }

  static Map<String, Object> buildFromParts(Lookup env) {
    String host = env.get("MOCKRIFT_DB_HOST");
    host = host == null ? "localhost" : host;
    if (host.contains(":") && !host.startsWith("[")) {
      host = "[" + host + "]";
    }
    int port = 5432;
    String portText = env.get("MOCKRIFT_DB_PORT");
    if (portText != null) {
      try {
        port = Integer.parseInt(portText);
      } catch (NumberFormatException e) {
        port = -1;
      }
      if (port < 1 || port > 65535) {
        throw new IllegalArgumentException("MOCKRIFT_DB_PORT must be a port number from 1 to 65535");
      }
    }
    String name = orDefault(env.get("MOCKRIFT_DB_NAME"));
    if (name.matches(".*[/?#\\s].*")) {
      throw new IllegalArgumentException("MOCKRIFT_DB_NAME contains invalid characters");
    }
    String query = "";
    String sslmode = env.get("MOCKRIFT_DB_SSLMODE");
    if (sslmode != null) {
      sslmode = sslmode.toLowerCase(Locale.ROOT);
      if (!SSL_MODES.contains(sslmode)) {
        throw new IllegalArgumentException(
            "MOCKRIFT_DB_SSLMODE must be one of: disable, allow, prefer, require, verify-ca, verify-full");
      }
      query = "?sslmode=" + sslmode;
    }
    String target = host + ":" + port + "/" + name;
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("spring.datasource.url", "jdbc:postgresql://" + target + query);
    props.put("spring.datasource.username", orDefault(env.get("MOCKRIFT_DB_USER")));
    props.put("spring.datasource.password", orDefault(env.get("MOCKRIFT_DB_PASSWORD")));
    props.put(DB_TARGET, target + query);
    return props;
  }

  private static String orDefault(String value) {
    return value == null ? DEFAULT : value;
  }

  private static String queryParam(String query, String key) {
    for (String pair : query.split("&")) {
      int eq = pair.indexOf('=');
      if (eq > 0 && pair.substring(0, eq).equalsIgnoreCase(key)) {
        return pair.substring(eq + 1);
      }
    }
    return null;
  }

  /** RFC 3986 percent-decoding: %XX UTF-8 sequences only; '+' stays '+' (URLDecoder would turn it into a space). */
  static String percentDecode(String s, String envName) {
    if (s.indexOf('%') < 0) {
      return s;
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '%') {
        if (i + 2 >= s.length()) {
          throw new IllegalArgumentException(envName + " has an invalid percent-encoded character");
        }
        int hi = Character.digit(s.charAt(i + 1), 16);
        int lo = Character.digit(s.charAt(i + 2), 16);
        if (hi < 0 || lo < 0) {
          throw new IllegalArgumentException(envName + " has an invalid percent-encoded character");
        }
        out.write(hi << 4 | lo);
        i += 2;
      } else {
        byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
        out.write(bytes, 0, bytes.length);
      }
    }
    return out.toString(StandardCharsets.UTF_8);
  }
}
