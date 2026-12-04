package dev.mockrift.sandboxes.importing;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Turns an imported document into a Mockrift definition (ADR-0009). Persistence stays with SandboxService. */
@Service
public class ImportService {

  public record ImportResult(Map<String, Object> definition, String detectedFormat, List<String> warnings) {}

  private static final ObjectMapper MAPPER = new ObjectMapper();

  public ImportResult convert(String text, String format) {
    JsonNode root = DocumentParser.parse(text);
    String detected = switch (format) {
      case "mockrift", "openapi" -> format;
      default -> detect(root);
    };
    if ("openapi".equals(detected)) {
      if (root.has("swagger")) {
        throw new ImportException("OPENAPI_VERSION_UNSUPPORTED", "Swagger 2.0 is not supported; convert to OpenAPI 3");
      }
      if (!root.path("openapi").asText("").startsWith("3.")) {
        throw new ImportException("FORMAT_UNKNOWN", "not an OpenAPI 3 document");
      }
      OpenApiImporter.Converted c = OpenApiImporter.convert(root);
      return new ImportResult(toMap(c.definition()), "openapi", c.warnings());
    }
    if (!root.has("schemaVersion")) {
      throw new ImportException("FORMAT_UNKNOWN", "not a Mockrift definition: schemaVersion is missing");
    }
    ObjectNode copy = root.deepCopy();
    for (JsonNode ep : copy.path("endpoints")) {
      if (ep instanceof ObjectNode o) {
        o.remove("id");
      }
    }
    return new ImportResult(toMap(copy), "mockrift", new ArrayList<>());
  }

  private static String detect(JsonNode root) {
    if (root.has("swagger")) {
      throw new ImportException("OPENAPI_VERSION_UNSUPPORTED", "Swagger 2.0 is not supported; convert to OpenAPI 3");
    }
    if (root.path("openapi").isTextual() && root.get("openapi").asText().startsWith("3.")) {
      return "openapi";
    }
    if (root.has("schemaVersion")) {
      return "mockrift";
    }
    throw new ImportException("FORMAT_UNKNOWN", "not a Mockrift definition or OpenAPI 3 document");
  }

  private static Map<String, Object> toMap(JsonNode node) {
    return MAPPER.convertValue(node, new TypeReference<java.util.LinkedHashMap<String, Object>>() {});
  }
}
