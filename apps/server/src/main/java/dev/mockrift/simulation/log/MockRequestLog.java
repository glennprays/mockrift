package dev.mockrift.simulation.log;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Persisted request log row (redacted, snippet-capped). */
public class MockRequestLog {

  Long id;

  UUID sandboxId;

  Integer revision;

  boolean matched;

  String endpointRef;

  String method;

  String url;

  int status;

  int latencyMs;

  String requestJson;

  String responseJson;

  OffsetDateTime occurredAt;

  public Long getId() { return id; }

  public UUID getSandboxId() { return sandboxId; }

  public Integer getRevision() { return revision; }

  public boolean isMatched() { return matched; }

  public String getEndpointRef() { return endpointRef; }

  public String getMethod() { return method; }

  public String getUrl() { return url; }

  public int getStatus() { return status; }

  public int getLatencyMs() { return latencyMs; }

  public String getRequestJson() { return requestJson; }

  public String getResponseJson() { return responseJson; }

  public OffsetDateTime getOccurredAt() { return occurredAt; }
}
