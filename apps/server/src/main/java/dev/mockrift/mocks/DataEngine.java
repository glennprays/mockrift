package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.mockrift.simulation.delivery.CallbackHostPolicy;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * What a call does to stored data (BACKEND-FLOW 3.6): create, read, update or delete a record of the endpoint's
 * resource in the caller's session. Runs inside the call's transaction. Returns either the record the response
 * should show, or an early answer (not found, host not allowed, limit reached) that replaces the response.
 */
@Component
public class DataEngine {

  public static final String CALLBACK_HEADER = "mockrift-callback-url";
  private static final Set<String> RESERVED = Set.of("id", "state", "createdAt", "updatedAt");
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  private static final int LIST_LIMIT = 100;

  /** record: the single record (create, read by id, update, delete); records: a list (read without a key). */
  public record Applied(JsonNode record, JsonNode records, CallOutcome early) {
    static Applied none() {
      return new Applied(null, null, null);
    }
  }

  private final RecordStore records;
  private final StateMachine machine;
  private final CallbackHostPolicy hostPolicy;
  private final int maxRecords;

  public DataEngine(RecordStore records, StateMachine machine, CallbackHostPolicy hostPolicy,
      @Value("${mockrift.simulation.max-records-per-resource:10000}") int maxRecords) {
    this.records = records;
    this.machine = machine;
    this.hostPolicy = hostPolicy;
    this.maxRecords = maxRecords;
  }

  public Applied apply(CompiledMock mock, CompiledMock.Endpoint endpoint, Map<String, String> params, CallRequest req,
      JsonNode body, String session, Templates.Scope scope) {
    JsonNode data = endpoint.json().path("data");
    String action = data.path("action").asText("none");
    if ("none".equals(action)) {
      return Applied.none();
    }
    JsonNode resource = mock.resources().get(data.path("resourceId").asText());
    if (resource == null) {
      return Applied.none();
    }
    UUID mockId = mock.id();
    String resourceId = resource.path("id").asText();
    records.seed(mockId, session, resource);
    String keyParam = ItemValidator.keyParam(endpoint.path());
    String key = keyParam == null ? null : params.get(keyParam);

    switch (action) {
      case "create": {
        String callback = req.header(CALLBACK_HEADER);
        if (callback != null && !callback.isBlank()) {
          String problem = callbackProblem(callback.trim());
          if (problem != null) {
            return early(400, "callback_host_not_allowed", problem);
          }
          callback = callback.trim();
        } else {
          callback = null;
        }
        if (records.count(mockId, session, resourceId) >= maxRecords) {
          return early(429, "record_limit", "This session already holds " + maxRecords + " " + resource.path("name").asText() + ".");
        }
        ObjectNode fields = fields(data.path("mapping"), body, scope);
        String id = "rec_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String state = resource.hasNonNull("initialState") ? resource.get("initialState").asText() : null;
        RecordStore.Rec rec = records.insert(mockId, session, resourceId, id, fields, state, callback);
        machine.scheduleFrom(mockId, session, resource, id, state);
        machine.fireCallTriggers(mockId, session, resource, rec, endpoint.id());
        return new Applied(current(mockId, session, resourceId, id), null, null);
      }
      case "read": {
        if (key == null) {
          ArrayNode list = F.arrayNode();
          records.list(mockId, session, resourceId, LIST_LIMIT).forEach(r -> list.add(r.view()));
          return new Applied(null, list, null);
        }
        Optional<RecordStore.Rec> rec = records.find(mockId, session, resourceId, key, false);
        if (rec.isEmpty()) {
          return notFound(resource, key);
        }
        machine.fireCallTriggers(mockId, session, resource, rec.get(), endpoint.id());
        return new Applied(current(mockId, session, resourceId, key), null, null);
      }
      case "update": {
        Optional<RecordStore.Rec> rec = key == null ? Optional.empty() : records.find(mockId, session, resourceId, key, true);
        if (rec.isEmpty()) {
          return notFound(resource, key);
        }
        ObjectNode merged = rec.get().data().isObject() ? ((ObjectNode) rec.get().data()).deepCopy() : F.objectNode();
        merged.setAll(fields(data.path("mapping"), body, scope));
        records.updateData(mockId, session, resourceId, key, merged);
        machine.fireCallTriggers(mockId, session, resource, rec.get(), endpoint.id());
        return new Applied(current(mockId, session, resourceId, key), null, null);
      }
      case "delete": {
        Optional<RecordStore.Rec> rec = key == null ? Optional.empty() : records.find(mockId, session, resourceId, key, true);
        if (rec.isEmpty()) {
          return notFound(resource, key);
        }
        JsonNode shown = rec.get().view();
        machine.fireCallTriggers(mockId, session, resource, rec.get(), endpoint.id());
        records.delete(mockId, session, resourceId, key);
        return new Applied(shown, null, null);
      }
      default:
        return Applied.none();
    }
  }

  private JsonNode current(UUID mockId, String session, String resourceId, String id) {
    return records.find(mockId, session, resourceId, id, false).<JsonNode>map(RecordStore.Rec::view).orElse(F.nullNode());
  }

  /** Mapping values are rendered with the request in scope; with no mapping the request body's fields are stored. */
  private static ObjectNode fields(JsonNode mapping, JsonNode body, Templates.Scope scope) {
    ObjectNode out = F.objectNode();
    if (mapping.isObject() && mapping.size() > 0) {
      mapping.fields().forEachRemaining(e -> out.set(e.getKey(), Templates.renderJson(e.getValue(), scope)));
    } else if (body != null && body.isObject()) {
      out.setAll(((ObjectNode) body).deepCopy());
    }
    RESERVED.forEach(out::remove);
    return out;
  }

  private Applied notFound(JsonNode resource, String key) {
    return early(404, "not_found", "No " + resource.path("name").asText() + " record" + (key == null ? "" : " with id " + key) + " in this session.");
  }

  private static Applied early(int status, String code, String message) {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("Content-Type", "application/json");
    ObjectNode body = F.objectNode();
    body.put("error", code);
    body.put("message", message);
    return new Applied(null, null, new CallOutcome(status, headers, body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), 0,
        CallOutcome.Fault.NONE, true, null, null, List.of(), null, null, null));
  }

  /** A plain-words problem with a record callback URL, or null when it may be used (checked again at dial time). */
  public String callbackProblem(String url) {
    String problem = ReceiverUrls.problem(url);
    if (problem != null) {
      return "Mockrift-Callback-Url: " + problem;
    }
    String host = URI.create(url).getHost();
    if (!hostPolicy.isHostAllowed(host)) {
      return host + " is outside the hosts this server allows for callbacks.";
    }
    return null;
  }
}
