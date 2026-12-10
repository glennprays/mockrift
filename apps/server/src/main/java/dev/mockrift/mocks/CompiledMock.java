package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * An immutable, compiled view of one mock at one revision. Built from the revision snapshot (the database is the
 * source of truth) and shared across request threads; nothing in it is ever mutated after {@link #compile}.
 */
public final class CompiledMock {

  /** Thrown while compiling a snapshot that cannot be served. */
  public static final class CompileException extends RuntimeException {
    public CompileException(String message) {
      super(message);
    }
  }

  public record Endpoint(String id, String method, String path, String[] segments, JsonNode json) {
    public String label() {
      return method + " " + path;
    }
  }

  public record Match(Endpoint endpoint, Map<String, String> params) {}

  private final UUID id;
  private final String slug;
  private final String name;
  private final int revision;
  private final List<Endpoint> endpoints;
  private final Map<String, Endpoint> endpointsById;
  private final Map<String, JsonNode> resourcesById;
  private final Map<String, JsonNode> scenariosBySlug;
  private final Map<String, JsonNode> scenariosById;
  private final List<String> receivers;

  private CompiledMock(UUID id, String slug, String name, int revision,
      List<Endpoint> endpoints, Map<String, JsonNode> resources, Map<String, JsonNode> scenariosBySlug,
      Map<String, JsonNode> scenariosById, List<String> receivers) {
    this.id = id;
    this.slug = slug;
    this.name = name;
    this.revision = revision;
    this.endpoints = List.copyOf(endpoints);
    Map<String, Endpoint> byId = new HashMap<>();
    endpoints.forEach(e -> byId.put(e.id(), e));
    this.endpointsById = Map.copyOf(byId);
    this.resourcesById = Map.copyOf(resources);
    this.scenariosBySlug = Map.copyOf(scenariosBySlug);
    this.scenariosById = Map.copyOf(scenariosById);
    this.receivers = List.copyOf(receivers);
  }

  public UUID id() { return id; }
  public String slug() { return slug; }
  public String name() { return name; }
  public int revision() { return revision; }
  public List<Endpoint> endpoints() { return endpoints; }
  public Map<String, JsonNode> resources() { return resourcesById; }
  public Map<String, JsonNode> scenariosBySlug() { return scenariosBySlug; }
  public Map<String, JsonNode> scenariosById() { return scenariosById; }
  public List<String> receivers() { return receivers; }
  public Endpoint endpoint(String id) { return endpointsById.get(id); }

  /** Builds the compiled form of a snapshot; throws {@link CompileException} when two endpoints would be ambiguous. */
  public static CompiledMock compile(JsonNode snapshot, UUID mockId, int revision) {
    JsonNode settings = snapshot.path("mock");
    List<Endpoint> eps = new ArrayList<>();
    Map<String, String> shapes = new HashMap<>();
    for (JsonNode e : snapshot.path("endpoints")) {
      String method = e.path("method").asText();
      String path = e.path("path").asText();
      String[] segs = segments(path);
      String shape = method + " " + shape(segs);
      String clash = shapes.put(shape, e.path("id").asText());
      if (clash != null) {
        throw new CompileException("Another endpoint already handles " + method + " " + path);
      }
      eps.add(new Endpoint(e.path("id").asText(), method, path, segs, e));
    }
    eps.sort(Comparator.comparing((Endpoint e) -> e.segments().length).thenComparing(CompiledMock::bySpecificity));
    Map<String, JsonNode> resources = new LinkedHashMap<>();
    snapshot.path("resources").forEach(r -> resources.put(r.path("id").asText(), r));
    Map<String, JsonNode> bySlug = new LinkedHashMap<>();
    Map<String, JsonNode> byId = new LinkedHashMap<>();
    for (JsonNode s : snapshot.path("scenarios")) {
      if (bySlug.put(s.path("slug").asText(), s) != null) {
        throw new CompileException("Two scenarios share the header value " + s.path("slug").asText());
      }
      byId.put(s.path("id").asText(), s);
    }
    List<String> receivers = new ArrayList<>();
    settings.path("receivers").forEach(r -> receivers.add(r.asText()));
    return new CompiledMock(mockId, settings.path("slug").asText(), settings.path("name").asText(), revision,
        eps, resources, bySlug, byId, receivers);
  }

  /** Literal segments before parameters at the first position where two templates differ. */
  private static int bySpecificity(Endpoint a, Endpoint b) {
    for (int i = 0; i < Math.min(a.segments().length, b.segments().length); i++) {
      boolean pa = isParam(a.segments()[i]);
      boolean pb = isParam(b.segments()[i]);
      if (pa != pb) {
        return pa ? 1 : -1;
      }
    }
    return 0;
  }

  public static String[] segments(String path) {
    String p = path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    if (p.equals("/")) {
      return new String[0];
    }
    return p.substring(1).split("/", -1);
  }

  private static boolean isParam(String seg) {
    return seg.startsWith("{") && seg.endsWith("}");
  }

  private static String shape(String[] segs) {
    StringBuilder sb = new StringBuilder();
    for (String s : segs) {
      sb.append('/').append(isParam(s) ? "{}" : s);
    }
    return sb.toString();
  }

  /** Most specific endpoint by method and path; path parameters are percent-decoded. */
  public Optional<Match> match(String method, String path) {
    String[] given = segments(path);
    for (Endpoint e : endpoints) {
      if (!e.method().equalsIgnoreCase(method) || e.segments().length != given.length) {
        continue;
      }
      Map<String, String> params = new LinkedHashMap<>();
      boolean ok = true;
      for (int i = 0; i < given.length && ok; i++) {
        String tpl = e.segments()[i];
        if (isParam(tpl)) {
          params.put(tpl.substring(1, tpl.length() - 1), decode(given[i]));
        } else {
          ok = tpl.equals(decode(given[i]));
        }
      }
      if (ok) {
        return Optional.of(new Match(e, params));
      }
    }
    return Optional.empty();
  }

  private static String decode(String s) {
    try {
      return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      return s;
    }
  }

  /** The same-method endpoint with the smallest path edit distance, and a plain reason why it did not match. */
  public Optional<Nearest> nearest(String method, String path) {
    Endpoint best = null;
    int bestDistance = Integer.MAX_VALUE;
    for (Endpoint e : endpoints) {
      if (!e.method().equalsIgnoreCase(method)) {
        continue;
      }
      int d = distance(shape(e.segments()), path);
      if (d < bestDistance) {
        bestDistance = d;
        best = e;
      }
    }
    if (best == null) {
      return Optional.empty();
    }
    int given = segments(path).length;
    int tpl = best.segments().length;
    String reason = given > tpl ? "path has an extra segment" : given < tpl ? "path is missing a segment"
        : "a segment differs";
    return Optional.of(new Nearest(best, reason));
  }

  public record Nearest(Endpoint endpoint, String reason) {}

  private static int distance(String a, String b) {
    int[] prev = new int[b.length() + 1];
    int[] cur = new int[b.length() + 1];
    for (int j = 0; j <= b.length(); j++) {
      prev[j] = j;
    }
    for (int i = 1; i <= a.length(); i++) {
      cur[0] = i;
      for (int j = 1; j <= b.length(); j++) {
        int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
        cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
      }
      int[] t = prev;
      prev = cur;
      cur = t;
    }
    return prev[b.length()];
  }

  /** A copy with one endpoint replaced (same id) or added; used by Send to try an unsaved tab. */
  public CompiledMock withEndpoint(JsonNode endpoint) {
    List<Endpoint> next = new ArrayList<>();
    String id = endpoint.path("id").asText();
    Map<String, String> shapes = new HashMap<>();
    for (Endpoint e : endpoints) {
      if (!e.id().equals(id)) {
        next.add(e);
      }
    }
    String method = endpoint.path("method").asText();
    String path = endpoint.path("path").asText();
    for (Endpoint e : next) {
      if (shapeKey(e.method(), e.path()).equals(shapeKey(method, path))) {
        throw new CompileException("Another endpoint already handles " + method + " " + path);
      }
    }
    next.add(new Endpoint(id, method, path, segments(path), endpoint));
    next.sort(Comparator.comparing((Endpoint e) -> e.segments().length).thenComparing(CompiledMock::bySpecificity));
    return new CompiledMock(this.id, slug, name, revision, next, resourcesById, scenariosBySlug, scenariosById, receivers);
  }

  /** A mock with nothing in it, for trying an endpoint that is not in a mock yet. */
  public static CompiledMock empty() {
    com.fasterxml.jackson.databind.node.ObjectNode snap = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    var m = snap.putObject("mock");
    m.put("slug", "preview");
    m.put("name", "Preview");
    m.putArray("receivers");
    snap.putArray("endpoints");
    snap.putArray("resources");
    snap.putArray("scenarios");
    return compile(snap, UUID.randomUUID(), 0);
  }

  /** Public so the service can detect a clash between a saved endpoint and the rest before compiling. */
  public static String shapeKey(String method, String path) {
    return method + " " + shape(segments(path));
  }
}
