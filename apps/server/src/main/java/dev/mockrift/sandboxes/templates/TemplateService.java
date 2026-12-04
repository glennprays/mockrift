package dev.mockrift.sandboxes.templates;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.sandboxes.service.DefinitionValidator;
import dev.mockrift.sandboxes.service.ReceiverHostValidator;
import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.sandboxes.service.Slugs;
import dev.mockrift.shared.api.ApiException;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Five synthetic starting points (classpath {@code templates/*.json}). A template becomes a mock and its first draft
 * atomically. Receiver hosts are checked against the operator allowlist: the draft is always created, and a receiver
 * that cannot be called is reported so the UI can show it inline; publishing refuses until it is fixed.
 */
@Service
public class TemplateService {

  public record Template(String id, String title, String summary, boolean needsReceiver) {}

  public record FromTemplate(SandboxService.Created created, List<DefinitionValidator.ValidationError> warnings) {}

  private static final List<String> IDS =
      List.of("payment-transfer", "payout-webhook", "card-charge-3ds", "kyc-check", "webhook-only");
  static final String PLACEHOLDER_RECEIVER = "https://receiver.example.test/hooks";
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final SandboxService sandboxes;
  private final DefinitionValidator validator;
  private final ReceiverHostValidator receiverHosts;
  private final Map<String, JsonNode> byId = new LinkedHashMap<>();

  public TemplateService(SandboxService sandboxes, DefinitionValidator validator, ReceiverHostValidator receiverHosts) {
    this.sandboxes = sandboxes;
    this.validator = validator;
    this.receiverHosts = receiverHosts;
    for (String id : IDS) {
      try (var in = getClass().getResourceAsStream("/templates/" + id + ".json")) {
        if (in == null) {
          throw new IllegalStateException("template " + id + " is missing from the classpath");
        }
        byId.put(id, MAPPER.readTree(in));
      } catch (IOException e) {
        throw new IllegalStateException("cannot read template " + id, e);
      }
    }
  }

  public List<Template> list() {
    return byId.values().stream()
        .map(t -> new Template(t.get("id").asText(), t.get("title").asText(), t.get("summary").asText(),
            t.get("needsReceiver").asBoolean()))
        .toList();
  }

  /** The template's definition with the entered name and receiver filled in (not persisted). */
  public Map<String, Object> render(String templateId, String name, String receiverUrl) {
    JsonNode template = byId.get(templateId);
    if (template == null) {
      throw ApiException.badRequest("TEMPLATE_UNKNOWN", "no template named " + templateId);
    }
    if (receiverUrl != null && !receiverUrl.isBlank()) {
      try {
        URI uri = URI.create(receiverUrl.trim());
        if (uri.getHost() == null || !(uri.getScheme().equals("http") || uri.getScheme().equals("https"))
            || uri.getRawUserInfo() != null) {
          throw new IllegalArgumentException();
        }
      } catch (RuntimeException e) {
        throw ApiException.badRequest("RECEIVER_URL_INVALID",
            "the receiver URL must be an http or https address without credentials");
      }
    }
    String receiver = receiverUrl == null || receiverUrl.isBlank() ? PLACEHOLDER_RECEIVER : receiverUrl.trim();
    Map<String, Object> definition = MAPPER.convertValue(template.get("definition").deepCopy(),
        new TypeReference<LinkedHashMap<String, Object>>() {});
    definition.put("name", name);
    if (definition.get("webhooks") instanceof List<?> hooks) {
      for (Object hook : hooks) {
        @SuppressWarnings("unchecked")
        Map<String, Object> h = (Map<String, Object>) hook;
        h.put("url", receiver);
      }
    }
    return definition;
  }

  public FromTemplate create(String templateId, String name, String receiverUrl) {
    String clean = name == null ? "" : name.trim();
    if (clean.isEmpty() || clean.length() > 200) {
      throw ApiException.badRequest("BAD_REQUEST", "name must be 1 to 200 characters");
    }
    String slug = Slugs.slugify(clean);
    if (slug.isEmpty()) {
      throw ApiException.badRequest("INVALID_SLUG", "the name needs at least one letter or digit");
    }
    Map<String, Object> definition = render(templateId, clean, receiverUrl);
    DefinitionValidator.ValidationResult valid = validator.validate(definition);
    if (!valid.valid()) {
      throw new IllegalStateException("template " + templateId + " is invalid: " + valid.errors());
    }
    SandboxService.Created created = sandboxes.create(slug, clean, definition);
    return new FromTemplate(created, new ArrayList<>(receiverHosts.check(definition)));
  }
}
