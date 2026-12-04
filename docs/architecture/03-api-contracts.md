# Management API and Sandbox Contracts

Version control: REST management API `/api/v1`. Contract-first docs in `contracts/management-openapi.yaml` (starter stub included). All mutation endpoints use validation, stable error codes, structured errors and correlation IDs.

## Proposed management endpoints
| Method | Route | Purpose |
|---|---|---|
| POST | `/api/v1/sandboxes` | Create sandbox |
| GET | `/api/v1/sandboxes` | List with pagination |
| GET | `/api/v1/sandboxes/{id}` | Details |
| POST | `/api/v1/sandboxes/{id}/drafts` | Create revision draft |
| PUT | `/api/v1/sandboxes/{id}/drafts/{revision}` | Edit draft with ETag/concurrency check |
| POST | `/api/v1/sandboxes/{id}/drafts/{revision}/validate` | Validate without publishing |
| POST | `/api/v1/sandboxes/{id}/drafts/{revision}/publish` | Activate immutable revision |
| POST | `/api/v1/sandboxes/{id}/runs/reset` | New run on the same revision, optional seed (implemented) |
| GET | `/api/v1/sandboxes/{id}/runs/active` | Active run with seed (implemented) |
| POST | `/api/v1/sandboxes/{id}/drafts/{revision}/import` | Import Mockrift/OpenAPI JSON or YAML text into a draft (implemented) |
| GET | `/api/v1/sandboxes/{id}/revisions/{revision}/export` | Export a revision as JSON or YAML (implemented) |
| GET | `/api/v1/runs/{id}/events` | Paginated correlated actual events (proposed, event timeline task) |
| GET | `/api/v1/runs/{id}/planned-events` | Planned scenario timeline (proposed, event timeline task) |
| GET | `/api/v1/ai/settings` | AI provider settings; the API key is never returned (implemented) |
| PUT | `/api/v1/ai/settings` | Save base URL, model, write-only API key, consent (implemented) |
| DELETE | `/api/v1/ai/settings` | Remove the provider and its stored key (implemented) |
| GET | `/api/v1/ai/models` | List the provider's models; doubles as connection test (implemented) |
| POST | `/api/v1/ai/drafts` | Prompt -> validated proposal; nothing persisted, no publish (implemented) |
| POST | `/api/v1/ai/enrichments` | Existing draft definition (+ guidance) -> validated proposal; dropped endpoints restored (implemented) |
| GET | `/api/v1/health` | Health/readiness as configured |

## Mock listener route
`http://localhost:8081/s/{sandboxSlug}/transfers`

### POST /transfers sample
Request:
```json
{"referenceId":"ORDER-1001","amount":150000,"currency":"IDR","destinationAccount":"SYNTHETIC-123"}
```
Header `Idempotency-Key: example-key-001` is optional on create endpoints unless the endpoint declares `idempotencyKey: required` (then missing → 400). Same key + same request replays the first response with `Idempotent-Replayed: true`; same key + different request → 422; same key while the first is in flight → 409 with `Retry-After` (ADR-0007).
HTTP `202` response:
```json
{"transferId":"TRF-0001","referenceId":"ORDER-1001","status":"PROCESSING","amount":150000,"currency":"IDR"}
```
### GET /transfers/{id}
`200 {"transferId":"TRF-0001","status":"PROCESSING"}` until committed SUCCESS. After transition: `200 {"transferId":"TRF-0001","status":"SUCCESS","completedAt":"..."}`. Unknown ID: 404.

### Webhook (sent outbound)
Event name `transfer.completed`, `eventId` stable across redelivery, `attemptId` per delivery. HMAC-SHA256 signature with per-sandbox secret and timestamp/header canonicalization; reject replay outside tolerance on receiver side. Example body:
```json
{"eventId":"evt_001","eventType":"transfer.completed","transferId":"TRF-0001","referenceId":"ORDER-1001","status":"SUCCESS","occurredAt":"2026-11-13T10:00:10Z"}
```

## Standard error shape
```json
{"error":{"code":"VALIDATION_ERROR","message":"amount must be greater than zero","requestId":"req_...","details":[]}}
```
Never return stack traces or secret values to clients. API must distinguish invalid contract (422), malformed JSON (400), not found (404), idempotency key reused with a different request (422), idempotency key in progress (409), failed dependency (503).

## Versioning rules
Sandbox definitions are typed, versioned JSON with semantic schema validation. OpenAPI import preserves unsupported constructs as warnings; do not imply imported contract has full behavioral fidelity. Public management API backward compatibility and migration policy need ADR before stable v1.
