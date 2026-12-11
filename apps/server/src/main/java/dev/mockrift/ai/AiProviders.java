package dev.mockrift.ai;

import dev.mockrift.activity.ActivityService;
import dev.mockrift.shared.api.ApiException;
import dev.mockrift.shared.security.SecretCipher;
import dev.mockrift.outbound.CallbackHostPolicy;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Connected model providers, the defaults new conversations start with, and the adapters that talk to them
 * (ADR-0014). A key is encrypted with the provider id bound in, is validated with one cheap call before anything is
 * stored, and is never returned: only its last four characters are.
 */
@Service
public class AiProviders {

  public static final List<String> TYPES = List.of("openai-compatible", "anthropic", "openai", "google");

  public record Provider(UUID id, String type, String name, String baseUrl, String keyLast4, String status,
      String statusMessage, OffsetDateTime createdAt) {}

  public record Defaults(UUID providerId, String model, String effort) {}

  public record Config(List<Provider> providers, Defaults defaults, boolean encryptionAvailable) {}

  public record Model(UUID providerId, String providerName, String id, boolean supportsEffort) {}

  /** A decrypted connection. Never serialized, logged or put in a prompt. */
  public record Connection(UUID providerId, String type, String baseUrl, String apiKey) {}

  private final JdbcTemplate jdbc;
  private final SecretCipher cipher;
  private final Clock clock;
  private final ActivityService activity;
  private final Map<String, ProviderAdapter> adapters;

  public AiProviders(JdbcTemplate jdbc, SecretCipher cipher, Clock clock, ActivityService activity,
      @Value("${mockrift.ai.timeout:120s}") java.time.Duration timeout,
      @Value("${mockrift.ai.models-timeout:15s}") java.time.Duration modelsTimeout) {
    this.jdbc = jdbc;
    this.cipher = cipher;
    this.clock = clock;
    this.activity = activity;
    OpenAiAdapter openai = new OpenAiAdapter(timeout, modelsTimeout);
    this.adapters = Map.of("openai", openai, "openai-compatible", openai,
        "anthropic", new AnthropicAdapter(timeout, modelsTimeout), "google", new GoogleAdapter(timeout, modelsTimeout));
  }

  public ProviderAdapter adapter(String type) {
    return adapters.get(type);
  }

  // ---- reads ----

  public Config config() {
    return new Config(list(), defaults(), true);
  }

  public List<Provider> list() {
    return jdbc.query("SELECT id, type, name, base_url, key_last4, status, status_message, created_at "
        + "FROM ai_providers ORDER BY created_at, name", (rs, i) -> new Provider(rs.getObject(1, UUID.class),
        rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
        rs.getObject(8, OffsetDateTime.class)));
  }

  public Optional<Provider> find(UUID id) {
    return list().stream().filter(p -> p.id().equals(id)).findFirst();
  }

  public Defaults defaults() {
    return jdbc.query("SELECT provider_id, model, effort FROM ai_defaults WHERE id = 1",
        (rs, i) -> new Defaults(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)))
        .stream().findFirst().orElse(new Defaults(null, null, null));
  }

  /** Models of every connected provider. A provider that fails to answer is skipped, not fatal. */
  public List<Model> models() {
    List<Model> out = new ArrayList<>();
    for (Provider p : list()) {
      if (!"connected".equals(p.status())) {
        continue;
      }
      try {
        for (ProviderAdapter.ModelInfo m : adapter(p.type()).listModels(connection(p.id()))) {
          out.add(new Model(p.id(), p.name(), m.id(), m.supportsEffort()));
        }
      } catch (AiProviderException e) {
        // listed in Settings with its status; the model picker simply has none of its models
      }
    }
    return out;
  }

  /** The connection for a provider, decrypted just before use. */
  public Connection connection(UUID providerId) {
    Provider p = find(providerId).orElseThrow(() -> ApiException.notFound("That provider no longer exists."));
    String stored = jdbc.queryForObject("SELECT key_enc FROM ai_providers WHERE id = ?", String.class, providerId);
    String key;
    try {
      key = cipher.decrypt(SecretCipher.Purpose.AI_PROVIDER_KEY, providerId.toString(), stored);
    } catch (SecretCipher.UnreadableSecretException e) {
      throw ApiException.conflict("AI_KEY_UNREADABLE", "The stored key cannot be read. Enter it again in Settings.");
    }
    if (p.baseUrl() != null) {
      requireAllowedHost(URI.create(p.baseUrl()).getHost());
    }
    return new Connection(providerId, p.type(), p.baseUrl(), key);
  }

  /** The default provider and model, or a plain "connect a provider" error. */
  public record Selected(Connection connection, String model, String effort) {}

  public Selected requireDefault() {
    Defaults d = defaults();
    if (d.providerId() == null || d.model() == null) {
      throw ApiException.conflict("NO_MODEL", "Connect a model provider and choose a default model in Settings.");
    }
    return new Selected(connection(d.providerId()), d.model(), d.effort());
  }

  // ---- writes ----

  public Provider create(String type, String name, String baseUrl, String apiKey) {
    String t = requireType(type);
    String n = requireName(name);
    String url = urlFor(t, baseUrl);
    String key = requireKey(apiKey);
    UUID id = UUID.randomUUID();
    validate(new Connection(id, t, url, key), t);
    OffsetDateTime now = OffsetDateTime.now(clock);
    try {
      jdbc.update("INSERT INTO ai_providers (id, type, name, base_url, key_enc, key_last4, status, status_message, created_at) "
          + "VALUES (?, ?, ?, ?, ?, ?, 'connected', NULL, ?)", id, t, n, url,
          cipher.encrypt(SecretCipher.Purpose.AI_PROVIDER_KEY, id.toString(), key), last4(key), now);
    } catch (org.springframework.dao.DuplicateKeyException e) {
      throw ApiException.conflict("PROVIDER_NAME_TAKEN", "A provider with that name already exists.");
    }
    activity.record("ai.provider.add", null, Map.of("name", n, "type", t));
    return find(id).orElseThrow();
  }

  public Provider update(UUID id, String name, String baseUrl, String apiKey) {
    Provider current = find(id).orElseThrow(() -> ApiException.notFound("That provider no longer exists."));
    String n = name == null ? current.name() : requireName(name);
    String url = baseUrl == null ? current.baseUrl() : urlFor(current.type(), baseUrl);
    boolean urlChanged = baseUrl != null && !java.util.Objects.equals(url, current.baseUrl());
    if (urlChanged && apiKey == null) {
      // a key must never be sent to a host it was not entered for
      throw ApiException.badRequest("BAD_REQUEST", "Enter the key again when the address changes.");
    }
    String key = apiKey == null ? connection(id).apiKey() : requireKey(apiKey);
    validate(new Connection(id, current.type(), url, key), current.type());
    try {
      jdbc.update("UPDATE ai_providers SET name = ?, base_url = ?, key_enc = ?, key_last4 = ?, status = 'connected', "
          + "status_message = NULL WHERE id = ?", n, url,
          cipher.encrypt(SecretCipher.Purpose.AI_PROVIDER_KEY, id.toString(), key), last4(key), id);
    } catch (org.springframework.dao.DuplicateKeyException e) {
      throw ApiException.conflict("PROVIDER_NAME_TAKEN", "A provider with that name already exists.");
    }
    activity.record("ai.provider.update", null, Map.of("name", n, "keyReplaced", apiKey != null));
    return find(id).orElseThrow();
  }

  public void delete(UUID id) {
    Provider p = find(id).orElseThrow(() -> ApiException.notFound("That provider no longer exists."));
    jdbc.update("DELETE FROM ai_providers WHERE id = ?", id);
    activity.record("ai.provider.remove", null, Map.of("name", p.name()));
  }

  public Defaults setDefaults(UUID providerId, String model, String effort) {
    String e = effort == null || effort.isBlank() ? null : effort;
    if (e != null && !List.of("low", "medium", "high").contains(e)) {
      throw ApiException.badRequest("BAD_REQUEST", "Effort must be low, medium or high.");
    }
    if (providerId != null) {
      find(providerId).orElseThrow(() -> ApiException.notFound("That provider no longer exists."));
    }
    String m = model == null || model.isBlank() ? null : model.trim();
    if (m != null && m.length() > 128) {
      throw ApiException.badRequest("BAD_REQUEST", "model must be at most 128 characters");
    }
    jdbc.update("INSERT INTO ai_defaults (id, provider_id, model, effort) VALUES (1, ?, ?, ?) ON CONFLICT (id) "
        + "DO UPDATE SET provider_id = EXCLUDED.provider_id, model = EXCLUDED.model, effort = EXCLUDED.effort",
        providerId, m, e);
    activity.record("ai.defaults", null, Map.of("model", m == null ? "" : m));
    return defaults();
  }

  // ---- validation ----

  /** One cheap call. A failure stores nothing and carries the typed provider error. */
  private void validate(Connection c, String type) {
    adapter(type).listModels(c);
  }

  private static String requireType(String type) {
    if (type == null || !TYPES.contains(type)) {
      throw ApiException.badRequest("BAD_REQUEST", "type must be one of " + String.join(", ", TYPES));
    }
    return type;
  }

  private static String requireName(String name) {
    if (name == null || name.isBlank() || name.trim().length() > 64) {
      throw ApiException.badRequest("BAD_REQUEST", "name must be 1 to 64 characters");
    }
    return name.trim();
  }

  private static String requireKey(String apiKey) {
    if (apiKey == null || apiKey.isBlank() || apiKey.trim().length() > 512) {
      throw ApiException.badRequest("BAD_REQUEST", "apiKey must be 1 to 512 characters");
    }
    return apiKey.trim();
  }

  private static String urlFor(String type, String baseUrl) {
    if (!type.equals("openai-compatible")) {
      if (baseUrl != null && !baseUrl.isBlank()) {
        throw ApiException.badRequest("BAD_REQUEST", "only an openai-compatible provider has an address");
      }
      return null;
    }
    return normalizeBaseUrl(baseUrl);
  }

  private static String last4(String key) {
    return key.length() <= 4 ? key : key.substring(key.length() - 4);
  }

  static String normalizeBaseUrl(String raw) {
    if (raw == null || raw.isBlank()) {
      throw ApiException.badRequest("BAD_REQUEST", "baseUrl is required");
    }
    String url = raw.trim();
    while (url.endsWith("/")) {
      url = url.substring(0, url.length() - 1);
    }
    if (url.length() > 2048) {
      throw invalidUrl("baseUrl must be at most 2048 characters");
    }
    URI uri;
    try {
      uri = new URI(url);
    } catch (java.net.URISyntaxException e) {
      throw invalidUrl("baseUrl is not a valid URL");
    }
    String scheme = uri.getScheme();
    if (scheme == null || !(scheme.equals("http") || scheme.equals("https"))) {
      throw invalidUrl("baseUrl must use http or https");
    }
    if (uri.getHost() == null) {
      throw invalidUrl("baseUrl needs a host");
    }
    if (uri.getRawUserInfo() != null) {
      throw invalidUrl("baseUrl must not contain credentials");
    }
    if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
      throw invalidUrl("baseUrl must not contain a query or fragment");
    }
    requireAllowedHost(uri.getHost());
    return url;
  }

  static void requireAllowedHost(String host) {
    InetAddress[] addresses;
    try {
      addresses = InetAddress.getAllByName(host);
    } catch (UnknownHostException e) {
      throw invalidUrl("host does not resolve");
    }
    for (InetAddress a : addresses) {
      if (CallbackHostPolicy.isForbiddenAddress(a)) {
        throw invalidUrl("host resolves to a forbidden address");
      }
    }
  }

  private static ApiException invalidUrl(String reason) {
    return ApiException.badRequest("AI_BASE_URL_INVALID", reason);
  }
}
