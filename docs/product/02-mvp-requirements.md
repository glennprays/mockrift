# MVP Scope and Acceptance Contract

## P0 platform prerequisite
One-command local installation; reproducible builds; working PostgreSQL persistence; basic accessibility and responsive workspace; exact version compatibility tested.

## P1 Sandbox + HTTP mock
- Create/list/update/archive sandbox with immutable ID and slug.
- Draft vs published revision; publish after validation; export/import versioned JSON definition.
- GET/POST/PUT/PATCH/DELETE routes, path template, query/header/body match subset; deterministic matching precedence and explicit unmatched response.
- Response status/header/JSON body, templating of whitelisted values, fixed delay with safety limits; per-request logs and redaction.
- Usable manual endpoint editor, API playground, validation with actionable errors.

## P2 Stateful simulation + webhook
- Per-entity instance keyed by generated transferId (not shared sandbox-global PROCESSING state).
- Time-based transition at t+10s without keeping request or DB transaction open.
- GET returns PROCESSING before transition, SUCCESS afterward, with deterministic boundary semantics.
- Durable callback delivery on transition, same event ID across attempts; distinct attempt IDs; configurable retry policy and duplicate replay scenario.
- Timeout simulation and response faults, clear separation between simulated client timeout assumption and server-side delay.
- Run reset and reproducible replay; record planned vs actual events separately.

## P3 AI-assisted creation
- Freeform prompt -> typed draft scenario schema (not arbitrary executable source), review/edit diff, validation and human approval.
- OpenAPI JSON/YAML subset import, with unsupported constructs reported honestly.
- AI generation never required for normal mock execution. Fail gracefully without provider/API key.
- Credential-safe local BYOK, explicit consent before sending documentation to external AI model.

## P4 UX + hardening + release
- Dashboard with sandbox navigator, endpoint editor, scenario builder, request/trace inspector, AI proposal review.
- Automated tests: schema, unit, real-DB concurrency, callback crash recovery, fault behavior and Playwright golden flow.
- SSRF-safe callbacks; management auth/network restrictions; quotas; secrets redaction; CORS; audit events.
- Multi-stage image with React static build + Java server; separate Postgres Compose and persistent volume.

## Acceptance table
| Case | Preconditions | Action | Pass condition |
|---|---|---|---|
| Create | clean sandbox | POST transfer | 202 PROCESSING, unique transferId, persistent state |
| Poll | t < 10s | GET by ID | PROCESSING |
| Complete | t >= 10s | GET by ID | SUCCESS, exactly one logical completion event |
| Webhook | completion committed | inspect receiver | signed event delivered or durable retry queued |
| Duplicate | duplicate scenario | inspect receiver | two delivery attempts, identical eventId, distinct attemptId |
| Timeout | client timeout 5s/server delay 15s | POST transfer | client times out, server-side committed state remains queryable |
| Idempotency | same key/body twice | POST twice | one logical transfer/result; conflict on key with different body |
| Restart | scheduled callback persisted | restart server | callback remains eligible and is retried |
| Concurrency | 100 parallel claims | run worker | no simultaneous valid lease for same job |
| Reset | completed run | reset | new clean run, old history remains auditable |
| AI invalid | malformed output | generate | draft rejected with diagnostics, never silently published |

## Clear limits
MVP local/private only. A public SaaS or user-supplied arbitrary callback URLs are NOT approved by this brief. See security and open decisions.
