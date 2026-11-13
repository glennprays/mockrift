# Domain, Schema and Concurrency Contract

## Proposed relational tables
- `sandboxes(id, slug unique, name, status, created_at, updated_at)`
- `sandbox_revisions(id, sandbox_id, revision, definition_jsonb, schema_version, status[DRAFT|PUBLISHED], checksum, published_at)` unique `(sandbox_id, revision)`.
- `simulation_runs(id, sandbox_id, revision_id, seed, clock_mode, started_at, ended_at, status)`.
- `simulation_instances(id, run_id, entity_type, entity_key, state, version bigint, created_at, updated_at)` unique `(run_id, entity_type, entity_key)`.
- `idempotency_records(id, sandbox_id, idempotency_key, request_hash, transfer_id, response_snapshot, expires_at)` unique `(sandbox_id,idempotency_key)`.
- `scheduled_transitions(id, instance_id, expected_state, target_state, due_at, status, attempt_count, lease_owner, lease_until)`.
- `webhook_events(id, run_id, instance_id, event_id unique, type, payload_redacted_ref, occurred_at)`.
- `delivery_jobs(id, event_id, destination_ref, status, due_at, lease_owner, lease_until, attempts, max_attempts, last_error_code)`.
- `delivery_attempts(id, job_id, attempt_id unique, started_at, finished_at, outcome, response_code, duration_ms)`.
- `execution_events(id, run_id, correlation_id, instance_id nullable, kind, occurred_at, redacted_data_jsonb, definition_revision_id)`.

Migration via Flyway; constraints and indexes are required, not optional. Index due jobs `(status, due_at)`, lease recovery `(lease_until)`, trace `(run_id, occurred_at)` and instance lookup.

## Transaction boundaries
- POST create: validate body/idempotency -> insert logical entity + idempotency mapping + scheduled transition + creation event -> commit -> response. Duplicate key + matching body returns stored logical result; duplicate key + different body 409. Concurrent uniqueness conflicts must be handled, never just prechecked.
- Transition worker: claim due row -> optimistic compare-and-swap instance `(id, version, state)` -> insert webhook event/delivery job + trace -> mark transition complete -> commit. Exactly one logical completion event per instance/transition identity.
- Callback delivery worker: claim with lease -> **commit** -> HTTP I/O outside DB transaction -> mark result/next attempt in second transaction.

## Claim/lease pattern
```sql
WITH chosen AS (
  SELECT id FROM delivery_jobs
  WHERE (status = 'PENDING' AND due_at <= now())
     OR (status = 'LEASED' AND lease_until < now())
  ORDER BY due_at, id
  FOR UPDATE SKIP LOCKED
  LIMIT :batch_size
)
UPDATE delivery_jobs d
SET status='LEASED', lease_owner=:worker_id,
    lease_until=now() + interval '30 seconds'
FROM chosen WHERE d.id=chosen.id
RETURNING d.*;
```
Use DB transaction and validated parameters; define lease renew/timeout policy. Never hold transaction open while sending a webhook. A lease is not a guarantee of exactly-once delivery.

## Time semantics
Use UTC instants, monotonic measurements for local duration, and an injectable clock for deterministic test logic. At `t >= created_at + 10s`, the state becomes logically eligible for SUCCESS, but scheduled worker execution may lag; document whether GET materializes due transitions or returns last committed state. **Proposed MVP default:** GET returns committed state; background worker transitions promptly, test with controllable fake clock and eventual assertions. Pending decision in OPEN_DECISIONS.

## Reset/replay
Reset creates a NEW run with fresh instance state and optionally fixed seed; it never destructively erases historical runs. Published revisions immutable. Replay identifies exact schema, revision, seed, test inputs and clock mode.

## Storage cautions
Never store raw Authorization headers, passwords, signed cookies, real bank data or unredacted PII. Bound log sizes and retention. DB indexes and purge jobs require tests and visibility.
