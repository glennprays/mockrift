package dev.mockrift.ai;

import dev.mockrift.shared.api.ApiException;
import dev.mockrift.shared.security.SecretCipher;
import dev.mockrift.simulation.delivery.CallbackHostPolicy;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Validates and stores the AI provider configuration; hands out decrypted connections (ADR-0010). */
@Service
public class AiSettingsService {

  public record View(String baseUrl, String model, boolean apiKeySet, boolean consentGiven,
      boolean encryptionAvailable, boolean ready) {}

  public record Connection(String baseUrl, String apiKey, String model) {}

  private final AiSettingsRepository repository;
  private final SecretCipher cipher;
  private final Clock clock;

  public AiSettingsService(AiSettingsRepository repository, SecretCipher cipher, Clock clock) {
    this.repository = repository;
    this.cipher = cipher;
    this.clock = clock;
  }

  public View get() {
    return repository.find().map(this::view).orElse(new View(null, null, false, false, cipher.available(), false));
  }

  private View view(AiSettingsRepository.Row r) {
    boolean keySet = r.apiKeyEnc() != null;
    boolean consent = r.consentAt() != null;
    boolean ready = r.baseUrl() != null && r.model() != null && keySet && consent && cipher.available();
    return new View(r.baseUrl(), r.model(), keySet, consent, cipher.available(), ready);
  }

  public View save(String baseUrl, String model, String apiKey, boolean consent) {
    if (!cipher.available()) {
      throw ApiException.conflict("SECRET_KEY_MISSING", "set MOCKRIFT_SECRET_KEY to store an AI provider key");
    }
    String url = normalizeBaseUrl(baseUrl);
    String m = null;
    if (model != null && !model.isBlank()) {
      m = model.trim();
      if (m.length() > 128) {
        throw ApiException.badRequest("BAD_REQUEST", "model must be at most 128 characters");
      }
    }
    Optional<AiSettingsRepository.Row> existing = repository.find();
    boolean sameUrl = existing.isPresent() && url.equals(existing.get().baseUrl());
    String keyEnc;
    if (apiKey != null) {
      String trimmed = apiKey.trim();
      if (trimmed.isEmpty() || trimmed.length() > 512) {
        throw ApiException.badRequest("BAD_REQUEST", "apiKey must be 1 to 512 characters");
      }
      keyEnc = cipher.encrypt(trimmed);
    } else {
      // a key must never be sent to a host it was not entered for
      keyEnc = sameUrl ? existing.get().apiKeyEnc() : null;
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    OffsetDateTime consentAt = null;
    if (consent) {
      consentAt = sameUrl && existing.get().consentAt() != null ? existing.get().consentAt() : now;
    }
    AiSettingsRepository.Row row = new AiSettingsRepository.Row(url, m, keyEnc, consentAt);
    repository.upsert(row, now);
    return view(row);
  }

  public void clear() {
    repository.delete();
  }

  public Connection requireConnection(boolean needModelAndConsent) {
    AiSettingsRepository.Row r = repository.find().orElseThrow(AiSettingsService::notConfigured);
    if (r.apiKeyEnc() == null || !cipher.available()) {
      throw notConfigured();
    }
    if (needModelAndConsent) {
      if (r.model() == null) {
        throw notConfigured();
      }
      if (r.consentAt() == null) {
        throw ApiException.conflict("AI_CONSENT_REQUIRED", "consent to send data to the AI provider in Settings");
      }
    }
    String key;
    try {
      key = cipher.decrypt(r.apiKeyEnc());
    } catch (SecretCipher.UnreadableSecretException e) {
      throw ApiException.conflict("AI_KEY_UNREADABLE",
          "the stored API key cannot be decrypted with the current MOCKRIFT_SECRET_KEY; enter it again");
    }
    requireAllowedHost(URI.create(r.baseUrl()).getHost());
    return new Connection(r.baseUrl(), key, r.model());
  }

  private static ApiException notConfigured() {
    return ApiException.conflict("AI_NOT_CONFIGURED", "configure an AI provider in Settings");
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
