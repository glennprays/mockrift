package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.shared.api.ApiException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Compiled snapshots by mock, capped. The database is the source of truth: each lookup reads the committed
 * current revision (one indexed query) and, when the cached snapshot is another revision, loads and compiles
 * exactly that committed revision under a per-mock lock before serving. A revision that cannot be loaded or
 * compiled is refused with 503; a stale definition is never served. A post-commit {@link #install} is an
 * optimization that saves the next request the load.
 */
@Component
public class MockSnapshots {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** A mock's identity as stored; access settings are read per request so they change without a new revision. */
  public record Head(UUID id, String slug, int currentRevision, boolean requireAccessKey, String accessKeyHash) {}

  private final JdbcTemplate jdbc;
  private final int capacity;
  private final Map<UUID, CompiledMock> cache;
  private final Map<UUID, ReentrantLock> locks = new ConcurrentHashMap<>();

  public MockSnapshots(JdbcTemplate jdbc, @Value("${mockrift.simulation.snapshot-cache-size:256}") int capacity) {
    this.jdbc = jdbc;
    this.capacity = Math.max(1, capacity);
    this.cache = java.util.Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
      @Override
      protected boolean removeEldestEntry(Map.Entry<UUID, CompiledMock> eldest) {
        return size() > MockSnapshots.this.capacity;
      }
    });
  }

  public java.util.Optional<Head> head(String slug) {
    return jdbc.query("SELECT id, slug, current_revision, require_access_key, access_key_hash FROM mocks WHERE slug = ?",
        (rs, i) -> new Head(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getBoolean(4),
            rs.getString(5)), slug).stream().findFirst();
  }

  public java.util.Optional<Head> head(UUID id) {
    return jdbc.query("SELECT id, slug, current_revision, require_access_key, access_key_hash FROM mocks WHERE id = ?",
        (rs, i) -> new Head(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getBoolean(4),
            rs.getString(5)), id).stream().findFirst();
  }

  /** The compiled snapshot of the mock's committed current revision. */
  public CompiledMock current(Head head) {
    CompiledMock cached = cache.get(head.id());
    if (cached != null && cached.revision() == head.currentRevision()) {
      return cached;
    }
    ReentrantLock lock = locks.computeIfAbsent(head.id(), k -> new ReentrantLock());
    lock.lock();
    try {
      cached = cache.get(head.id());
      if (cached != null && cached.revision() == head.currentRevision()) {
        return cached;
      }
      CompiledMock loaded = load(head.id(), head.currentRevision());
      CompiledMock existing = cache.get(head.id());
      if (existing == null || existing.revision() <= loaded.revision()) {
        cache.put(head.id(), loaded);
      }
      return loaded;
    } finally {
      lock.unlock();
    }
  }

  /** The compiled snapshot of a specific committed revision (history views, restore diff); not cached. */
  public CompiledMock load(UUID mockId, int revision) {
    String json = jdbc.query("SELECT snapshot::text FROM mock_revisions WHERE mock_id = ? AND number = ?",
        (rs, i) -> rs.getString(1), mockId, revision).stream().findFirst()
        .orElseThrow(() -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REVISION_UNAVAILABLE",
            "The live revision of this mock is not available right now."));
    try {
      JsonNode snapshot = MAPPER.readTree(json);
      return CompiledMock.compile(snapshot, mockId, revision);
    } catch (java.io.IOException | CompiledMock.CompileException e) {
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REVISION_UNAVAILABLE",
          "The live revision of this mock cannot be loaded.");
    }
  }

  /** Optimization after a commit: never replaces a newer revision. */
  public void install(CompiledMock compiled) {
    ReentrantLock lock = locks.computeIfAbsent(compiled.id(), k -> new ReentrantLock());
    lock.lock();
    try {
      CompiledMock existing = cache.get(compiled.id());
      if (existing == null || existing.revision() < compiled.revision()) {
        cache.put(compiled.id(), compiled);
      }
    } finally {
      lock.unlock();
    }
  }

  public void evict(UUID mockId) {
    cache.remove(mockId);
  }

  /** For tests and diagnostics. */
  public int size() {
    return cache.size();
  }
}
