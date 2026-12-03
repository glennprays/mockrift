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

  public sealed interface CreateResult permits Created, RunEnded, LimitReached {}

  public record Created(SimulationInstance instance) implements CreateResult {}

  public record RunEnded() implements CreateResult {}

  public record LimitReached() implements CreateResult {}

  private final SimulationRunRepository runs;
  private final SimulationInstanceRepository instances;
  private final ScheduledTransitionRepository transitions;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final int maxInstances;

  public InstanceService(SimulationRunRepository runs, SimulationInstanceRepository instances,
      ScheduledTransitionRepository transitions, TransactionTemplate tx, Clock clock,
      @Value("${mockrift.simulation.max-instances-per-run:10000}") int maxInstances) {
    this.runs = runs;
    this.instances = instances;
    this.transitions = transitions;
    this.tx = tx;
    this.clock = clock;
    this.maxInstances = maxInstances;
  }

  /**
   * Starts one instance in initialState with a freshly generated key. Due
   * times are fixed here, each relative to the previous step's due time, so
   * a late worker never pushes later steps back.
   */
  public CreateResult create(UUID runId, String entityType, String initialState, List<TransitionStep> chain) {
    return tx.execute(status -> {
      if (!runs.reserveInstance(runId, maxInstances)) {
        return runs.isActive(runId) ? new LimitReached() : new RunEnded();
      }
      OffsetDateTime now = OffsetDateTime.now(clock);
      SimulationInstance instance = new SimulationInstance(
          UUID.randomUUID(), runId, entityType, UUID.randomUUID().toString(), initialState, 0, now, now);
      instances.insert(instance);
      OffsetDateTime due = now;
      for (int seq = 0; seq < chain.size(); seq++) {
        TransitionStep step = chain.get(seq);
        due = due.plus(Duration.ofMillis(step.afterMs()));
        transitions.insert(UUID.randomUUID(), instance.id(), seq, step.from(), step.to(), due,
            seq == 0 ? "PENDING" : "WAITING");
      }
      return new Created(instance);
    });
  }

  public Optional<SimulationInstance> find(UUID runId, String entityType, String entityKey) {
    return instances.find(runId, entityType, entityKey);
  }
}
