package dev.mockrift.simulation.delivery;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers callbacks at least once (ADR-0008). Claim with a lease and commit;
 * send over HTTP with no transaction open; record the attempt and the job's
 * next state in a second transaction. The event id is the same on every
 * attempt, the attempt id is new each time. A lease is not an exactly-once
 * guarantee: a receiver that succeeded but whose acknowledgement was lost is
 * called again by design.
 */
@Service
public class DeliveryWorker {

  private static final Logger log = LoggerFactory.getLogger(DeliveryWorker.class);

  private final DeliveryRepository jobs;
  private final CallbackClient client;
  private final CallbackSigner signer;
  private final dev.mockrift.simulation.faults.FaultSwitchService faults;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final int batchSize;
  private final Duration lease;
  private final String workerId = "worker-" + UUID.randomUUID();

  public DeliveryWorker(DeliveryRepository jobs, CallbackClient client, CallbackSigner signer, TransactionTemplate tx,
      Clock clock, @Value("${mockrift.callbacks.worker.batch-size:10}") int batchSize,
      @Value("${mockrift.callbacks.worker.lease-ms:60000}") long leaseMs,
      dev.mockrift.simulation.faults.FaultSwitchService faults) {
    this.faults = faults;
    this.jobs = jobs;
    this.client = client;
    this.signer = signer;
    this.tx = tx;
    this.clock = clock;
    this.batchSize = batchSize;
    this.lease = Duration.ofMillis(leaseMs);
  }

  public String workerId() {
    return workerId;
  }

  /** Claims up to one batch and delivers it; returns how many jobs were claimed. */
  public int runOnce() {
    OffsetDateTime now = OffsetDateTime.now(clock);
    List<DueJob> claimed = tx.execute(status -> jobs.claim(workerId, now, now.plus(lease), batchSize));
    if (claimed == null || claimed.isEmpty()) {
      return 0;
    }
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<?>> running = claimed.stream().map(job -> executor.submit(() -> deliver(job))).collect(java.util.stream.Collectors.toList());
      for (Future<?> f : running) {
        try {
          f.get();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          break;
        } catch (ExecutionException e) {
          // The lease is left to expire so another worker recovers the job.
          log.error("delivery failed unexpectedly", e.getCause());
        }
      }
    }
    return claimed.size();
  }

  private void deliver(DueJob job) {
    String attemptId = "att_" + UUID.randomUUID();
    OffsetDateTime startedAt = OffsetDateTime.now(clock);
    long t0 = System.nanoTime();

    String timestamp = Long.toString(startedAt.toEpochSecond());
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("Content-Type", "application/json");
    headers.put("Mockrift-Event-Id", job.eventId());
    headers.put("Mockrift-Attempt-Id", attemptId);
    headers.put("Mockrift-Timestamp", timestamp);
    var signature = signer.sign(job.sandboxId(), timestamp, job.payload());
    SendResult result;
    // Runtime fault: the event is accepted and recorded but never put on the wire (webhook never sent).
    boolean suppressed = job.duplicatesSent() == 0 && job.attempts() == 1
        && faults.fireWebhookSide(job.sandboxId(), dev.mockrift.simulation.faults.FaultSwitch.Kind.SUPPRESS_DELIVERY,
            job.runId(), job.seed());
    if (suppressed) {
      result = new SendResult(SendResult.Kind.TERMINAL, null, "SUPPRESSED_BY_FAULT");
    } else if (signature.isEmpty()) {
      result = new SendResult(SendResult.Kind.RETRYABLE, null, "SIGNING_SECRET_MISSING");
    } else {
      headers.put("Mockrift-Signature", signature.get());
      result = client.send(job.url(), headers, job.payload(), job.timeoutMs());
    }
    long durationMs = (System.nanoTime() - t0) / 1_000_000;

    tx.executeWithoutResult(status -> {
      OffsetDateTime finishedAt = OffsetDateTime.now(clock);
      jobs.insertAttempt(job.id(), attemptId, startedAt, finishedAt, result.kind().name(), result.httpStatus(),
          durationMs);
      boolean success = result.kind() == SendResult.Kind.SUCCESS;
      // Duplicates come from the revision (webhooks[].duplicates) and from a runtime "duplicate webhook" switch.
      int duplicates = job.duplicates();
      if (success && job.duplicatesSent() == 0 && duplicates == 0
          && faults.fireWebhookSide(job.sandboxId(), dev.mockrift.simulation.faults.FaultSwitch.Kind.DUPLICATE,
              job.runId(), job.seed())) {
        duplicates = 1;
        jobs.raiseDuplicates(job.id(), duplicates);
      }
      if (job.duplicatesSent() > 0 || (success && duplicates > 0)) {
        // The logical event was delivered by the first success; later attempts are duplicates (ADR-0009).
        boolean sendAnother = success && job.duplicatesSent() < Math.max(duplicates, job.duplicates());
        boolean ok = sendAnother
            ? jobs.finishDuplicate(job.id(), workerId, finishedAt)
            : jobs.finish(job.id(), workerId, "DONE", null, success ? null : result.errorCode());
        if (!ok) {
          log.info("delivery result for job {} dropped: lease no longer held", job.id());
        }
        return;
      }
      boolean retry = result.kind() == SendResult.Kind.RETRYABLE && job.attempts() < job.maxAttempts();
      String next = result.kind() == SendResult.Kind.SUCCESS ? "DONE" : retry ? "PENDING" : "DEAD";
      OffsetDateTime dueAt = retry
          ? finishedAt.plus(Duration.ofMillis(backoffMillis(job.attempts(), job.initialDelayMs(), job.maxDelayMs(),
              new java.util.SplittableRandom(job.seed() ^ job.id().getMostSignificantBits() ^ job.attempts()).nextDouble())))
          : null;
      if (!jobs.finish(job.id(), workerId, next, dueAt, result.errorCode())) {
        log.info("delivery result for job {} dropped: lease no longer held", job.id());
      }
    });
  }

  /**
   * Exponential backoff with jitter: the nominal delay doubles per attempt up
   * to maxDelayMs, and jitter (0..1) picks a point in its upper half.
   */
  static long backoffMillis(int attempts, int initialDelayMs, int maxDelayMs, double jitter) {
    long nominal = Math.min((long) maxDelayMs, (long) initialDelayMs << Math.min(attempts - 1, 20));
    return nominal / 2 + (long) (jitter * (nominal - nominal / 2));
  }
}
