package dev.mockrift.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.mockrift.sandboxes.importing.DocumentParser;
import dev.mockrift.sandboxes.importing.ImportException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Turns an untrusted model reply into a definition map; validation stays with DefinitionValidator (ADR-0010). */
public final class AiOutputParser {

  /** The reply contains no usable JSON object. */
  public static class OutputInvalid extends Exception {
    public OutputInvalid(String message) {
      super(message);
    }
  }

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Set<String> ENDPOINT_KEYS = Set.of("method", "path", "entity", "faults", "match", "response");
  private static final Set<String> RESPONSE_KEYS = Set.of("status", "headers", "bodyJson", "body", "delayMs");

  private AiOutputParser() {}

  public static Map<String, Object> parse(String text) throws OutputInvalid {
    if (text == null || text.length() > DocumentParser.MAX_CHARS) {
      throw new OutputInvalid("the reply is empty or exceeds 1 MiB");
    }
    int start = text.indexOf('{');
    int end = text.lastIndexOf('}');
    if (start < 0 || end < start) {
      throw new OutputInvalid("the reply contains no JSON object");
    }
    ObjectNode root;
    try {
      root = ((ObjectNode) DocumentParser.parse(text.substring(start, end + 1))).deepCopy();
    } catch (ImportException e) {
      throw new OutputInvalid(e.getMessage());
    }
    List<String> dropped = new ArrayList<>();
    root.put("schemaVersion", "0.3");
    JsonNode endpoints = root.get("endpoints");
    if (endpoints != null && endpoints.isArray()) {
      for (int i = 0; i < endpoints.size(); i++) {
        if (endpoints.get(i) instanceof ObjectNode ep) {
          ep.remove("id");
          String base = "/endpoints/" + i;
          dropUnknown(ep, ENDPOINT_KEYS, base, dropped);
          if (ep.get("response") instanceof ObjectNode resp) {
            dropUnknown(resp, RESPONSE_KEYS, base + "/response", dropped);
          }
        }
      }
    }
    if (!dropped.isEmpty()) {
      JsonNode existing = root.get("warnings");
      if (existing == null || existing.isNull()) {
        existing = root.putArray("warnings");
      }
      if (existing instanceof ArrayNode warnings) {
        dropped.forEach(d -> warnings.add("dropped unknown field " + d));
      }
    }
    return MAPPER.convertValue(root, new TypeReference<LinkedHashMap<String, Object>>() {});
  }

  private static void dropUnknown(ObjectNode node, Set<String> allowed, String base, List<String> dropped) {
    for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
      String name = it.next();
      if (!allowed.contains(name)) {
        it.remove();
        dropped.add(base + "/" + name);
      }
    }
  }
}
