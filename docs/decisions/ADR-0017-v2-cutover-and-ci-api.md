# ADR-0017: Workbench v2 cutover, CI API and what was removed

Status: accepted (owner approved the redesign and accepted data loss for the old model; brief v2 is normative).

## Decision
- **The sandbox model is gone.** Migration V18 drops `sandboxes`, `sandbox_revisions`, `sandbox_secrets`, `mock_request_log`, `simulation_runs`, `simulation_instances`, `scheduled_transitions`, `idempotency_records`, `webhook_events`, `delivery_jobs`, `delivery_attempts`, `fault_counters`, `fault_switches` and `fault_switch_counters`. Nothing is converted: old sandboxes, drafts, runs and logs are lost. Kept: provider settings and their encrypted keys, the team password, API tokens, sessions and Activity (its `sandbox_id` column now holds the v2 mock id; it has no foreign key so the trail outlives its subject).
- **The legacy code is deleted**, not hidden: the `sandboxes` and `simulation` packages, their controllers (`/api/v1/sandboxes/**`, `/faults`, `/templates`, `/receivers`, the old `/traffic` feed), the prompt-to-draft and enrichment AI path (the agent replaces it), the schema 0.3 file and the old examples. What survived moved to its own home: the outbound guard and signer to `dev.mockrift.outbound`, the OpenAPI/document parsing to `dev.mockrift.mocks.importing`, the listener configuration and body-size filter to `dev.mockrift.mocks`.
- **No draft, no publish, no faults page.** Runtime faults are scenario effects (ADR-0015); the removed `fault_switches` model has no replacement.
- **Secrets.** `SecurityBootstrap` verifies that every ciphertext (provider keys, `mocks.signing_secret_enc`) decrypts with the resolved master key, otherwise startup fails and nothing is rewritten. The plaintext-to-ciphertext pass for old signing secrets is removed with the table it served.
- **CI API** (brief v2 section 8): `/api/v1/mocks/by-slug/{slug}/sessions/{key}/{reset,records,calls,deliveries/wait}` and `/export?format=postman|openapi`. Tests address a mock by its address and a session by its key. It uses the same authentication as the rest of the management API (an API token is named in Activity) and the same services as the UI. `deliveries/wait` is a bounded long-poll (at most 120 s) that answers 408 with the deliveries seen. Export carries paths, methods and examples only: no ids, secrets or stored data; Import reads it back.
- **Durability tests were ported, not dropped.** The behaviours the removed callback tests proved (terminal status not retried, retry cap, crashed worker's lease recovered once, a job that keeps expiring ends DEAD, eight parallel workers never double-claim, a pending job survives) are asserted against the v2 delivery tables in `MockriftWebhooksV2Tests`. Master-key behaviour is asserted in `SecretStartupTests`. Body-size caps, access control and sessions run against `/api/v1/mocks`.

## Alternatives rejected
- **Migrate old sandboxes into mocks.** Owner decision: no backward compatibility. A converter would have to invent resources and scenarios the old model did not have.
- **Keep the legacy tables read-only.** They would keep a second model alive that nothing reads.
- **Keep AI draft/enrich endpoints beside the agent.** Two ways to propose a definition, one of which writes a draft that no longer exists.

## Consequences and risks
- Old browser-visible data is unrecoverable after V18. Back up the database first if any of it matters.
- `MOCKRIFT_REQUEST_LOG_RETENTION` now governs `mock_calls` and `mock_state_changes`; the purge runs in the v2 maintenance job.
- Anthropic and Google adapters were written from public REST documentation and have not been run against the real services.
