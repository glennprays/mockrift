package dev.mockrift.mocks;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the v2 delivery worker; disabled with mockrift.callbacks.worker.enabled=false. Leases make shutdown safe. */
@Component("mockDeliveryScheduler")
@ConditionalOnProperty(name = "mockrift.callbacks.worker.enabled", havingValue = "true", matchIfMissing = true)
public class DeliveryScheduler {

  private static final Logger log = LoggerFactory.getLogger(DeliveryScheduler.class);
  private final Deliveries deliveries;
  private volatile boolean stopping;

  public DeliveryScheduler(Deliveries deliveries) {
    this.deliveries = deliveries;
  }

  @Scheduled(fixedDelayString = "${mockrift.callbacks.worker.poll-interval-ms:500}")
  public void tick() {
    if (stopping) {
      return;
    }
    try {
      deliveries.runOnce();
    } catch (RuntimeException e) {
      log.error("mock delivery tick failed", e);
    }
  }

  @PreDestroy
  void stop() {
    stopping = true;
  }
}
