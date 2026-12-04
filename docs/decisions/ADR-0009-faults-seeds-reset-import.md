# ADR-0009: Fault Profiles, Run Seeds, Reset and Definition Import/Export

Status: **Accepted**  
Date: 2026-12-04  
Owners: glennprays

## Context and problem

P2-03 needs timeout simulation separate from server delay, response faults, duplicate callbacks, a run reset that keeps history auditable, reproducible replay from a seed, and import/export of definitions (Mockrift JSON/YAML and a basic OpenAPI 3 subset) from file, text or URL.

## Decision

- **Fault model.** Schema 0.3 endpoints accept `faults {mode, repeat, steps[]}`. `sequence`: request n (0-based, per run and endpoint) uses `steps[n]`; beyond the list the endpoint behaves normally unless `repeat` is true. `probability`: each request picks one step with chance `weight/sum(weights)` from `SplittableRandom(seed, endpointRef, n)`; same seed and same per-endpoint request order give the same choices. Step kinds: `none`, `status` (envelope `SIMULATED_FAULT`, optional `Retry-After`), `delay` (added to stub delay), `timeout` (response held back `delayMs`, default 30000, so a client gives up), `connection_reset`, `empty_response`, `malformed_response` (WireMock `Fault`). Faults are applied by a `ResponseDefinitionTransformerV2` registered before the instance-state extension.
- **Create endpoints.** `status` never creates an instance. `timeout` commits by default (client timed out, server committed). Network faults create only when `commit: true`.
- **Counters.** `fault_counters(run_id, endpoint_ref, served)` advances atomically per request via upsert; it advances even if a later step fails. Reproducibility covers sequential request order per endpoint; concurrent requests are ordered by the row lock but their arrival order is not controlled.
- **Seeds and reset.** Every run has a non-negative `seed` (random by default). `POST /api/v1/sandboxes/{id}/runs/reset` ends the active run (cancelling pending transitions and undelivered jobs) and starts a new run on the same revision with an optional given seed and `reset_from` pointing at the old run. Old rows stay. Stubs are reinstalled because the run id is compiled into entity stubs. Callback retry jitter is derived from seed, job and attempt.
- **Duplicate callbacks.** Webhook `duplicates: N` (0-5): after a successful delivery the same event (same `eventId`, new `attemptId`) is sent N more times, recorded as attempts. A failed duplicate ends the job `DONE` with `last_error_code`. Duplicate attempts do not count toward `max_attempts` exhaustion. Delivery stays at-least-once.
- **Import/export.** `POST /drafts/{revision}/import` takes text (JSON or YAML, auto-detected) and format `auto|mockrift|openapi`, replaces the draft definition (If-Match rules as a normal save) and returns warnings and validation errors. `GET /revisions/{revision}/export?format=json|yaml`. OpenAPI 3.0/3.1 subset: paths/methods, lowest 2xx response, example or schema-generated sample; unsupported constructs become warnings with JSON pointers. Swagger 2.0 is rejected.
- **URL import.** The browser fetches the URL and sends the text; the server never fetches remote URLs (no new SSRF surface). CORS failure is explained in the UI.
- **YAML safety.** 1 MiB limit, depth 64, duplicate keys rejected, anchors/aliases rejected (Jackson's tree reader does not expand them, so accepting them would import wrong data). No type tags are instantiated.

## Alternatives considered

- Server-side URL fetch: new SSRF surface. Rejected.
- Per-request random without counters: not replayable.
- Locking per endpoint for strict concurrent ordering: unneeded cost.

## Consequences

Migration V6 (seed, reset_from, fault_counters, duplicate columns). The run event timeline (planned vs actual) remains a separate task.
