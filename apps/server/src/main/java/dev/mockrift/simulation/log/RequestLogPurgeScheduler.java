package dev.mockrift.simulation.log;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the purge; off together with the transition worker (mockrift.simulation.worker.enabled=false). */
@Component
@ConditionalOnProperty(name = "mockrift.simulation.worker.enabled", havingValue = "true", matchIfMissing = true)
public class RequestLogPurgeScheduler {

  private static final Logger log = LoggerFactory.getLogger(RequestLogPurgeScheduler.class);
  private static final int MAX_BATCHES_PER_TICK = 10;

  private final RequestLogPurge purge;
  private final int batch;

  public RequestLogPurgeScheduler(RequestLogPurge purge,
      @Value("${mockrift.request-log.retention-batch:500}") int batch) {
    this.purge = purge;
    this.batch = batch;
  }

  @Scheduled(fixedDelayString = "${mockrift.request-log.purge-interval-ms:60000}")
  public void tick() {
    try {
      for (int i = 0; i < MAX_BATCHES_PER_TICK; i++) {
        if (purge.runOnce() < batch) {
          return;
        }
      }
    } catch (RuntimeException e) {
      log.error("request-log purge tick failed", e);
    }
  }
}
