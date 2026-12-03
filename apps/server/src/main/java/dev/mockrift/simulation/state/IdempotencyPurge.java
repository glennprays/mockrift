package dev.mockrift.simulation.state;

import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Deletes expired idempotency records in bounded batches (ADR-0007). */
@Service
public class IdempotencyPurge {

  private final IdempotencyRepository idempotency;
  private final Clock clock;
  private final int batch;

  public IdempotencyPurge(IdempotencyRepository idempotency, Clock clock,
      @Value("${mockrift.simulation.idempotency.purge-batch:500}") int batch) {
    this.idempotency = idempotency;
    this.clock = clock;
    this.batch = batch;
  }

  /** Deletes up to one batch of records with expires_at <= now; returns how many. */
  public int runOnce() {
    return idempotency.purgeExpired(OffsetDateTime.now(clock), batch);
  }
}
