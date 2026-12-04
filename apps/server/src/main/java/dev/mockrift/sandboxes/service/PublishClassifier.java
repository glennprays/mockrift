package dev.mockrift.sandboxes.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Compares a draft with the live revision and says whether publishing it keeps state (hot) or clears it (state).
 *
 * <ul>
 *   <li><b>state</b>: states added or removed, initial state changed, a transition added, removed, or changed in
 *       from, to, timing (afterMs) or emitted event. These change what existing items will do, so the run restarts.
 *   <li><b>hot</b>: everything else, including response status, body, headers and delay, match rules, endpoints
 *       added or removed, idempotency mode, and a webhook's receiver URL or retry settings (these apply to future
 *       deliveries).
 * </ul>
 *
 * Pure and deterministic; the same two definitions always give the same answer and the same checksum.
 */
public final class PublishClassifier {

  private static final ObjectMapper MAPPER = new ObjectMapper()
      .configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

  public enum Class {
    HOT("hot"), STATE("state");

    private final String wire;

    Class(String wire) {
      this.wire = wire;
    }

    public String wire() {
      return wire;
    }
  }

  public record Change(Class kind, String pointer, String summary) {}

  public record Diff(Class classification, List<Change> changes) {}

  private PublishClassifier() {}

  /** {@code live} may be null (never published): everything is new, nothing to preserve, so it is hot. */
  public static Diff diff(Map<String, Object> live, Map<String, Object> draft) {
    JsonNode a = live == null ? null : MAPPER.valueToTree(live);
    JsonNode b = MAPPER.valueToTree(draft);
    List<Change> changes = new ArrayList<>();
    if (a == null) {
      return new Diff(Class.HOT, changes);
    }
    entities(a.path("entities"), b.path("entities"), changes);
    webhooks(a.path("webhooks"), b.path("webhooks"), changes);
    endpoints(a.path("endpoints"), b.path("endpoints"), changes);
    boolean state = changes.stream().anyMatch(c -> c.kind() == Class.STATE);
    return new Diff(state ? Class.STATE : Class.HOT, changes);
  }

  /** Stable fingerprint of the draft so a stale confirmation is detected before anything mutates. */
  public static String checksum(Map<String, Object> draft) {
    try {
      byte[] bytes = MAPPER.writeValueAsBytes(MAPPER.valueToTree(draft));
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 32);
    } catch (NoSuchAlgorithmException | com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---- state model: any change is a state change ----

  private static void entities(JsonNode live, JsonNode draft, List<Change> out) {
    Map<String, JsonNode> before = byKey(live, "type");
    Map<String, JsonNode> after = byKey(draft, "type");
    for (var e : before.entrySet()) {
      JsonNode now = after.get(e.getKey());
      String at = "/entities/" + indexOf(live, "type", e.getKey());
      if (now == null) {
        out.add(new Change(Class.STATE, at, "State flow " + e.getKey() + " was removed"));
        continue;
      }
      if (!e.getValue().path("states").equals(now.path("states"))) {
        out.add(new Change(Class.STATE, at + "/states", "States of " + e.getKey() + " changed"));
      }
      if (!Objects.equals(text(e.getValue(), "initialState"), text(now, "initialState"))) {
        out.add(new Change(Class.STATE, at + "/initialState", "Initial state of " + e.getKey() + " changed"));
      }
      transitions(e.getKey(), at, e.getValue().path("transitions"), now.path("transitions"), out);
    }
    for (String type : after.keySet()) {
      if (!before.containsKey(type)) {
        out.add(new Change(Class.STATE, "/entities/" + indexOf(draft, "type", type), "State flow " + type + " was added"));
      }
    }
  }

  private static void transitions(String type, String at, JsonNode live, JsonNode draft, List<Change> out) {
    List<JsonNode> a = list(live);
    List<JsonNode> b = list(draft);
    int shared = Math.min(a.size(), b.size());
    for (int i = 0; i < shared; i++) {
      JsonNode x = a.get(i);
      JsonNode y = b.get(i);
      String where = at + "/transitions/" + i;
      if (!Objects.equals(text(x, "from"), text(y, "from")) || !Objects.equals(text(x, "to"), text(y, "to"))) {
        out.add(new Change(Class.STATE, where, "A move of " + type + " now goes " + text(y, "from") + " to " + text(y, "to")));
      } else if (x.path("afterMs").asLong(-1) != y.path("afterMs").asLong(-1)) {
        out.add(new Change(Class.STATE, where + "/afterMs",
            text(y, "from") + " to " + text(y, "to") + " now takes a different time"));
      } else if (!x.path("emits").equals(y.path("emits"))) {
        out.add(new Change(Class.STATE, where + "/emits",
            text(y, "from") + " to " + text(y, "to") + " now sends a different webhook event"));
      }
    }
    for (int i = shared; i < a.size(); i++) {
      out.add(new Change(Class.STATE, at + "/transitions/" + i, "A move of " + type + " was removed"));
    }
    for (int i = shared; i < b.size(); i++) {
      out.add(new Change(Class.STATE, at + "/transitions/" + i, "A move of " + type + " was added"));
    }
  }

  // ---- webhooks: receiver and retry settings are hot; a webhook that transitions use is looked up by name ----

  private static void webhooks(JsonNode live, JsonNode draft, List<Change> out) {
    Map<String, JsonNode> before = byKey(live, "name");
    Map<String, JsonNode> after = byKey(draft, "name");
    for (var e : before.entrySet()) {
      JsonNode now = after.get(e.getKey());
      if (now == null) {
        out.add(new Change(Class.HOT, "/webhooks/" + indexOf(live, "name", e.getKey()), "Webhook " + e.getKey() + " was removed"));
      } else if (!e.getValue().equals(now)) {
        out.add(new Change(Class.HOT, "/webhooks/" + indexOf(draft, "name", e.getKey()),
            "Webhook " + e.getKey() + " changed; it applies to future deliveries"));
      }
    }
    for (String name : after.keySet()) {
      if (!before.containsKey(name)) {
        out.add(new Change(Class.HOT, "/webhooks/" + indexOf(draft, "name", name), "Webhook " + name + " was added"));
      }
    }
  }

  // ---- endpoints: always hot ----

  private static void endpoints(JsonNode live, JsonNode draft, List<Change> out) {
    Map<String, JsonNode> before = new java.util.LinkedHashMap<>();
    Map<String, JsonNode> after = new java.util.LinkedHashMap<>();
    for (JsonNode e : live) {
      before.put(endpointKey(e), e);
    }
    for (JsonNode e : draft) {
      after.put(endpointKey(e), e);
    }
    int changedResponses = 0;
    for (var e : before.entrySet()) {
      JsonNode now = after.get(e.getKey());
      if (now == null) {
        out.add(new Change(Class.HOT, "/endpoints", e.getKey() + " was removed"));
      } else if (!stripId(e.getValue()).equals(stripId(now))) {
        changedResponses++;
        out.add(new Change(Class.HOT, "/endpoints", e.getKey() + " changed"));
      }
    }
    for (String key : after.keySet()) {
      if (!before.containsKey(key)) {
        out.add(new Change(Class.HOT, "/endpoints", key + " was added"));
      }
    }
  }

  private static String endpointKey(JsonNode ep) {
    // the identity is method + path + match rules, the same notion the validator uses for duplicates
    return text(ep, "method") + " " + text(ep, "path") + (ep.path("match").isMissingNode() || ep.path("match").isEmpty() ? "" : " " + ep.path("match"));
  }

  private static JsonNode stripId(JsonNode ep) {
    com.fasterxml.jackson.databind.node.ObjectNode copy = ep.deepCopy();
    copy.remove("id");
    return copy;
  }

  // ---- helpers ----

  private static Map<String, JsonNode> byKey(JsonNode array, String key) {
    Map<String, JsonNode> out = new java.util.LinkedHashMap<>();
    for (JsonNode n : array) {
      out.put(text(n, key), n);
    }
    return out;
  }

  private static int indexOf(JsonNode array, String key, String value) {
    for (int i = 0; i < array.size(); i++) {
      if (value.equals(text(array.get(i), key))) {
        return i;
      }
    }
    return 0;
  }

  private static List<JsonNode> list(JsonNode array) {
    List<JsonNode> out = new ArrayList<>();
    array.forEach(out::add);
    return out;
  }

  private static String text(JsonNode node, String field) {
    return node.path(field).isMissingNode() || node.path(field).isNull() ? null : node.path(field).asText();
  }

  /** Reserved so callers that only need bytes for a stable comparison do not depend on Jackson. */
  static byte[] canonical(Map<String, Object> definition) {
    try {
      return MAPPER.writeValueAsString(MAPPER.valueToTree(definition)).getBytes(StandardCharsets.UTF_8);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
