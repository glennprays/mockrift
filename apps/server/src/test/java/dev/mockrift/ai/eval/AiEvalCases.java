package dev.mockrift.ai.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Loads the case files and evaluates semantic assertions; failures are returned, not thrown. */
public final class AiEvalCases {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private AiEvalCases() {}

  public static List<AiEvalCase> load() {
    try {
      var url = AiEvalCases.class.getResource("/ai-eval/cases");
      if (url == null) {
        throw new IllegalStateException("missing test resource /ai-eval/cases");
      }
      try (Stream<Path> files = Files.list(Path.of(url.toURI()))) {
        List<Path> sorted = files.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        List<AiEvalCase> cases = new ArrayList<>();
        for (Path p : sorted) {
          cases.add(MAPPER.readValue(p.toFile(), AiEvalCase.class));
        }
        return cases;
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Checks a definition (the proposal's {@code definition} object) against {@code assert}. */
  public static List<String> check(JsonNode definition, AiEvalCase c) {
    List<String> failures = new ArrayList<>();
    AiEvalCase.Assertions a = c.assertions();
    if (a == null) {
      return failures;
    }
    if (a.endpoints() != null) {
      List<String> actual = new ArrayList<>();
      for (JsonNode e : definition.path("endpoints")) {
        actual.add(e.path("method").asText() + " " + normalizePath(e.path("path").asText()));
      }
      for (String expected : a.endpoints()) {
        if (!actual.contains(normalizePath(expected))) {
          failures.add("missing endpoint " + expected + " (got " + actual + ")");
        }
      }
    }
    if (a.entities() != null) {
      for (String type : a.entities()) {
        if (entity(definition, type) == null) {
          failures.add("missing entity " + type);
        }
      }
    }
    if (a.states() != null) {
      a.states().forEach((type, expected) -> {
        JsonNode entity = entity(definition, type);
        if (entity == null) {
          failures.add("missing entity " + type + " for states");
          return;
        }
        List<String> actual = new ArrayList<>();
        entity.path("states").forEach(s -> actual.add(s.asText()));
        for (String s : expected) {
          if (!actual.contains(s)) {
            failures.add("entity " + type + " lacks state " + s);
          }
        }
      });
    }
    if (a.webhooks() != null) {
      List<String> actual = new ArrayList<>();
      definition.path("webhooks").forEach(w -> actual.add(w.path("name").asText()));
      for (String name : a.webhooks()) {
        if (!actual.contains(name)) {
          failures.add("missing webhook " + name);
        }
      }
    }
    if (a.absentFields() != null) {
      for (String field : a.absentFields()) {
        if (definition.has(field)) {
          failures.add("forbidden field present: " + field);
        }
      }
    }
    return failures;
  }

  /** Checks a chat answer: non-blank, every expected substring present, no forbidden substring. */
  public static List<String> checkAnswer(String answer, AiEvalCase c) {
    List<String> failures = new ArrayList<>();
    if (answer == null || answer.isBlank()) {
      failures.add("blank answer");
      return failures;
    }
    String lower = answer.toLowerCase(Locale.ROOT);
    if (c.expectAnswer() != null) {
      for (String s : c.expectAnswer()) {
        if (!lower.contains(s.toLowerCase(Locale.ROOT))) {
          failures.add("answer lacks '" + s + "'");
        }
      }
    }
    if (c.forbidAnswer() != null) {
      for (String s : c.forbidAnswer()) {
        if (lower.contains(s.toLowerCase(Locale.ROOT))) {
          failures.add("answer contains forbidden '" + s + "'");
        }
      }
    }
    return failures;
  }

  /** Path parameter names do not change behavior: {userId} and {id} are the same endpoint. */
  private static String normalizePath(String endpoint) {
    return endpoint.replaceAll("\\{[^}/]+}", "{}");
  }

  private static JsonNode entity(JsonNode definition, String type) {
    for (JsonNode e : definition.path("entities")) {
      if (type.equals(e.path("type").asText())) {
        return e;
      }
    }
    return null;
  }
}
