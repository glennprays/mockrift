package dev.mockrift.mocks;

import java.time.Clock;
import java.time.OffsetDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Background work for v2 mocks: state changes, expired idempotency keys, idle sessions and old calls. */
@Component
@ConditionalOnProperty(name = "mockrift.simulation.worker.enabled", havingValue = "true", matchIfMissing = true)
public class MockMaintenance {

  private static final Logger log = LoggerFactory.getLogger(MockMaintenance.class);
  private static final int BATCHES_PER_TICK = 10;

  private final StateMachine machine;
  private final Idempotency idempotency;
  private final SessionSweeper sweeper;
  private final Activations activations;
  private final Traffic traffic;
  private final int batchSize;

  public MockMaintenance(StateMachine machine, Idempotency idempotency, SessionSweeper sweeper, Activations activations, Traffic traffic,
      @Value("${mockrift.simulation.worker.batch-size:100}") int batchSize) {
    this.activations = activations;
    this.traffic = traffic;
    this.machine = machine;
    this.idempotency = idempotency;
    this.sweeper = sweeper;
    this.batchSize = batchSize;
  }

  @Scheduled(fixedDelayString = "${mockrift.simulation.worker.poll-interval-ms:250}")
  public void stateChanges() {
    try {
      for (int i = 0; i < BATCHES_PER_TICK; i++) {
        if (machine.runDue(batchSize) < batchSize) {
          return;
        }
      }
    } catch (RuntimeException e) {
      log.error("state change tick failed", e);
    }
  }

  @Scheduled(fixedDelayString = "${mockrift.scenarios.expiry-poll-ms:1000}")
  public void expireScenarios() {
    try {
      activations.expireDue();
    } catch (RuntimeException e) {
      log.error("scenario expiry failed", e);
    }
  }

  @Scheduled(fixedDelayString = "${mockrift.simulation.idempotency.purge-interval-ms:60000}", initialDelayString = "${mockrift.simulation.idempotency.purge-interval-ms:60000}")
  public void housekeeping() {
    try {
      idempotency.purgeExpired(500);
      sweeper.sweep();
      traffic.purge(500);
    } catch (RuntimeException e) {
      log.error("housekeeping failed", e);
    }
  }
}
