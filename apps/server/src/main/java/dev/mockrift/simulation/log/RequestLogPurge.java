package dev.mockrift.simulation.log;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Deletes request-log entries older than the retention window in bounded batches. */
@Service
public class RequestLogPurge {

  private final MockRequestLogRepository log;
  private final Clock clock;
  private final Duration retention;
  private final int batch;

  public RequestLogPurge(MockRequestLogRepository log, Clock clock,
      @Value("${mockrift.request-log.retention:7d}") Duration retention,
      @Value("${mockrift.request-log.retention-batch:500}") int batch) {
    this.log = log;
    this.clock = clock;
    this.retention = retention;
    this.batch = batch;
  }

  /** Deletes up to one batch of entries with occurred_at older than now - retention; returns how many. */
  public int runOnce() {
    return log.purgeOlderThan(OffsetDateTime.now(clock).minus(retention), batch);
  }
}
