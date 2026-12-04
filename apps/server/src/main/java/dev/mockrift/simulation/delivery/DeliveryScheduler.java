package dev.mockrift.simulation.delivery;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls the delivery worker. On shutdown it stops claiming new batches. A job
 * leased by an interrupted delivery is never dropped: its lease expires and
 * the next worker recovers it (ADR-0008), so shutdown does not need to wait
 * for in-flight HTTP calls.
 */
@Component
@ConditionalOnProperty(name = "mockrift.callbacks.worker.enabled", havingValue = "true", matchIfMissing = true)
public class DeliveryScheduler {

  private static final Logger log = LoggerFactory.getLogger(DeliveryScheduler.class);

  private final DeliveryWorker worker;
  private volatile boolean stopping;

  public DeliveryScheduler(DeliveryWorker worker) {
    this.worker = worker;
  }

  @Scheduled(fixedDelayString = "${mockrift.callbacks.worker.poll-interval-ms:500}")
  public void tick() {
    if (stopping) {
      return;
    }
    try {
      worker.runOnce();
    } catch (RuntimeException e) {
      log.error("delivery worker tick failed", e);
    }
  }

  @PreDestroy
  void stop() {
    stopping = true;
  }
}
