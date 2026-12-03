# Current State — update every session

Last verified: 2026-12-03. Phase 1 complete and merged into `dev` (PRs #5–#10). P2-01 merged into `dev` (PR #11 server, PR #12 web). Phase 0 done except P0-04 (CI deferred to Phase 4 by decision; local documented gates are the replacement).

## Branch/release
- `main` @ 655961b (PR #4, Phase 0 promotion; dev→main promotion is the Phase 4 release flow), `dev` integration @ ed2da8f (merge of PR #12; PR #11 merged as d2ed28b).
- No open feature PR. Merged branches `feat/106-p2-instance-state` and `feat/107-p2-state-ui` deleted locally and on origin.
- Ruleset `protect-main-dev` (id 27218183) active on `main` + `dev`: PR required (0 approvals, thread resolution), no force-push, no deletion; no required status checks (free-plan rulesets; CI deferred to Phase 4).
- Latest tagged release: none. Current phase: Phase 2 (P2-01 done; P2-02 next after the idempotency plan).

## Phase 1 delivered (PRs #5–#8)
- PR #5: sandbox CRUD + draft/published revisions, Flyway V1, Spring Data JDBC, shared `DefinitionValidator` (JSON Schema 0.2 + semantic rules), ETag If-Match on drafts, 422 publish validation. json-schema-validator = `com.networknt:json-schema-validator` 1.5.6 (ADR contingency option used; see PR body).
- PR #6: WireMock serving — `ServingService` translates published definitions to stubs (`urlPathTemplate` under `/s/{slug}`), specificity+declaration precedence, 404 `NO_MATCH` fallback stub, remove+add republish (non-transactional window accepted+documented), `TransactionalEventListener(afterCommit)` installs, playground passthrough `POST /api/v1/sandboxes/{id}/playground` (server-side 127.0.0.1 listener URL — D-009 posture).
- PR #7: redacted request execution log — Flyway V2 `mock_request_log`, PostServeListener capture, header redaction (Authorization/Cookie/Idempotency-Key/Proxy-Authorization in; Set-Cookie out), 16 KB body cap with `truncated` flag, `GET .../requests` with matched filter + pagination.
- PR #8: full management UI — sandbox list (create/archive/status filter ACTIVE|ARCHIVED explicit, pagination), revision editor (match + response-header key/value editors, pointer-anchored validation with aria attributes, sandbox-scoped load guard, network-error normalization, invalid-body blocks save/publish, stable endpoint keys), request log (filter/pagination/Details column), playground. Server-side: RFC 6901 pointer conversion for schema errors, validate returns pointer records, default sandbox list = ACTIVE, SPA fallback `/sandboxes/**` → index.html (dev shell replaced by Vite build in image).

## P2-01 (PR #11 server, PR #12 web; merged)
- Listener hardening: `disableRequestJournal()` + `adminAuthenticator(request -> false)`; every `/__admin` route on 8081 answers 401.
- `Clock` bean (`shared/time/ClockConfiguration`) is the only time source in `apps/server/src/main`.
- Scenario schema 0.3 (accepts 0.2 and 0.3): `entities` (states, initialState, transitions `afterMs`) and endpoint `entity` (`create` POST / `read` GET + `keyPathParam`); `{{instance.key|state|createdAt|updatedAt}}` only on entity endpoints. `SandboxRevision.schemaVersion` follows the definition.
- Flyway V3: `simulation_runs` (one ACTIVE per sandbox, `instance_count`), `simulation_instances`, `scheduled_transitions` (seq chain WAITING→PENDING→DONE/SKIPPED/CANCELLED). Package `dev.mockrift.simulation.state`.
- Publish binds the ACTIVE run to the installed revision (new revision = new run, old pending transitions cancelled); archive ends the run. Restart reuses the ACTIVE run, so instances survive restarts and overdue transitions commit after startup.
- `InstanceStateExtension` (per-stub transformer, before `response-template`) creates/reads instances; envelopes 404 `INSTANCE_NOT_FOUND`, 409 `RUN_ENDED`, 429 `INSTANCE_LIMIT_REACHED`, 500 `STATE_ERROR`.
- `TransitionWorker` (`FOR UPDATE SKIP LOCKED`, compare-and-set) polled by `TransitionWorkerScheduler` (`mockrift.simulation.worker.*`: 250 ms, batch 100, `enabled`); `mockrift.simulation.max-instances-per-run` 10000.
- `GET /api/v1/sandboxes/{id}/instances` (contract 0.2.0, 15 operations).
- Web (PR #12): the editor preserves every definition field it does not edit and keeps schema 0.3; State model card (entities, states, initial state, transitions) and per-endpoint State binding (create/read, method locked, match hidden); Instances tab polls `/instances` every 2 s.

## P2-01a Idempotency-Key (ADR-0007; PR C server, PR D web)
- Endpoint `entity.idempotencyKey`: `optional` (default) | `required`, create endpoints only (validator: `IDEMPOTENCY_KEY_NOT_ALLOWED` on read). Schema 0.3 unchanged otherwise.
- Flyway V4 `idempotency_records` (run-scoped, SHA-256 key hash + request hash, deferred FK to the instance, response snapshot). Claimed in the instance transaction; rollback-only on 429/run-ended so no orphan record.
- Same key+request: stored response replayed without the stub delay, `Idempotent-Replayed: true`; different request 422 `IDEMPOTENCY_KEY_REUSED`; in-flight 409 `IDEMPOTENCY_KEY_IN_PROGRESS` + `Retry-After: 1`; missing on required 400 `IDEMPOTENCY_KEY_REQUIRED`; blank/>255/repeated 400 `IDEMPOTENCY_KEY_INVALID`. TTL `mockrift.simulation.idempotency.ttl` (24h) on the injectable clock; purge job bounded batches.
- Web: create bindings get an Idempotency-Key Optional/Required select (dropped on switching to read); web `make test-web` 46/46; browser check: select saved `required`, survived reload.
- `MockriftIdempotencyTests` (12). Server `./mvnw verify` 74/74; manual e2e on `make up`: 202 then replay with the same transferId, different body 422, one instance.

## Stack pins (ADR-0003; machine-readable lock: `apps/server/pom.xml`)
- Java 25 (Temurin 25.0.1 locally), Spring Boot 4.1.2, Spring AI 2.0.2 (`spring-ai-bom`; all modalities disabled via `spring.ai.model.*=none` — see deviations), WireMock 3.13.2 `wiremock-standalone` (embedded bean on 8081), Testcontainers 2.0.5 (BOM), PostgreSQL `postgres:18-alpine`.
- Web: Bun 1.4.2, Vite 8.3.8, React 19.3.1, Tailwind v4 (`@tailwindcss/vite`), TypeScript 5.9 (typescript-eslint does not support TS 7 yet), TanStack Router 1.170 + Query 5.107, shadcn-style primitives (hand-written registry sources), openapi-typescript 7.13.0 (dev; generates `src/lib/api-schema.ts`).

## Verified artifacts
- `apps/server`: `./mvnw verify` → **Tests run: 61, Failures: 0, Errors: 0** BUILD SUCCESS (2026-12-03, re-run on merged `dev` @ ed2da8f; 28 before P2-01 + 33 for P2-01).
- `apps/web`: `make test-web` (`check:api && lint && typecheck && test && build`) all green — **45/45 tests**, lint 0 errors / 2 pre-existing warnings (2026-12-03, re-run on merged `dev` @ ed2da8f).
- Management contract: `contracts/management-openapi.yaml` (0.2.0) lists exactly the 15 implemented `/api/v1` operations; the server test fails naming any operation missing on either side (proven by deleting `/archive`). `/api/v1/ai/drafts` removed until P3-01.
- Web client: types in `src/lib/api.ts` alias the generated `components["schemas"]`; every request path goes through `url<keyof paths>()`, so a path outside the contract fails `tsc` (proven with `/api/v1/sandbox/{id}` → TS2345). Regenerate with `bun run gen:api` after editing the contract; `check:api` fails on stale output.
- Listener envelope semantics: the 404 NO_MATCH envelope comes only from the metadata-tagged, response-templated listener catch-all (priority 20000, fresh UUID requestId per response); no per-sandbox fallback stub exists. Unmatched hits on published, archived or unpublished sandboxes log as `matched=false`.
- `examples/payment-provider/scenario.json` validates against schema 0.3; manual e2e on `make up` (2026-12-03): POST → PROCESSING, GET after 11 s → SUCCESS, `/__admin/mappings` → 401, a transfer due while the stack was down reads SUCCESS after `make down && make up` (updatedAt after app start).
- Phase 1 end-to-end (PRs #5–#7 sessions): publish via API → real HTTP on 8081 returns configured templated JSON (`Content-Type: application/json`); unmatched → 404 NO_MATCH; republish swaps without stub accumulation; archive removes all sandbox-tagged stubs; Authorization redacted in stored log; UI flow create→edit→validate→publish→playground→request-log exercised live in browser.

## Next exact actions
1. Merge PR C (server) and PR D (web) once reviewed, then P2-02.
2. Attach the P2-01 browser-check screenshots to PR #12 by hand if wanted (`gh` cannot upload images).
3. At next image work: digest-pin the four base images (registry throttling blocked pinning earlier).

## Known risks
- `typescript-eslint` blocks TS 7 — web TS pinned to 5.9 until support lands.
- WireMock standalone shades its own Jetty; new dependencies could reintroduce classpath friction (P0-01 test fails fast if so).
- ADR-0005 WARN listener reads `server.address` from config (Boot 4 removed `WebServer.getAddress()`); container deployments bind `0.0.0.0` intentionally behind loopback-only host port mappings.
- WireMock republish is remove+add (sub-second window where no endpoint stub matches and the listener catch-all answers NO_MATCH) — accepted single-node Phase 1; per-sandbox serialization planned if flapping observed. Endpoint stubs are UUID-tagged and archive removes all of them.
- ADR-0006 (GET returns committed state) proven by `MockriftStatefulTests` (fake clock, 9999 ms vs 10000 ms boundary, reads never transition).
- Create endpoints are not idempotent yet: a retried POST starts a second instance (follow-up plan).
- Test contexts: only `MockriftServingTests` runs the real worker (`@DirtiesContext`); other cached contexts disable it so it never polls a stopped Testcontainers database.
- SPA fallback forwards only `/sandboxes/**`; adding new top-level client routes requires extending `SpaFallbackConfig`. Packaged jars contain exactly one `index.html` (Vite build); the test-classpath shell is test-scope only.
- Editor preserves but does not edit `scenarios`/`assumptions`/`warnings` or extension keys (no raw JSON surface).
