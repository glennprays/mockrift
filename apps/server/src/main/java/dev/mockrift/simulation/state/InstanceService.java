package dev.mockrift.simulation.state;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates and reads entity instances for the mock listener. A create commits
 * the instance in its initial state together with its whole transition chain;
 * only the background worker changes state afterwards, so a read never
 * transitions by itself.
 */
@Service
public class InstanceService {

  public sealed interface CreateResult permits Created, Replay, InProgress, KeyReused, RunEnded, LimitReached {}

  /** recordId is the idempotency record to complete with the response; null when no key was sent. */
  public record Created(SimulationInstance instance, UUID recordId) implements CreateResult {}

  /** The first response for this key, stored by an earlier request. */
  public record Replay(int status, String headersJson, byte[] body) implements CreateResult {}

  public record InProgress() implements CreateResult {}

  public record KeyReused() implements CreateResult {}

  /** keyHash and requestHash are lowercase sha256 hex (ADR-0007). */
  public record IdempotencyRequest(String keyHash, String requestHash) {}

  public record RunEnded() implements CreateResult {}

  public record LimitReached() implements CreateResult {}

  private final SimulationRunRepository runs;
  private final SimulationInstanceRepository instances;
  private final ScheduledTransitionRepository transitions;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final int maxInstances;
  private final IdempotencyRepository idempotency;
  private final Duration ttl;

  public InstanceService(SimulationRunRepository runs, SimulationInstanceRepository instances,
      ScheduledTransitionRepository transitions, TransactionTemplate tx, Clock clock,
      @Value("${mockrift.simulation.max-instances-per-run:10000}") int maxInstances,
      IdempotencyRepository idempotency,
      @Value("${mockrift.simulation.idempotency.ttl:24h}") Duration ttl) {
    this.runs = runs;
    this.instances = instances;
    this.transitions = transitions;
    this.tx = tx;
    this.clock = clock;
    this.maxInstances = maxInstances;
    this.idempotency = idempotency;
    this.ttl = ttl;
  }

  /**
   * Starts one instance in initialState with a freshly generated key. Due
   * times are fixed here, each relative to the previous step's due time, so
   * a late worker never pushes later steps back.
   *
   * With an Idempotency-Key the record is claimed first, in the same
   * transaction: a concurrent duplicate blocks on the unique index until this
   * transaction commits, then sees the committed record (ADR-0007).
   */
  public CreateResult create(UUID runId, String entityType, String initialState, List<TransitionStep> chain,
      IdempotencyRequest key) {
    return tx.execute(status -> {
      OffsetDateTime now = OffsetDateTime.now(clock);
      UUID instanceId = UUID.randomUUID();
      UUID recordId = null;
      if (key != null) {
        UUID candidate = UUID.randomUUID();
        IdempotencyRecord existing = idempotency.claim(
            candidate, runId, key.keyHash(), key.requestHash(), instanceId, now, now.plus(ttl));
        recordId = existing.id();
        if (!recordId.equals(candidate)) {
          if (!existing.expiresAt().isAfter(now)) {
            idempotency.takeOver(recordId, key.requestHash(), instanceId, now, now.plus(ttl));
          } else if (!existing.requestHash().equals(key.requestHash())) {
            return new KeyReused();
          } else if (existing.responseStatus() == null) {
            return new InProgress();
          } else {
            return new Replay(existing.responseStatus(), existing.responseHeaders(), existing.responseBody());
          }
        }
      }
      if (!runs.reserveInstance(runId, maxInstances)) {
        if (key != null) {
          // Returned, not thrown: without this the claimed record would commit without its instance.
          status.setRollbackOnly();
        }
        return runs.isActive(runId) ? new LimitReached() : new RunEnded();
      }
      SimulationInstance instance = new SimulationInstance(
          instanceId, runId, entityType, UUID.randomUUID().toString(), initialState, 0, now, now);
      instances.insert(instance);
      OffsetDateTime due = now;
      for (int seq = 0; seq < chain.size(); seq++) {
        TransitionStep step = chain.get(seq);
        due = due.plus(Duration.ofMillis(step.afterMs()));
        transitions.insert(UUID.randomUUID(), instance.id(), seq, step.from(), step.to(), due,
            seq == 0 ? "PENDING" : "WAITING", step.emit());
      }
      return new Created(instance, recordId);
    });
  }

  /** Stores the first response for a keyed create; a no-op when one is already stored. */
  public void storeResponse(UUID recordId, int status, String headersJson, byte[] body) {
    idempotency.storeResponse(recordId, status, headersJson, body, OffsetDateTime.now(clock));
  }

  public Optional<SimulationInstance> find(UUID runId, String entityType, String entityKey) {
    return instances.find(runId, entityType, entityKey);
  }
}
