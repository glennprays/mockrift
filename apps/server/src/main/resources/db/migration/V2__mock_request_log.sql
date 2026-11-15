-- P1-03: redacted request/response execution log per sandbox.
CREATE TABLE mock_request_log (
  id            BIGSERIAL PRIMARY KEY,
  sandbox_id    UUID NOT NULL REFERENCES sandboxes (id) ON DELETE CASCADE,
  revision      INT NULL,
  matched       BOOLEAN NOT NULL,
  endpoint_ref  VARCHAR NULL,
  method        VARCHAR(8) NOT NULL,
  url           TEXT NOT NULL,
  status        INT NOT NULL,
  latency_ms    INT NOT NULL,
  request_json  TEXT NOT NULL,  -- redacted JSON: {headers, bodySnippet, truncated}
  response_json TEXT NOT NULL,  -- redacted JSON: {headers, bodySnippet, truncated}
  occurred_at   TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_mock_request_log_sandbox_time ON mock_request_log (sandbox_id, occurred_at DESC);
