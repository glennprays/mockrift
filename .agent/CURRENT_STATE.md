# Current State — update every session

Last verified: 2026-12-03. Phase 1 complete and merged into `dev` (PRs #5–#8). Close-out PR #9 and management-contract PR #10 (stacked on #9) open. Phase 0 done except P0-04 (CI deferred to Phase 4 by decision; local documented gates are the replacement).

## Branch/release
- `main` @ 655961b (PR #4, Phase 0 promotion; dev→main promotion is the Phase 4 release flow), `dev` integration @ 541cf20 (merge of PR #8).
- No open Phase 1 feature PR. Open: **#9** `fix/104-p1-closeout` → `dev` (fresh NO_MATCH requestId, slug lookup in request-log capture, payment example on schema 0.2, ADR-0006 for D-005); **#10** `feat/105-management-contract` → `fix/104-p1-closeout` (stacked: retarget to `dev` once #9 merges).
- Ruleset `protect-main-dev` (id 27218183) active on `main` + `dev`: PR required (0 approvals, thread resolution), no force-push, no deletion; no required status checks (free-plan rulesets; CI deferred to Phase 4).
- Latest tagged release: none. Current phase: Phase 1 done; Phase 2 next (P2-01 unblocked by ADR-0006).

## Phase 1 delivered (PRs #5–#8)
- PR #5: sandbox CRUD + draft/published revisions, Flyway V1, Spring Data JDBC, shared `DefinitionValidator` (JSON Schema 0.2 + semantic rules), ETag If-Match on drafts, 422 publish validation. json-schema-validator = `com.networknt:json-schema-validator` 1.5.6 (ADR contingency option used; see PR body).
- PR #6: WireMock serving — `ServingService` translates published definitions to stubs (`urlPathTemplate` under `/s/{slug}`), specificity+declaration precedence, 404 `NO_MATCH` fallback stub, remove+add republish (non-transactional window accepted+documented), `TransactionalEventListener(afterCommit)` installs, playground passthrough `POST /api/v1/sandboxes/{id}/playground` (server-side 127.0.0.1 listener URL — D-009 posture).
- PR #7: redacted request execution log — Flyway V2 `mock_request_log`, PostServeListener capture, header redaction (Authorization/Cookie/Idempotency-Key/Proxy-Authorization in; Set-Cookie out), 16 KB body cap with `truncated` flag, `GET .../requests` with matched filter + pagination.
- PR #8: full management UI — sandbox list (create/archive/status filter ACTIVE|ARCHIVED explicit, pagination), revision editor (match + response-header key/value editors, pointer-anchored validation with aria attributes, sandbox-scoped load guard, network-error normalization, invalid-body blocks save/publish, stable endpoint keys), request log (filter/pagination/Details column), playground. Server-side: RFC 6901 pointer conversion for schema errors, validate returns pointer records, default sandbox list = ACTIVE, SPA fallback `/sandboxes/**` → index.html (dev shell replaced by Vite build in image).

## Stack pins (ADR-0003; machine-readable lock: `apps/server/pom.xml`)
- Java 25 (Temurin 25.0.1 locally), Spring Boot 4.1.2, Spring AI 2.0.2 (`spring-ai-bom`; all modalities disabled via `spring.ai.model.*=none` — see deviations), WireMock 3.13.2 `wiremock-standalone` (embedded bean on 8081), Testcontainers 2.0.5 (BOM), PostgreSQL `postgres:18-alpine`.
- Web: Bun 1.4.2, Vite 8.3.8, React 19.3.1, Tailwind v4 (`@tailwindcss/vite`), TypeScript 5.9 (typescript-eslint does not support TS 7 yet), TanStack Router 1.170 + Query 5.107, shadcn-style primitives (hand-written registry sources), openapi-typescript 7.13.0 (dev; generates `src/lib/api-schema.ts`).

## Verified artifacts
- `apps/server`: `./mvnw verify` → **Tests run: 28, Failures: 0** BUILD SUCCESS (2026-12-03, `feat/105-management-contract`; 27 from #9 + `managementContractListsExactlyTheImplementedOperations`).
- `apps/web`: `make test-web` (`check:api && lint && typecheck && test && build`) all green — **36/36 tests**, lint 0 errors / 2 pre-existing warnings (2026-12-03).
- Management contract: `contracts/management-openapi.yaml` (0.1.0) lists exactly the 14 implemented `/api/v1` operations; the server test fails naming any operation missing on either side (proven by deleting `/archive`). `/api/v1/ai/drafts` removed until P3-01.
- Web client: types in `src/lib/api.ts` alias the generated `components["schemas"]`; every request path goes through `url<keyof paths>()`, so a path outside the contract fails `tsc` (proven with `/api/v1/sandbox/{id}` → TS2345). Regenerate with `bun run gen:api` after editing the contract; `check:api` fails on stale output.
- Listener envelope semantics: the 404 NO_MATCH envelope comes only from the metadata-tagged, response-templated listener catch-all (priority 20000, fresh UUID requestId per response); no per-sandbox fallback stub exists. Unmatched hits on published, archived or unpublished sandboxes log as `matched=false`.
- `examples/payment-provider/scenario.json` validates against schema 0.2 (stateless subset; state transitions need Phase 2).
- Phase 1 end-to-end (PRs #5–#7 sessions): publish via API → real HTTP on 8081 returns configured templated JSON (`Content-Type: application/json`); unmatched → 404 NO_MATCH; republish swaps without stub accumulation; archive removes all sandbox-tagged stubs; Authorization redacted in stored log; UI flow create→edit→validate→publish→playground→request-log exercised live in browser.

## Next exact actions
1. Merge PR #9 (`fix/104-p1-closeout`), then retarget PR #10 to `dev` and merge it.
2. P2-01 plan (schema 0.3 states/transitions, simulation tables, `Clock` bean per ADR-0006) before code; extend the contract and regenerate types for any new management endpoints.
3. At next image work: digest-pin the four base images (registry throttling blocked pinning earlier).

## Known risks
- `typescript-eslint` blocks TS 7 — web TS pinned to 5.9 until support lands.
- WireMock standalone shades its own Jetty; new dependencies could reintroduce classpath friction (P0-01 test fails fast if so).
- ADR-0005 WARN listener reads `server.address` from config (Boot 4 removed `WebServer.getAddress()`); container deployments bind `0.0.0.0` intentionally behind loopback-only host port mappings.
- WireMock republish is remove+add (sub-second window where no endpoint stub matches and the listener catch-all answers NO_MATCH) — accepted single-node Phase 1; per-sandbox serialization planned if flapping observed. Endpoint stubs are UUID-tagged and archive removes all of them.
- ADR-0006 (GET returns committed state) is unproven until P2-01 tests exercise the fake clock and due boundary.
- SPA fallback forwards only `/sandboxes/**`; adding new top-level client routes requires extending `SpaFallbackConfig`. Packaged jars contain exactly one `index.html` (Vite build); the test-classpath shell is test-scope only.
- Editor preserves but does not edit `scenarios`/`assumptions`/`warnings` (schema-supported; engine is Phase 2).
