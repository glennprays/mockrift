package dev.mockrift.simulation.state;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Owns the lifecycle of simulation runs. A sandbox has at most one ACTIVE
 * run, bound to the published revision being served; serving a different
 * revision ends the previous run and cancels its pending transitions in the
 * same transaction. Ended runs keep their instances for audit.
 */
@Service
public class SimulationRunService {

  private final SimulationRunRepository runs;
  private final ScheduledTransitionRepository transitions;
  private final dev.mockrift.simulation.delivery.OutboxRepository outbox;
  private final TransactionTemplate tx;
  private final Clock clock;

  public SimulationRunService(SimulationRunRepository runs, ScheduledTransitionRepository transitions,
      dev.mockrift.simulation.delivery.OutboxRepository outbox,
      TransactionTemplate tx, Clock clock) {
    this.runs = runs;
    this.transitions = transitions;
    this.outbox = outbox;
    this.tx = tx;
    this.clock = clock;
  }

  /** Returns the sandbox's ACTIVE run for revisionId, starting a new one if the active run serves another revision. */
  public SimulationRun ensureActiveRun(UUID sandboxId, UUID revisionId) {
    return tx.execute(status -> {
      OffsetDateTime now = OffsetDateTime.now(clock);
      runs.lockSandbox(sandboxId);
      SimulationRun current = runs.findActive(sandboxId).orElse(null);
      if (current != null && current.revisionId().equals(revisionId)) {
        return current;
      }
      endRun(sandboxId, now);
      runs.insert(UUID.randomUUID(), sandboxId, revisionId, now);
      return runs.findActive(sandboxId).orElseThrow();
    });
  }

  /** Ends the sandbox's ACTIVE run, if any, and cancels its pending transitions. */
  public void endActiveRun(UUID sandboxId) {
    tx.executeWithoutResult(status -> {
      OffsetDateTime now = OffsetDateTime.now(clock);
      runs.lockSandbox(sandboxId);
      endRun(sandboxId, now);
    });
  }

  private void endRun(UUID sandboxId, OffsetDateTime now) {
    for (UUID runId : runs.endActive(sandboxId, now)) {
      transitions.cancelForRun(runId, now);
      outbox.cancelForRun(runId, now);
    }
  }
}
