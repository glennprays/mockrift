package dev.mockrift.simulation.state;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the purge; off together with the transition worker (mockrift.simulation.worker.enabled=false). */
@Component
@ConditionalOnProperty(name = "mockrift.simulation.worker.enabled", havingValue = "true", matchIfMissing = true)
public class IdempotencyPurgeScheduler {

  private static final Logger log = LoggerFactory.getLogger(IdempotencyPurgeScheduler.class);
  private static final int MAX_BATCHES_PER_TICK = 10;

  private final IdempotencyPurge purge;
  private final int batch;

  public IdempotencyPurgeScheduler(IdempotencyPurge purge,
      @Value("${mockrift.simulation.idempotency.purge-batch:500}") int batch) {
    this.purge = purge;
    this.batch = batch;
  }

  @Scheduled(fixedDelayString = "${mockrift.simulation.idempotency.purge-interval-ms:60000}")
  public void tick() {
    try {
      for (int i = 0; i < MAX_BATCHES_PER_TICK; i++) {
        if (purge.runOnce() < batch) {
          return;
        }
      }
    } catch (RuntimeException e) {
      log.error("idempotency purge tick failed", e);
    }
  }
}
