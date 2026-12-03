package dev.mockrift.sandboxes.importing;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class OpenApiImporterTests {

  private static JsonNode gen(String doc, String schema, List<String> warnings) {
    JsonNode d = DocumentParser.parse(doc);
    return OpenApiImporter.generate(d, d.at(schema), 0, new LinkedHashSet<>(), "w", warnings);
  }

  @Test
  void enumFormatsAndPrimitives() {
    List<String> w = new ArrayList<>();
    JsonNode n = gen("""
        {"s":{"type":"object","properties":{
          "a":{"type":"string","enum":["X","Y"]},"b":{"type":"string","format":"date-time"},
          "c":{"type":"string","format":"uuid"},"d":{"type":"integer"},"e":{"type":"boolean"},
          "f":{"type":"array","items":{"type":"string"}}}}}""", "/s", w);
    assertThat(n.toString()).isEqualTo(
        "{\"a\":\"X\",\"b\":\"2026-01-01T00:00:00Z\",\"c\":\"00000000-0000-0000-0000-000000000000\",\"d\":0,\"e\":false,\"f\":[\"string\"]}");
    assertThat(w).isEmpty();
  }

  @Test
  void depthIsLimitedToFive() {
    List<String> w = new ArrayList<>();
    String nest = "{\"type\":\"object\",\"properties\":{\"n\":%s}}";
    String s = "{\"type\":\"string\"}";
    for (int i = 0; i < 8; i++) {
      s = nest.formatted(s);
    }
    JsonNode n = gen("{\"s\":" + s + "}", "/s", w);
    int depth = 0;
    for (JsonNode c = n; c.has("n"); c = c.get("n")) {
      depth++;
    }
    assertThat(depth).isEqualTo(5);
  }

  @Test
  void cyclicRefStopsWithWarning() {
    List<String> w = new ArrayList<>();
    JsonNode n = gen("""
        {"components":{"schemas":{"A":{"type":"object","properties":{"self":{"$ref":"#/components/schemas/A"}}}}},
         "s":{"$ref":"#/components/schemas/A"}}""", "/s", w);
    assertThat(n.get("self").isNull()).isTrue();
    assertThat(w).anyMatch(x -> x.contains("cyclic"));
  }
}
