package dev.mockrift.simulation.state;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.simulation.delivery.OutboxRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Commits due state transitions. One short transaction per batch: claim due
 * PENDING rows with FOR UPDATE SKIP LOCKED (two workers never take the same
 * row), compare-and-set each instance's state, then promote the next step of
 * its chain. A transition whose expected state no longer holds is SKIPPED and
 * the rest of that chain is cancelled. Ending a run cancels its PENDING and
 * WAITING rows in the same transaction, so no ACTIVE-run check is needed here.
 *
 * A transition that emits a callback also inserts its webhook event and
 * delivery job in that transaction (ADR-0008): the state change and the
 * obligation to tell the receiver commit together or not at all.
 */
@Service
public class TransitionWorker {

  private final ScheduledTransitionRepository transitions;
  private final SimulationInstanceRepository instances;
  private final TransactionTemplate tx;
  private final OutboxRepository outbox;
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final Clock clock;
  private final int batchSize;

  public TransitionWorker(ScheduledTransitionRepository transitions, SimulationInstanceRepository instances,
      OutboxRepository outbox, TransactionTemplate tx, Clock clock,
      @Value("${mockrift.simulation.worker.batch-size:100}") int batchSize) {
    this.outbox = outbox;
    this.transitions = transitions;
    this.instances = instances;
    this.tx = tx;
    this.clock = clock;
    this.batchSize = batchSize;
  }

  /** Applies up to one batch of due transitions; returns how many were claimed. */
  public int runOnce() {
    Integer claimed = tx.execute(status -> {
      OffsetDateTime now = OffsetDateTime.now(clock);
      List<DueTransition> due = transitions.claimDue(now, batchSize);
      for (DueTransition d : due) {
        if (instances.compareAndSetState(d.instanceId(), d.expectedState(), d.targetState(), now)) {
          transitions.complete(d.id(), "DONE", now);
          transitions.promoteNext(d.instanceId(), d.seq() + 1);
          if (d.emit() != null) {
            emit(d, now);
          }
        } else {
          transitions.complete(d.id(), "SKIPPED", now);
          transitions.cancelRest(d.instanceId(), now);
        }
      }
      return due.size();
    });
    return claimed == null ? 0 : claimed;
  }

  /** Inserts the webhook event and its PENDING delivery job; the event id is stable across attempts. */
  private void emit(DueTransition d, OffsetDateTime now) {
    TransitionEmit e = d.emit();
    String eventId = "evt_" + UUID.randomUUID();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("eventId", eventId);
    body.put("eventType", e.eventType());
    body.put("entityType", d.entityType());
    body.put("key", d.entityKey());
    body.put("status", d.targetState());
    body.put("occurredAt", now.toInstant().toString());
    String payload;
    try {
      payload = MAPPER.writeValueAsString(body);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("callback payload is not serializable", ex);
    }
    UUID eventRowId = UUID.randomUUID();
    outbox.insertEvent(eventRowId, d.runId(), d.instanceId(), d.seq(), eventId, e.webhook(), e.eventType(),
        payload, now);
    outbox.insertJob(UUID.randomUUID(), eventRowId, e.url(), now, e.maxAttempts(), e.initialDelayMs(),
        e.maxDelayMs(), e.timeoutMs(), e.duplicates());
  }
}
