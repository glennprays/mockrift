package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.simulation.delivery.CallbackClient;
import dev.mockrift.simulation.delivery.CallbackSigner;
import dev.mockrift.simulation.delivery.SendResult;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * At-least-once webhook delivery for v2 events (ADR-0008 semantics on the v2 tables). Queue: an event becomes one job
 * per target, the record's callback URL when it has one, otherwise every receiver of the mock. Deliver: lease with
 * FOR UPDATE SKIP LOCKED and commit, send with no transaction open, record the attempt and the next state in a
 * second transaction guarded by lease ownership. The event id is the same on every attempt; each attempt has its
 * own id; the signature covers timestamp + "." + body with the mock's secret. The host policy is checked again at
 * dial time (CallbackClient), after DNS resolution, and redirects are never followed.
 */
@Service
public class Deliveries {

  private static final Logger log = LoggerFactory.getLogger(Deliveries.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();

  public record Job(UUID id, UUID mockId, String url, int attempts, int maxAttempts, int initialDelayMs, int maxDelayMs, int timeoutMs,
      String eventId, String payload, int duplicates, int duplicatesSent) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final CallbackClient client;
  private final MockService mocks;
  private final Receivers receivers;
  private final int batch;
  private final Duration lease;
  private final String workerId = "mock-worker-" + UUID.randomUUID();

  public Deliveries(JdbcTemplate jdbc, TransactionTemplate tx, Clock clock, CallbackClient client, MockService mocks, Receivers receivers,
      @Value("${mockrift.callbacks.worker.batch-size:10}") int batch, @Value("${mockrift.callbacks.worker.lease-ms:60000}") long leaseMs) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.clock = clock;
    this.client = client;
    this.mocks = mocks;
    this.receivers = receivers;
    this.batch = batch;
    this.lease = Duration.ofMillis(leaseMs);
  }

  /** Turns events nobody has queued yet into jobs: callback URL of the record, else the mock's receivers. */
  public int queuePending() {
    return tx.execute(status -> {
      List<Object[]> events = jdbc.query("SELECT e.id, e.mock_id, e.callback_url, e.duplicates, e.dropped, m.receivers::text FROM mock_events e "
              + "JOIN mocks m ON m.id = e.mock_id WHERE NOT e.queued ORDER BY e.occurred_at FOR UPDATE OF e SKIP LOCKED LIMIT 100",
          (rs, i) -> new Object[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getBoolean(5), rs.getString(6)});
      OffsetDateTime now = OffsetDateTime.now(clock);
      for (Object[] e : events) {
        List<String> targets = new ArrayList<>();
        if (e[2] != null) {
          targets.add((String) e[2]);
        } else {
          try {
            MAPPER.readTree((String) e[5]).forEach(r -> targets.add(r.asText()));
          } catch (java.io.IOException ex) {
            log.warn("unreadable receivers of mock {}", e[1]);
          }
        }
        for (String url : targets) {
          // A dropped event is recorded and shown, but never put on the wire.
          boolean dropped = (Boolean) e[4];
          jdbc.update("INSERT INTO mock_delivery_jobs (id, event_row_id, mock_id, url, status, due_at, duplicates, last_error_code) "
                  + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING", UUID.randomUUID(), e[0], e[1], url,
              dropped ? "DEAD" : "PENDING", now, e[3], dropped ? "SUPPRESSED" : null);
        }
        jdbc.update("UPDATE mock_events SET queued = true WHERE id = ?", e[0]);
      }
      return events.size();
    });
  }

  /** Claims up to one batch and delivers it; returns how many jobs were claimed. */
  public int runOnce() {
    queuePending();
    OffsetDateTime now = OffsetDateTime.now(clock);
    List<Job> claimed = tx.execute(status -> claim(now));
    if (claimed == null || claimed.isEmpty()) {
      return 0;
    }
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<?>> running = new ArrayList<>();
      for (Job job : claimed) {
        running.add(executor.submit(() -> deliver(job)));
      }
      for (Future<?> f : running) {
        try {
          f.get();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          break;
        } catch (ExecutionException e) {
          log.error("delivery failed unexpectedly", e.getCause());
        }
      }
    }
    return claimed.size();
  }

  private List<Job> claim(OffsetDateTime now) {
    jdbc.update("UPDATE mock_delivery_jobs SET status = 'DEAD', last_error_code = 'LEASE_EXPIRED', lease_owner = NULL, lease_until = NULL "
        + "WHERE status = 'LEASED' AND lease_until < ? AND attempts >= max_attempts AND duplicates_sent = 0", now);
    return jdbc.query("WITH chosen AS (SELECT id FROM mock_delivery_jobs WHERE (status = 'PENDING' AND due_at <= ?) OR (status = 'LEASED' AND lease_until < ?) "
            + "ORDER BY due_at, id FOR UPDATE SKIP LOCKED LIMIT ?) "
            + "UPDATE mock_delivery_jobs d SET status = 'LEASED', lease_owner = ?, lease_until = ?, attempts = d.attempts + 1 "
            + "FROM chosen, mock_events e WHERE d.id = chosen.id AND e.id = d.event_row_id "
            + "RETURNING d.id, d.mock_id, d.url, d.attempts, d.max_attempts, d.initial_delay_ms, d.max_delay_ms, d.timeout_ms, e.event_id, e.payload::text, d.duplicates, d.duplicates_sent",
        (rs, i) -> new Job(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getInt(6),
            rs.getInt(7), rs.getInt(8), rs.getString(9), rs.getString(10), rs.getInt(11), rs.getInt(12)),
        now, now, batch, workerId, now.plus(lease));
  }

  private void deliver(Job job) {
    String attemptId = "att_" + UUID.randomUUID();
    OffsetDateTime startedAt = OffsetDateTime.now(clock);
    long t0 = System.nanoTime();
    String timestamp = Long.toString(startedAt.toEpochSecond());
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("Content-Type", "application/json");
    headers.put("Mockrift-Event-Id", job.eventId());
    headers.put("Mockrift-Attempt-Id", attemptId);
    headers.put("Mockrift-Timestamp", timestamp);
    Optional<String> secret = mocks.signingSecret(job.mockId());
    String signature = null;
    SendResult result;
    // The host policy is checked again here, at dial time, even if it was fine when the receiver was saved.
    String blocked = receivers.problem(job.url());
    if (blocked != null) {
      result = new SendResult(SendResult.Kind.BLOCKED, null, "BLOCKED");
    } else if (secret.isEmpty()) {
      result = new SendResult(SendResult.Kind.RETRYABLE, null, "SIGNING_SECRET_MISSING");
    } else {
      signature = CallbackSigner.compute(secret.get(), timestamp, job.payload());
      headers.put("Mockrift-Signature", signature);
      result = client.send(job.url(), headers, job.payload(), job.timeoutMs());
    }
    long durationMs = (System.nanoTime() - t0) / 1_000_000;
    final String sig = signature;
    tx.executeWithoutResult(status -> {
      OffsetDateTime finishedAt = OffsetDateTime.now(clock);
      jdbc.update("INSERT INTO mock_delivery_attempts (id, job_id, attempt_id, started_at, outcome, response_code, duration_ms, timestamp_hdr, signature) "
              + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), job.id(), attemptId, startedAt, result.kind().name(), result.httpStatus(), durationMs,
          timestamp, sig);
      boolean success = result.kind() == SendResult.Kind.SUCCESS;
      if (job.duplicatesSent() > 0 || (success && job.duplicates() > 0)) {
        // The logical event was delivered by the first success; later sends are duplicates by design.
        boolean sendAnother = success && job.duplicatesSent() < job.duplicates();
        boolean ok = sendAnother
            ? jdbc.update("UPDATE mock_delivery_jobs SET status = 'PENDING', due_at = ?, duplicates_sent = duplicates_sent + 1, lease_owner = NULL, lease_until = NULL, last_error_code = NULL "
                + "WHERE id = ? AND lease_owner = ? AND status = 'LEASED'", finishedAt, job.id(), workerId) == 1
            : finish(job, "DONE", null, success ? null : result.errorCode());
        if (!ok) {
          log.info("delivery result for job {} dropped: lease no longer held", job.id());
        }
        return;
      }
      boolean retry = result.kind() == SendResult.Kind.RETRYABLE && job.attempts() < job.maxAttempts();
      String next = success ? "DONE" : retry ? "PENDING" : "DEAD";
      OffsetDateTime dueAt = retry ? finishedAt.plus(Duration.ofMillis(backoff(job))) : null;
      if (!finish(job, next, dueAt, result.errorCode())) {
        log.info("delivery result for job {} dropped: lease no longer held", job.id());
      }
    });
  }

  private boolean finish(Job job, String status, OffsetDateTime dueAt, String error) {
    return jdbc.update("UPDATE mock_delivery_jobs SET status = ?, due_at = COALESCE(?, due_at), lease_owner = NULL, lease_until = NULL, last_error_code = ? "
        + "WHERE id = ? AND lease_owner = ? AND status = 'LEASED'", status, dueAt, error, job.id(), workerId) == 1;
  }

  /** Exponential backoff with deterministic jitter in the upper half of the nominal delay. */
  static long backoff(Job job) {
    long nominal = Math.min((long) job.maxDelayMs(), (long) job.initialDelayMs() << Math.min(job.attempts() - 1, 20));
    double jitter = new java.util.SplittableRandom(job.id().getMostSignificantBits() ^ job.attempts()).nextDouble();
    return nominal / 2 + (long) (jitter * (nominal - nominal / 2));
  }

  // ---- reads ---------------------------------------------------------------------------------------------------

  public record DeliveryView(String eventId, String eventType, String session, String recordId, String url, String host, String status,
      int attempts, int maxAttempts, String lastError, String occurredAt, boolean hostAllowed, Integer lastCode) {}

  public List<DeliveryView> recent(UUID mockId, int limit) {
    return jdbc.query("SELECT e.event_id, e.event_type, e.session_key, e.record_id, j.url, j.status, j.attempts, j.max_attempts, j.last_error_code, e.occurred_at, "
            + "(SELECT a.response_code FROM mock_delivery_attempts a WHERE a.job_id = j.id ORDER BY a.started_at DESC LIMIT 1) "
            + "FROM mock_delivery_jobs j JOIN mock_events e ON e.id = j.event_row_id WHERE j.mock_id = ? ORDER BY e.occurred_at DESC, j.id LIMIT ?",
        (rs, i) -> {
          String url = rs.getString(5);
          String host;
          try {
            host = java.net.URI.create(url).getHost();
          } catch (IllegalArgumentException ex) {
            host = null;
          }
          int code = rs.getInt(11);
          return new DeliveryView(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), url, host, rs.getString(6), rs.getInt(7), rs.getInt(8),
              rs.getString(9), rs.getObject(10, OffsetDateTime.class).toString(), receivers.problem(url) == null, rs.wasNull() ? null : code);
        }, mockId, limit);
  }

  public record AttemptView(String attemptId, String startedAt, String outcome, Integer responseCode, Long durationMs, String timestamp, String signature) {}

  /** Every attempt of one event with the headers that were sent (the signature is a hash, never the secret). */
  public List<AttemptView> attempts(UUID mockId, String eventId) {
    return jdbc.query("SELECT a.attempt_id, a.started_at, a.outcome, a.response_code, a.duration_ms, a.timestamp_hdr, a.signature "
            + "FROM mock_delivery_attempts a JOIN mock_delivery_jobs j ON j.id = a.job_id JOIN mock_events e ON e.id = j.event_row_id "
            + "WHERE e.event_id = ? AND j.mock_id = ? ORDER BY a.started_at, a.id",
        (rs, i) -> {
          int code = rs.getInt(4);
          Integer rc = rs.wasNull() ? null : code;
          long ms = rs.getLong(5);
          Long d = rs.wasNull() ? null : ms;
          return new AttemptView(rs.getString(1), rs.getObject(2, OffsetDateTime.class).toString(), rs.getString(3), rc, d, rs.getString(6), rs.getString(7));
        }, eventId, mockId);
  }

  /** The signed request body of an event, for the detail view. */
  public Optional<JsonNode> payload(UUID mockId, String eventId) {
    return jdbc.query("SELECT payload::text FROM mock_events WHERE event_id = ? AND mock_id = ?", (rs, i) -> rs.getString(1), eventId, mockId)
        .stream().findFirst().map(s -> {
          try {
            return MAPPER.readTree(s);
          } catch (java.io.IOException e) {
            return null;
          }
        });
  }

  /** Waits (long-poll) for a delivery of this event type to succeed; used by the CI API. */
  public List<DeliveryView> waitFor(UUID mockId, String session, String eventType, Duration timeout) throws InterruptedException {
    long end = System.nanoTime() + timeout.toNanos();
    while (true) {
      List<DeliveryView> hits = recent(mockId, 200).stream()
          .filter(d -> d.eventType().equals(eventType) && (session == null || d.session().equals(session)) && "DONE".equals(d.status())).toList();
      if (!hits.isEmpty() || System.nanoTime() >= end) {
        return hits;
      }
      Thread.sleep(150);
    }
  }
}
