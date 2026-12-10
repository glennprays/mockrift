package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.sandboxes.importing.ImportException;
import dev.mockrift.shared.api.ApiException;
import dev.mockrift.simulation.delivery.CallbackClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * Import in two steps. {@code analyze} reads a document (pasted text or a URL fetched through the webhook outbound
 * guard) and keeps the proposal for a short time under an id; {@code apply} saves the rows the person left switched on
 * as one revision of kind import. Replacing an existing item keeps its id and its history.
 */
@Service
public class MockImports {

  public static final int MAX_DOCUMENT = 5 * 1024 * 1024;
  private static final Duration KEEP = Duration.ofMinutes(30);
  private static final int MAX_KEPT = 50;

  public record Analyzed(String analysisId, ImportAnalyzer.Analysis analysis, String suggestedName) {}

  public record Applied(MockService.Summary mock, String signingSecret, int created, int replaced, int revision) {}

  private record Kept(ImportAnalyzer.Analysis analysis, Instant at) {}

  private final ImportAnalyzer analyzer;
  private final MockService mocks;
  private final MockSnapshots snapshots;
  private final CallbackClient client;
  private final Clock clock;
  private final Map<String, Kept> kept = new ConcurrentHashMap<>();

  public MockImports(ImportAnalyzer analyzer, MockService mocks, MockSnapshots snapshots, CallbackClient client, Clock clock) {
    this.analyzer = analyzer;
    this.mocks = mocks;
    this.snapshots = snapshots;
    this.client = client;
    this.clock = clock;
  }

  public Analyzed analyze(String text, String url, UUID mockId) {
    String document = text;
    if (document == null || document.isBlank()) {
      if (url == null || url.isBlank()) {
        throw ApiException.badRequest("VALIDATION", "Paste the document, drop a file, or give a URL.");
      }
      CallbackClient.Fetched f = client.fetch(url.trim(), MAX_DOCUMENT, 10_000);
      if (f.error() != null) {
        throw switch (f.error()) {
          case "HOST_NOT_ALLOWED" -> new ApiException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "HOST_NOT_ALLOWED",
              "That host is not in the list this server may call. Ask the operator to add it, or paste the document instead.");
          case "TOO_LARGE" -> new ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
              "The document is larger than 5 MiB.");
          default -> new ApiException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION",
              "The URL could not be read (" + f.error() + "). Paste the document instead.");
        };
      }
      document = f.body();
    }
    if (document.length() > MAX_DOCUMENT) {
      throw new ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "The document is larger than 5 MiB.");
    }
    CompiledMock target = null;
    if (mockId != null) {
      var head = snapshots.head(mockId).orElseThrow(() -> ApiException.notFound("No such mock."));
      target = snapshots.current(head);
    }
    ImportAnalyzer.Analysis a = analyzer.analyze(document, target);
    prune();
    String id = UUID.randomUUID().toString();
    kept.put(id, new Kept(a, Instant.now(clock)));
    return new Analyzed(id, a, a.title());
  }

  /**
   * include: row keys switched on. replace: the subset of those that exist in the target and should overwrite it;
   * existing rows that are included but not in replace are left as they are.
   */
  public Applied apply(String analysisId, String newMockName, UUID mockId, List<String> include, List<String> replace) {
    Kept k = kept.get(analysisId);
    if (k == null || k.at().plus(KEEP).isBefore(Instant.now(clock))) {
      throw new ApiException(org.springframework.http.HttpStatus.GONE, "ANALYSIS_EXPIRED", "This import expired. Read the document again.");
    }
    if ((newMockName == null || newMockName.isBlank()) == (mockId == null)) {
      throw ApiException.badRequest("VALIDATION", "Choose a new mock name or an existing mock.");
    }
    List<ImportAnalyzer.Row> rows = k.analysis().rows().stream().filter(r -> include.contains(r.key())).toList();
    if (rows.isEmpty()) {
      throw ApiException.badRequest("VALIDATION", "Switch on at least one item.");
    }
    MockService.Created created = null;
    UUID target = mockId;
    if (target == null) {
      created = mocks.create(newMockName, null);
      target = created.mock().id();
    }
    JsonNode current = mocks.view(target);
    Map<String, String> resourceIds = new LinkedHashMap<>();
    Map<String, String> existingResource = new LinkedHashMap<>();
    for (JsonNode r : current.path("resources")) {
      existingResource.put(r.path("name").asText().toLowerCase(java.util.Locale.ROOT), r.path("id").asText());
    }
    Map<String, String> existingEndpoint = new LinkedHashMap<>();
    for (JsonNode e : current.path("endpoints")) {
      existingEndpoint.put(CompiledMock.shapeKey(e.path("method").asText(), e.path("path").asText()), e.path("id").asText());
    }
    List<MockService.Planned> planned = new ArrayList<>();
    int createdCount = 0;
    int replacedCount = 0;
    for (ImportAnalyzer.Row r : rows) {
      if (!"resource".equals(r.kind())) {
        continue;
      }
      String existing = existingResource.get(r.label().toLowerCase(java.util.Locale.ROOT));
      if (existing != null && !replace.contains(r.key())) {
        resourceIds.put(r.key(), existing);
        continue;
      }
      String id = existing != null ? existing : UUID.randomUUID().toString();
      resourceIds.put(r.key(), id);
      planned.add(new MockService.Planned("resource", id, MockService.plain(r.item())));
      if (existing != null) {
        replacedCount++;
      } else {
        createdCount++;
      }
    }
    for (ImportAnalyzer.Row r : rows) {
      if (!"endpoint".equals(r.kind())) {
        continue;
      }
      String existing = existingEndpoint.get(CompiledMock.shapeKey(r.item().path("method").asText(), r.item().path("path").asText()));
      if (existing != null && !replace.contains(r.key())) {
        continue;
      }
      com.fasterxml.jackson.databind.node.ObjectNode item = r.item().deepCopy();
      JsonNode data = item.path("data");
      if (data.has("resourceRef")) {
        String ref = data.path("resourceRef").isTextual() ? "resource:" + data.path("resourceRef").asText() : null;
        com.fasterxml.jackson.databind.node.ObjectNode d = (com.fasterxml.jackson.databind.node.ObjectNode) item.get("data");
        d.remove("resourceRef");
        String resId = ref == null ? null : resourceIds.get(ref);
        if (resId == null && ref != null) {
          resId = existingResource.get(ref.substring("resource:".length()).toLowerCase(java.util.Locale.ROOT));
        }
        if (resId == null) {
          d.put("action", "none");
          d.putNull("resourceId");
        } else {
          d.put("resourceId", resId);
        }
      }
      String id = existing != null ? existing : UUID.randomUUID().toString();
      planned.add(new MockService.Planned("endpoint", id, MockService.plain(item)));
      if (existing != null) {
        replacedCount++;
      } else {
        createdCount++;
      }
    }
    if (planned.isEmpty()) {
      throw ApiException.badRequest("VALIDATION", "Everything switched on already exists. Switch on Replace to overwrite it.");
    }
    MockService.SaveResult saved;
    try {
      saved = mocks.savePlanned(target, planned, "import", true);
    } catch (RuntimeException e) {
      throw e;
    }
    kept.remove(analysisId);
    return new Applied(mocks.summary(target), created == null ? null : created.signingSecret(), createdCount, replacedCount, saved.revision());
  }

  private void prune() {
    Instant cut = Instant.now(clock).minus(KEEP);
    kept.entrySet().removeIf(e -> e.getValue().at().isBefore(cut));
    while (kept.size() >= MAX_KEPT) {
      kept.entrySet().stream().min(java.util.Map.Entry.comparingByValue(java.util.Comparator.comparing(Kept::at)))
          .ifPresent(e -> kept.remove(e.getKey()));
    }
  }
}
