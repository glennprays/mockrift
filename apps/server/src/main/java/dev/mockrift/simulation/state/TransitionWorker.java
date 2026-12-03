package dev.mockrift.simulation.state;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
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
 */
@Service
public class TransitionWorker {

  private final ScheduledTransitionRepository transitions;
  private final SimulationInstanceRepository instances;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final int batchSize;

  public TransitionWorker(ScheduledTransitionRepository transitions, SimulationInstanceRepository instances,
      TransactionTemplate tx, Clock clock, @Value("${mockrift.simulation.worker.batch-size:100}") int batchSize) {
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
        } else {
          transitions.complete(d.id(), "SKIPPED", now);
          transitions.cancelRest(d.instanceId(), now);
        }
      }
      return due.size();
    });
    return claimed == null ? 0 : claimed;
  }
}
