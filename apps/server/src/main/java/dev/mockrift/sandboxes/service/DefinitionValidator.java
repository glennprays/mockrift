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

    // --- semantic pass: runs on endpoints whose shape permits it ---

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
        validateEndpoint(ep, pointer, seenEndpoints, errors);
      }
    }
    return errors.isEmpty() ? ValidationResult.ok() : ValidationResult.fail(errors);
  }

  private void validateEndpoint(JsonNode ep, String pointer, Set<String> seen, List<ValidationError> errors) {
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

    // template whitelist on bodyJson / body string values
    JsonNode bodyJson = response.get("bodyJson");
    if (bodyJson != null) {
      checkTemplates(bodyJson, pointer + "/response/bodyJson", errors);
    }
    JsonNode bodyText = response.get("body");
    if (bodyText != null && bodyText.isTextual()) {
      checkTemplatesInString(bodyText.asText(), pointer + "/response/body", errors);
    }
  }

  private void checkTemplates(JsonNode node, String pointer, List<ValidationError> errors) {
    if (node.isTextual()) {
      checkTemplatesInString(node.asText(), pointer, errors);
    } else if (node.isObject()) {
      node.fields().forEachRemaining(e -> checkTemplates(e.getValue(), pointer + "/" + e.getKey(), errors));
    } else if (node.isArray()) {
      for (int i = 0; i < node.size(); i++) {
        checkTemplates(node.get(i), pointer + "/" + i, errors);
      }
    }
  }

  private void checkTemplatesInString(String s, String pointer, List<ValidationError> errors) {
    Matcher any = ANY_TEMPLATE.matcher(s);
    while (any.find()) {
      if (!HELPER_WHITELIST.matcher(any.group()).matches()) {
        errors.add(new ValidationError(pointer, "TEMPLATE_HELPER_NOT_ALLOWED",
            "template '" + any.group() + "' uses a helper outside the whitelist "
                + "(request.path.*, request.query.*, jsonPath request.body '…', request.body, randomValue, now, uuid)"));
      }
    }
  }

  /** Lowercases and collapses trailing slashes for duplicate detection. */
  static String normalizePath(String path) {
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
