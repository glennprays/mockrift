package dev.mockrift.mocks.importing;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import java.io.StringReader;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.events.Event;

/** Parses untrusted JSON or YAML text into a tree with size, depth and alias limits (ADR-0009). */
public final class DocumentParser {

  public static final int MAX_CHARS = 1_048_576;
  private static final int MAX_DEPTH = 64;

  private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
  private static final ObjectMapper JSON_OUT = new ObjectMapper().enable(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT);
  private static final ObjectMapper YAML_OUT = new ObjectMapper(YAMLFactory.builder()
      .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
      .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
      .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS).build());

  private DocumentParser() {}

  private static LoaderOptions options() {
    LoaderOptions opts = new LoaderOptions();
    opts.setAllowDuplicateKeys(false);
    opts.setCodePointLimit(MAX_CHARS);
    opts.setNestingDepthLimit(MAX_DEPTH);
    opts.setMaxAliasesForCollections(0);
    return opts;
  }

  public static JsonNode parse(String text) {
    if (text == null || text.isBlank()) {
      throw new ImportException("DOCUMENT_EMPTY", "The document is empty. Paste its contents, choose a file, or give a URL.");
    }
    if (text.length() > MAX_CHARS) {
      throw new ImportException("DOCUMENT_TOO_LARGE", "The document is larger than 1 MiB. Split it into smaller documents.");
    }
    JsonNode root;
    try {
      char first = text.stripLeading().charAt(0);
      if (first == '{' || first == '[') {
        root = JSON.readTree(text);
      } else {
        rejectAliases(text);
        LoaderOptions opts = options();
        root = new ObjectMapper(YAMLFactory.builder().loaderOptions(opts).build()).readTree(text);
      }
    } catch (ImportException e) {
      throw e;
    } catch (Exception e) {
      throw new ImportException("DOCUMENT_UNPARSEABLE", "This is not valid JSON or YAML, so there is nothing to read" + where(e) + ".");
    }
    if (root == null || !root.isObject()) {
      throw new ImportException("DOCUMENT_NOT_OBJECT", "This is not an OpenAPI 3 document or a Postman collection v2.1. A description starts with a JSON or YAML object.");
    }
    if (depth(root) > MAX_DEPTH) {
      throw new ImportException("DOCUMENT_TOO_DEEP", "The document is nested more than " + MAX_DEPTH + " levels deep. Flatten it or split it.");
    }
    return root;
  }

  /** " at line N" when the parser says where it stopped; never the parser's own wording, which quotes the input. */
  private static String where(Exception e) {
    var loc = e instanceof com.fasterxml.jackson.core.JsonProcessingException j ? j.getLocation() : null;
    return loc != null && loc.getLineNr() > 0 ? " at line " + loc.getLineNr() : "";
  }

  /** Jackson's tree reader does not expand aliases, so accepting them would import wrong data. */
  private static void rejectAliases(String text) {
    Yaml yaml = new Yaml(new SafeConstructor(options()), new org.yaml.snakeyaml.representer.Representer(new org.yaml.snakeyaml.DumperOptions()), new org.yaml.snakeyaml.DumperOptions(), options());
    for (Event ev : yaml.parse(new StringReader(text))) {
      if (ev instanceof AliasEvent) {
        throw new ImportException("YAML_ALIAS_NOT_SUPPORTED",
            "YAML anchors and aliases are not supported. Expand them first.");
      }
    }
  }

  private static int depth(JsonNode n) {
    int max = 0;
    for (JsonNode c : n) {
      max = Math.max(max, depth(c));
    }
    return n.isContainerNode() ? max + 1 : 0;
  }

  public static String toYaml(JsonNode node) {
    try {
      return YAML_OUT.writeValueAsString(node);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException("cannot serialize definition", e);
    }
  }

  public static String toJson(JsonNode node) {
    try {
      return JSON_OUT.writeValueAsString(node);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException("cannot serialize definition", e);
    }
  }
}
