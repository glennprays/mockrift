package dev.mockrift.simulation.state;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls the transition worker. A full batch means more may be due, so one
 * tick drains up to MAX_BATCHES_PER_TICK batches (a backlog after a restart
 * clears quickly). Disabled with mockrift.simulation.worker.enabled=false.
 */
@Component
@ConditionalOnProperty(name = "mockrift.simulation.worker.enabled", havingValue = "true", matchIfMissing = true)
public class TransitionWorkerScheduler {

  private static final Logger log = LoggerFactory.getLogger(TransitionWorkerScheduler.class);
  private static final int MAX_BATCHES_PER_TICK = 10;

  private final TransitionWorker worker;
  private final int batchSize;

  public TransitionWorkerScheduler(TransitionWorker worker,
      @Value("${mockrift.simulation.worker.batch-size:100}") int batchSize) {
    this.worker = worker;
    this.batchSize = batchSize;
  }

  @Scheduled(fixedDelayString = "${mockrift.simulation.worker.poll-interval-ms:250}")
  public void tick() {
    try {
      for (int i = 0; i < MAX_BATCHES_PER_TICK; i++) {
        if (worker.runOnce() < batchSize) {
          return;
        }
      }
    } catch (RuntimeException e) {
      log.error("transition worker tick failed", e);
    }
  }
}
