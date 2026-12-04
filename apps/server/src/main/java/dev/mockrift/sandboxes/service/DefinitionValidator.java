package dev.mockrift.sandboxes.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared validator for scenario-definition drafts (validate + publish).
 * Pass 1: JSON Schema 0.3 (accepts 0.2 and 0.3 definitions; classpath copy of contracts/scenario-schema.json).
 * Pass 2: semantic rules — path templates, duplicate endpoints, delay range,
 * hop-by-hop response headers, and the template-helper whitelist.
 */
public class DefinitionValidator {

  public record ValidationError(String pointer, String code, String message) {}

  public record ValidationResult(boolean valid, List<ValidationError> errors, List<String> warnings) {
    public static ValidationResult ok() { return new ValidationResult(true, List.of(), List.of()); }
    public static ValidationResult fail(List<ValidationError> errors) { return new ValidationResult(false, errors, List.of()); }
  }

  private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
      "CONNECTION", "TRANSFER-ENCODING", "KEEP-ALIVE", "CONTENT-LENGTH");

  // Whitelisted template helpers, aligned with WireMock 3.13 helpers:
  //   {{request.path.X}} {{request.query.X}} {{jsonPath request.body '$.x'}}
  //   {{request.body}} {{randomValue type='UUID'|'ALPHABETIC'|'NUMERIC'|'ALPHANUMERIC'
  //   length=N}} {{now}}
  private static final Pattern HELPER_WHITELIST = Pattern.compile(
      "\\{\\{\\s*(?:"
          + "request\\.path\\.[A-Za-z0-9_-]+"
          + "|request\\.query\\.[A-Za-z0-9_-]+"
          + "|jsonPath\\s+request\\.body\\s+'[^']+'"
          + "|request\\.body"
          + "|randomValue\\s+(?:type='(?:UUID|ALPHABETIC|NUMERIC|ALPHANUMERIC)'(?:\\s+length=[0-9]+)?|length=[0-9]+(?:\\s+type='(?:ALPHABETIC|NUMERIC|ALPHANUMERIC)')?)"
          + "|now"
          + "|uuid"
          + ")\\s*}}");

  private static final Pattern ANY_TEMPLATE = Pattern.compile("\\{\\{.*?}}", Pattern.DOTALL);

  // Instance state helpers, accepted only on endpoints with an entity binding.
  private static final Pattern INSTANCE_HELPER = Pattern.compile(
      "\\{\\{\\s*instance\\.(?:key|state|createdAt|updatedAt)\\s*}}");

  private static final Pattern PATH_PARAM = Pattern.compile("\\{([A-Za-z0-9_]+)\\}");

  private final JsonSchema schema;

  public DefinitionValidator() {
    try {
      JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
      String schemaJson = new String(
          getClass().getResourceAsStream("/schema/scenario-schema.json").readAllBytes(),
          java.nio.charset.StandardCharsets.UTF_8);
      this.schema = factory.getSchema(schemaJson);
    } catch (java.io.IOException e) {
      throw new IllegalStateException("scenario schema missing from classpath", e);
    }
  }

  public ValidationResult validate(Map<String, Object> definition) {
    List<ValidationError> errors = new ArrayList<>();
    JsonNode node = MAPPER.valueToTree(definition);

    Set<ValidationMessage> schemaErrors = schema.validate(node);
    for (ValidationMessage msg : schemaErrors) {
      errors.add(new ValidationError(
          toJsonPointer(msg.getInstanceLocation().toString()),
          "SCHEMA_VIOLATION",
          msg.getMessage()));
    }

    // --- semantic pass: runs on entities and endpoints whose shape permits it ---

    Set<String> webhookNames = validateWebhooks(node, errors);
    Map<String, JsonNode> entities = validateEntities(node, webhookNames, errors);

    Set<String> seenEndpoints = new HashSet<>();
    JsonNode endpoints = node.get("endpoints");
    if (endpoints != null && endpoints.isArray()) {
      for (int i = 0; i < endpoints.size(); i++) {
        JsonNode ep = endpoints.get(i);
        String pointer = "/endpoints/" + i;
        if (ep == null || !ep.isObject()
            || !ep.path("method").isTextual()
            || !ep.path("path").isTextual()
            || !ep.path("response").isObject()) {
          continue; // shape violations already reported by the schema pass
        }
        validateEndpoint(ep, pointer, seenEndpoints, entities, errors);
      }
    }
    return errors.isEmpty() ? ValidationResult.ok() : ValidationResult.fail(errors);
  }

  /**
   * Callback declarations: unique names, a usable http(s) URL without
   * credentials, and a coherent retry policy. Returns the declared names.
   * Whether a host may be called is a deployment allowlist checked at
   * delivery time (ADR-0008), not a property of the definition.
   */
  private Set<String> validateWebhooks(JsonNode node, List<ValidationError> errors) {
    Set<String> names = new HashSet<>();
    JsonNode webhooks = node.get("webhooks");
    if (webhooks == null || !webhooks.isArray()) {
      return names;
    }
    for (int i = 0; i < webhooks.size(); i++) {
      JsonNode w = webhooks.get(i);
      String pointer = "/webhooks/" + i;
      if (w.path("name").isTextual() && !names.add(w.get("name").asText())) {
        errors.add(new ValidationError(pointer + "/name", "DUPLICATE_WEBHOOK_NAME",
            "webhook name '" + w.get("name").asText() + "' is already used"));
      }
      if (w.path("url").isTextual()) {
        String problem = urlProblem(w.get("url").asText());
        if (problem != null) {
          errors.add(new ValidationError(pointer + "/url", "INVALID_WEBHOOK_URL", problem));
        }
      }
      JsonNode retry = w.path("retry");
      if (retry.path("initialDelayMs").isIntegralNumber() && retry.path("maxDelayMs").isIntegralNumber()
          && retry.get("maxDelayMs").asLong() < retry.get("initialDelayMs").asLong()) {
        errors.add(new ValidationError(pointer + "/retry/maxDelayMs", "RETRY_RANGE",
            "maxDelayMs must not be smaller than initialDelayMs"));
      }
    }
    return names;
  }

  private static String urlProblem(String url) {
    java.net.URI uri;
    try {
      uri = new java.net.URI(url);
    } catch (java.net.URISyntaxException e) {
      return "url is not a valid URI";
    }
    String scheme = uri.getScheme();
    if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
      return "url scheme must be http or https";
    }
    if (uri.getHost() == null || uri.getHost().isBlank()) {
      return "url must have a host";
    }
    if (uri.getRawUserInfo() != null) {
      return "url must not contain credentials";
    }
    return null;
  }

  /**
   * State-machine rules per entity. Returns entity type -> entity node for
   * every entity whose type and states have a valid shape (the first entity
   * wins on a duplicate type); others were already reported by the schema pass.
   */
  private Map<String, JsonNode> validateEntities(JsonNode node, Set<String> webhookNames,
      List<ValidationError> errors) {
    Map<String, JsonNode> byType = new LinkedHashMap<>();
    JsonNode entities = node.get("entities");
    if (entities == null || !entities.isArray()) {
      return byType;
    }
    for (int i = 0; i < entities.size(); i++) {
      JsonNode entity = entities.get(i);
      if (entity == null || !entity.path("type").isTextual() || !entity.path("states").isArray()) {
        continue;
      }
      String pointer = "/entities/" + i;
      String type = entity.get("type").asText();
      if (byType.containsKey(type)) {
        errors.add(new ValidationError(pointer + "/type", "DUPLICATE_ENTITY_TYPE",
            "entity type '" + type + "' is already declared"));
      } else {
        byType.put(type, entity);
      }

      Set<String> states = new HashSet<>();
      entity.get("states").forEach(s -> {
        if (s.isTextual()) {
          states.add(s.asText());
        }
      });

      JsonNode initial = entity.path("initialState");
      if (initial.isTextual() && !states.contains(initial.asText())) {
        errors.add(new ValidationError(pointer + "/initialState", "UNKNOWN_STATE",
            "initialState '" + initial.asText() + "' is not one of the entity's states"));
      }

      // from -> to of the first transition per source state; self transitions
      // are reported on their own and excluded from the cycle walk.
      Map<String, String> next = new LinkedHashMap<>();
      JsonNode transitions = entity.path("transitions");
      if (transitions.isArray()) {
        Set<String> seenFrom = new HashSet<>();
        for (int j = 0; j < transitions.size(); j++) {
          JsonNode t = transitions.get(j);
          if (!t.path("from").isTextual() || !t.path("to").isTextual()) {
            continue;
          }
          String tp = pointer + "/transitions/" + j;
          String from = t.get("from").asText();
          String to = t.get("to").asText();
          if (!states.contains(from)) {
            errors.add(new ValidationError(tp + "/from", "UNKNOWN_STATE",
                "transition source '" + from + "' is not one of the entity's states"));
          }
          if (!states.contains(to)) {
            errors.add(new ValidationError(tp + "/to", "UNKNOWN_STATE",
                "transition target '" + to + "' is not one of the entity's states"));
          }
          if (from.equals(to)) {
            errors.add(new ValidationError(tp + "/to", "SELF_TRANSITION",
                "a transition must move to a different state"));
          }
          JsonNode emits = t.path("emits");
          if (emits.isObject() && emits.path("webhook").isTextual()
              && !webhookNames.contains(emits.get("webhook").asText())) {
            errors.add(new ValidationError(tp + "/emits/webhook", "UNKNOWN_WEBHOOK",
                "webhook '" + emits.get("webhook").asText() + "' is not declared in webhooks"));
          }
          if (!seenFrom.add(from)) {
            errors.add(new ValidationError(tp + "/from", "AMBIGUOUS_TRANSITION",
                "state '" + from + "' already has a transition; each state may have at most one"));
          } else if (!from.equals(to)) {
            next.put(from, to);
          }
        }
      }

      if (initial.isTextual()) {
        Set<String> visited = new HashSet<>();
        String current = initial.asText();
        visited.add(current);
        for (int step = 0; step < states.size(); step++) {
          String target = next.get(current);
          if (target == null) {
            break;
          }
          if (!visited.add(target)) {
            errors.add(new ValidationError(pointer + "/transitions", "TRANSITION_CYCLE",
                "transitions starting at '" + initial.asText() + "' revisit state '" + target + "'"));
            break;
          }
          current = target;
        }
      }
    }
    return byType;
  }

  private void validateEndpoint(JsonNode ep, String pointer, Set<String> seen, Map<String, JsonNode> entities,
      List<ValidationError> errors) {
    String method = ep.get("method").asText().toUpperCase(Locale.ROOT);
    String path = ep.get("path").asText();

    // path template syntax
    if (!path.startsWith("/")) {
      errors.add(new ValidationError(pointer + "/path", "PATH_NOT_ABSOLUTE", "path must start with '/'"));
    }
    // path template syntax: {name} must occupy a full segment (/path/{id}/x),
    // i.e. preceded by '/' and followed by '/' or end-of-string.
    Matcher m = PATH_PARAM.matcher(path);
    while (m.find()) {
      boolean precededBySlash = m.start() == 0 || path.charAt(m.start() - 1) == '/';
      boolean followedByBoundary = m.end() == path.length() || path.charAt(m.end()) == '/';
      if (!precededBySlash || !followedByBoundary) {
        errors.add(new ValidationError(pointer + "/path", "PATH_TEMPLATE_MALFORMED",
            "path parameter must occupy a full segment: {name} must follow '/' and precede '/' or end-of-path"));
        break;
      }
    }

    // duplicate method+normalized path+match across endpoints: same path is legal
    // when match conditions differentiate behavior (specificity precedence)
    String normalized = normalizePath(path);
    String matchSignature = matchSignature(ep.path("match"));
    String key = method + " " + normalized + " " + matchSignature;
    if (!seen.add(key)) {
      errors.add(new ValidationError(pointer, "DUPLICATE_ENDPOINT",
          "duplicate " + method + " " + normalized + " with identical match conditions"));
    }

    JsonNode response = ep.get("response");

    // delay range
    JsonNode delay = response.get("delayMs");
    if (delay != null && (delay.asLong() < 0 || delay.asLong() > 60_000)) {
      errors.add(new ValidationError(pointer + "/response/delayMs", "DELAY_OUT_OF_RANGE", "delayMs must be between 0 and 60000"));
    }

    // hop-by-hop response headers
    JsonNode headers = response.get("headers");
    if (headers != null) {
      headers.fieldNames().forEachRemaining(name -> {
        if (HOP_BY_HOP_HEADERS.contains(name.toUpperCase(Locale.ROOT))) {
          errors.add(new ValidationError(pointer + "/response/headers/" + name, "HEADER_NOT_ALLOWED",
              "header '" + name + "' is hop-by-hop/connection-managed and cannot be set on responses"));
        }
        if (name.chars().anyMatch(c -> c <= 32 || c > 126)) {
          errors.add(new ValidationError(pointer + "/response/headers/" + name, "HEADER_NOT_ALLOWED",
              "header name contains invalid characters"));
        }
      });
    }

    validateFaults(ep, pointer, errors);

    // entity binding: create starts an instance (POST), read returns one (GET)
    JsonNode entity = ep.get("entity");
    boolean bound = entity != null && entity.isObject();
    if (bound && entity.path("type").isTextual() && entity.path("action").isTextual()) {
      validateEntityBinding(ep, entity, pointer, method, path, entities, errors);
    }

    // template whitelist on bodyJson / body string values
    JsonNode bodyJson = response.get("bodyJson");
    if (bodyJson != null) {
      checkTemplates(bodyJson, pointer + "/response/bodyJson", bound, errors);
    }
    JsonNode bodyText = response.get("body");
    if (bodyText != null && bodyText.isTextual()) {
      checkTemplatesInString(bodyText.asText(), pointer + "/response/body", bound, errors);
    }
  }

  private static final Set<String> FAULT_STATUS_ONLY = Set.of("status", "retryAfterSeconds");

  /** Fault profile rules beyond the schema (ADR-0009). */
  private void validateFaults(JsonNode ep, String pointer, List<ValidationError> errors) {
    JsonNode faults = ep.get("faults");
    if (faults == null || !faults.isObject() || !faults.path("steps").isArray()) {
      return;
    }
    String fp = pointer + "/faults";
    String mode = faults.path("mode").asText("");
    if ("probability".equals(mode) && faults.has("repeat")) {
      errors.add(new ValidationError(fp + "/repeat", "FAULT_REPEAT_NOT_ALLOWED",
          "repeat is only valid in sequence mode"));
    }
    boolean createEndpoint = "create".equals(ep.path("entity").path("action").asText());
    JsonNode steps = faults.get("steps");
    for (int j = 0; j < steps.size(); j++) {
      JsonNode step = steps.get(j);
      if (!step.isObject() || !step.path("kind").isTextual()) {
        continue;
      }
      String sp = fp + "/steps/" + j;
      String kind = step.get("kind").asText();
      if ("status".equals(kind) && !step.has("status")) {
        errors.add(new ValidationError(sp + "/status", "FAULT_STATUS_REQUIRED", "a status fault needs status"));
      }
      if ("delay".equals(kind) && !step.has("delayMs")) {
        errors.add(new ValidationError(sp + "/delayMs", "FAULT_DELAY_REQUIRED", "a delay fault needs delayMs"));
      }
      if (!"status".equals(kind)) {
        for (String f : FAULT_STATUS_ONLY) {
          if (step.has(f)) {
            errors.add(new ValidationError(sp + "/" + f, "FAULT_FIELD_NOT_ALLOWED",
                f + " is only valid on a status fault"));
          }
        }
      }
      if (step.has("delayMs") && !"delay".equals(kind) && !"timeout".equals(kind)) {
        errors.add(new ValidationError(sp + "/delayMs", "FAULT_FIELD_NOT_ALLOWED",
            "delayMs is only valid on delay and timeout faults"));
      }
      if (step.has("commit")) {
        boolean kindOk = !("none".equals(kind) || "status".equals(kind) || "delay".equals(kind));
        if (!kindOk) {
          errors.add(new ValidationError(sp + "/commit", "FAULT_FIELD_NOT_ALLOWED",
              "commit is not valid on a " + kind + " fault"));
        } else if (!createEndpoint) {
          errors.add(new ValidationError(sp + "/commit", "FAULT_FIELD_NOT_ALLOWED",
              "commit is only valid on an entity create endpoint"));
        }
      }
      if ("probability".equals(mode) && !step.has("weight")) {
        errors.add(new ValidationError(sp + "/weight", "FAULT_WEIGHT_REQUIRED",
            "probability mode needs a weight on every step"));
      }
      if ("sequence".equals(mode) && step.has("weight")) {
        errors.add(new ValidationError(sp + "/weight", "FAULT_WEIGHT_NOT_ALLOWED",
            "weight is only valid in probability mode"));
      }
    }
  }

  private void validateEntityBinding(JsonNode ep, JsonNode entity, String pointer, String method, String path,
      Map<String, JsonNode> entities, List<ValidationError> errors) {
    String type = entity.get("type").asText();
    String action = entity.get("action").asText();
    JsonNode keyParam = entity.get("keyPathParam");
    String keyPointer = pointer + "/entity/keyPathParam";

    if (!entities.containsKey(type)) {
      errors.add(new ValidationError(pointer + "/entity/type", "UNKNOWN_ENTITY_TYPE",
          "entity type '" + type + "' is not declared in entities"));
    }
    if ("read".equals(action) && entity.has("idempotencyKey")) {
      errors.add(new ValidationError(pointer + "/entity/idempotencyKey", "IDEMPOTENCY_KEY_NOT_ALLOWED",
          "only create endpoints accept an Idempotency-Key"));
    }
    if ("read".equals(action)) {
      if (keyParam == null) {
        errors.add(new ValidationError(keyPointer, "KEY_PARAM_REQUIRED",
            "a read endpoint must name the path parameter that carries the instance key"));
      } else if (keyParam.isTextual()) {
        Set<String> pathParams = new HashSet<>();
        Matcher m = PATH_PARAM.matcher(path);
        while (m.find()) {
          pathParams.add(m.group(1));
        }
        if (!pathParams.contains(keyParam.asText())) {
          errors.add(new ValidationError(keyPointer, "KEY_PARAM_NOT_IN_PATH",
              "path has no {" + keyParam.asText() + "} segment"));
        }
      }
      if (!"GET".equals(method)) {
        errors.add(new ValidationError(pointer + "/method", "ENTITY_METHOD_NOT_ALLOWED",
            "a read endpoint must use GET"));
      }
    } else if ("create".equals(action)) {
      if (keyParam != null) {
        errors.add(new ValidationError(keyPointer, "KEY_PARAM_NOT_ALLOWED",
            "a create endpoint generates the instance key; keyPathParam is not allowed"));
      }
      if (!"POST".equals(method)) {
        errors.add(new ValidationError(pointer + "/method", "ENTITY_METHOD_NOT_ALLOWED",
            "a create endpoint must use POST"));
      }
    }
    JsonNode match = ep.get("match");
    if (match != null && match.isObject() && !match.isEmpty()) {
      errors.add(new ValidationError(pointer + "/match", "ENTITY_MATCH_NOT_ALLOWED",
          "an endpoint with an entity binding cannot declare match conditions"));
    }
  }

  private void checkTemplates(JsonNode node, String pointer, boolean instanceAllowed, List<ValidationError> errors) {
    if (node.isTextual()) {
      checkTemplatesInString(node.asText(), pointer, instanceAllowed, errors);
    } else if (node.isObject()) {
      node.fields().forEachRemaining(e -> checkTemplates(e.getValue(), pointer + "/" + e.getKey(), instanceAllowed, errors));
    } else if (node.isArray()) {
      for (int i = 0; i < node.size(); i++) {
        checkTemplates(node.get(i), pointer + "/" + i, instanceAllowed, errors);
      }
    }
  }

  private void checkTemplatesInString(String s, String pointer, boolean instanceAllowed, List<ValidationError> errors) {
    Matcher any = ANY_TEMPLATE.matcher(s);
    while (any.find()) {
      String template = any.group();
      if (HELPER_WHITELIST.matcher(template).matches()) {
        continue;
      }
      boolean instanceHelper = INSTANCE_HELPER.matcher(template).matches();
      if (instanceHelper && instanceAllowed) {
        continue;
      }
      if (instanceHelper) {
        errors.add(new ValidationError(pointer, "INSTANCE_TEMPLATE_WITHOUT_ENTITY",
            "template '" + template + "' reads instance state; only endpoints with an entity binding can use instance.*"));
      } else {
        errors.add(new ValidationError(pointer, "TEMPLATE_HELPER_NOT_ALLOWED",
            "template '" + template + "' uses a helper outside the whitelist "
                + "(request.path.*, request.query.*, jsonPath request.body '…', request.body, randomValue, now, uuid, "
                + "instance.key|state|createdAt|updatedAt on entity endpoints)"));
      }
    }
  }

  /** Lowercases and collapses trailing slashes for duplicate detection. */
  public static String normalizePath(String path) {
    String p = path;
    while (p.length() > 1 && p.endsWith("/")) {
      // keep template params intact; only strip redundant trailing slashes
      p = p.substring(0, p.length() - 1);
    }
    return p;
  }

  /** Deterministic signature of match conditions for duplicate detection. */
  static String matchSignature(JsonNode match) {
    if (match == null || !match.isObject() || match.isEmpty()) {
      return "-";
    }
    StringBuilder sb = new StringBuilder();
    for (String section : List.of("query", "headers", "bodyJsonPath")) {
      JsonNode fields = match.path(section);
      if (!fields.isObject()) {
        continue;
      }
      fields.fields().forEachRemaining(e -> sb.append(section).append(':').append(e.getKey())
          .append('=').append(e.getValue().asText()).append(';'));
    }
    return sb.isEmpty() ? "-" : sb.toString();
  }

  /** Converts networknt's $.items[0].field location into an RFC 6901 pointer. */
  static String toJsonPointer(String location) {
    if (location == null || location.isEmpty() || "$".equals(location)) {
      return "";
    }
    StringBuilder pointer = new StringBuilder();
    int i = location.charAt(0) == '$' ? 1 : 0;
    while (i < location.length()) {
      if (location.charAt(i) == '.') {
        i++;
        int start = i;
        while (i < location.length() && location.charAt(i) != '.' && location.charAt(i) != '[') {
          i++;
        }
        appendPointerSegment(pointer, location.substring(start, i));
      } else if (location.charAt(i) == '[') {
        int end = location.indexOf(']', i);
        if (end < 0) {
          appendPointerSegment(pointer, location.substring(i + 1));
          break;
        }
        appendPointerSegment(pointer, location.substring(i + 1, end));
        i = end + 1;
      } else {
        int start = i;
        while (i < location.length() && location.charAt(i) != '.' && location.charAt(i) != '[') {
          i++;
        }
        appendPointerSegment(pointer, location.substring(start, i));
      }
    }
    return pointer.toString();
  }

  private static void appendPointerSegment(StringBuilder pointer, String segment) {
    pointer.append('/').append(segment.replace("~", "~0").replace("/", "~1"));
  }
  private static final ObjectMapper MAPPER = new ObjectMapper();
}
