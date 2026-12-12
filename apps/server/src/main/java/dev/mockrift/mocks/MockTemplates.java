package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.mockrift.shared.api.ApiException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Starting points with real saved definitions: payment transfer, payout with webhook, KYC check, CRUD resource.
 * A template names its items with refs; creating one assigns server ids, resolves every ref, and saves the whole
 * mock as one revision of kind template (the first save validates everything exactly like a person's saves).
 */
@Service
public class MockTemplates {

  public record Template(String id, String title, String summary, String mockName, int items) {}

  public record Started(MockService.Summary mock, String signingSecret, String mainEndpointId) {}

  private static final List<String> IDS = List.of("payment-transfer", "payout-webhook", "kyc-check", "crud-resource");
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final MockService mocks;
  private final TransactionTemplate tx;
  private final Map<String, JsonNode> byId = new LinkedHashMap<>();

  public MockTemplates(MockService mocks, TransactionTemplate tx) {
    this.mocks = mocks;
    this.tx = tx;
    for (String id : IDS) {
      try (var in = getClass().getResourceAsStream("/templates-v2/" + id + ".json")) {
        if (in == null) {
          throw new IllegalStateException("template " + id + " is missing");
        }
        byId.put(id, MAPPER.readTree(in));
      } catch (IOException e) {
        throw new IllegalStateException("cannot read template " + id, e);
      }
    }
  }

  public List<Template> list() {
    return byId.values().stream().map(t -> new Template(t.path("id").asText(), t.path("title").asText(), t.path("summary").asText(),
        t.path("mock").path("name").asText(), t.path("items").size())).toList();
  }

  /** Creates a new mock from the template; its name defaults to the template's. */
  public Started create(String templateId, String name) {
    JsonNode t = byId.get(templateId);
    if (t == null) {
      throw ApiException.badRequest("TEMPLATE_UNKNOWN", "No template is called " + templateId + ".");
    }
    String mockName = name == null || name.isBlank() ? t.path("mock").path("name").asText() : name.trim();
    return tx.execute(status -> {
      MockService.Created created = mocks.create(mockName, null);
      UUID mockId = created.mock().id();
      // ids are assigned first so refs can point forward (a resource names the endpoint whose call changes its state)
      Map<String, String> ids = new LinkedHashMap<>();
      List<String> order = new ArrayList<>();
      for (JsonNode it : t.path("items")) {
        String id = UUID.randomUUID().toString();
        order.add(id);
        if (it.hasNonNull("ref")) {
          ids.put(it.path("kind").asText() + ":" + it.path("ref").asText(), id);
        }
      }
      List<MockService.Planned> planned = new ArrayList<>();
      String main = null;
      int n = 0;
      for (JsonNode it : t.path("items")) {
        String kind = it.path("kind").asText();
        String id = order.get(n++);
        ObjectNode item = it.path("item").deepCopy();
        walk(item, ids);
        planned.add(new MockService.Planned(kind, id, MAPPER.convertValue(item, Object.class)));
        if (main == null && "endpoint".equals(kind)) {
          main = id;
        }
      }
      mocks.savePlanned(mockId, planned, "template", false);
      return new Started(mocks.summary(mockId), created.signingSecret(), main);
    });
  }

  /** Replaces resourceRef, endpointRef and targetRef by the ids of the items being created. */
  private static void walk(JsonNode node, Map<String, String> ids) {
    if (node.isObject()) {
      ObjectNode o = (ObjectNode) node;
      if (o.has("resourceRef")) {
        o.put("resourceId", ids.get("resource:" + o.remove("resourceRef").asText()));
      }
      if (o.has("endpointRef")) {
        o.put("endpointId", ids.get("endpoint:" + o.remove("endpointRef").asText()));
      }
      if (o.has("targetRef")) {
        JsonNode target = o.remove("targetRef");
        ObjectNode t = o.putObject("target");
        if (target.has("endpointRef")) {
          t.put("endpointId", ids.get("endpoint:" + target.path("endpointRef").asText()));
        }
        if (target.has("resourceRef")) {
          t.put("resourceId", ids.get("resource:" + target.path("resourceRef").asText()));
        }
      }
      o.fields().forEachRemaining(e -> walk(e.getValue(), ids));
    } else if (node.isArray()) {
      node.forEach(c -> walk(c, ids));
    }
  }
}
