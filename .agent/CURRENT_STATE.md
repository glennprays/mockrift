# Current State — update every session

Last verified: 2026-11-16. Phase 1 complete (PRs #5–#8 merged or open; memory PR pending). Phase 0 done except P0-04 (CI deferred to Phase 4 by decision; local documented gates are the replacement).

## Branch/release
- `main` @ b1791e0 (untouched — dev→main promotion is the Phase 4 release flow), `dev` integration @ 4a403a0 (merge of PR #7).
- Open PR: **#8** `feat/103-p1-ui-editor` → `dev` (Phase 1 UI + contract fixes); merge completes Phase 1 alongside the memory PR.
- Ruleset `protect-main-dev` (id 27218183) active on `main` + `dev`: PR required (0 approvals, thread resolution), no force-push, no deletion; no required status checks (free-plan rulesets; CI deferred to Phase 4).
- Latest tagged release: none. Current phase: Phase 1 done pending PR #8 merge; Phase 2 next.

## Phase 1 delivered (PRs #5–#8)
- PR #5: sandbox CRUD + draft/published revisions, Flyway V1, Spring Data JDBC, shared `DefinitionValidator` (JSON Schema 0.2 + semantic rules), ETag If-Match on drafts, 422 publish validation. json-schema-validator = `com.networknt:json-schema-validator` 1.5.6 (ADR contingency option used; see PR body).
- PR #6: WireMock serving — `ServingService` translates published definitions to stubs (`urlPathTemplate` under `/s/{slug}`), specificity+declaration precedence, 404 `NO_MATCH` fallback stub, remove+add republish (non-transactional window accepted+documented), `TransactionalEventListener(afterCommit)` installs, playground passthrough `POST /api/v1/sandboxes/{id}/playground` (server-side 127.0.0.1 listener URL — D-009 posture).
- PR #7: redacted request execution log — Flyway V2 `mock_request_log`, PostServeListener capture, header redaction (Authorization/Cookie/Idempotency-Key/Proxy-Authorization in; Set-Cookie out), 16 KB body cap with `truncated` flag, `GET .../requests` with matched filter + pagination.
- PR #8: full management UI — sandbox list (create/archive/status filter ACTIVE|ARCHIVED explicit, pagination), revision editor (match + response-header key/value editors, pointer-anchored validation with aria attributes, sandbox-scoped load guard, network-error normalization, invalid-body blocks save/publish, stable endpoint keys), request log (filter/pagination/Details column), playground. Server-side: RFC 6901 pointer conversion for schema errors, validate returns pointer records, default sandbox list = ACTIVE, SPA fallback `/sandboxes/**` → index.html (dev shell replaced by Vite build in image).

## Stack pins (ADR-0003; machine-readable lock: `apps/server/pom.xml`)
- Java 25 (Temurin 25.0.1 locally), Spring Boot 4.1.2, Spring AI 2.0.2 (`spring-ai-bom`; all modalities disabled via `spring.ai.model.*=none` — see deviations), WireMock 3.13.2 `wiremock-standalone` (embedded bean on 8081), Testcontainers 2.0.5 (BOM), PostgreSQL `postgres:18-alpine`.
- Web: Bun 1.4.2, Vite 8.3.8, React 19.3.1, Tailwind v4 (`@tailwindcss/vite`), TypeScript 5.9 (typescript-eslint does not support TS 7 yet), TanStack Router 1.170 + Query 5.107, shadcn-style primitives (hand-written registry sources).

## Verified artifacts
- `apps/server`: `./mvnw verify` → **Tests run: 25, Failures: 0** BUILD SUCCESS (2026-11-16; adds catch-all capture classification, invalid-slug 400, JSON content-type and fallback-metadata regressions).
- `apps/web`: `bun run lint && typecheck && test && build` all green — **36/36 tests** (2026-11-16; includes blur-commit key/value editing, /name + method error anchoring, navigation-race identity guards with held-request regressions).
- Listener envelope semantics: the 404 NO_MATCH envelope comes from a metadata-tagged, response-templated catch-all (fresh UUID requestId per response); archived/unpublished no-match hits log as `matched=false`.
- Phase 1 end-to-end (PRs #5–#7 sessions): publish via API → real HTTP on 8081 returns configured templated JSON (`Content-Type: application/json`); unmatched → 404 NO_MATCH; republish swaps without stub accumulation; archive removes all sandbox-tagged stubs; Authorization redacted in stored log; UI flow create→edit→validate→publish→playground→request-log exercised live in browser.

## Next exact actions
1. Merge PR #8 into `dev` after review; merge memory PR (`chore/100-p1-memory`).
2. Phase 2 kickoff: per-instance state machine (P2-01) — design state table + deterministic transitions before code.
3. At next image work: digest-pin the four base images (registry throttling blocked pinning earlier).

## Known risks
- `typescript-eslint` blocks TS 7 — web TS pinned to 5.9 until support lands.
- WireMock standalone shades its own Jetty; new dependencies could reintroduce classpath friction (P0-01 test fails fast if so).
- ADR-0005 WARN listener reads `server.address` from config (Boot 4 removed `WebServer.getAddress()`); container deployments bind `0.0.0.0` intentionally behind loopback-only host port mappings.
- WireMock republish is remove+add (sub-second window where no stub matches) — accepted single-node Phase 1; per-sandbox serialization planned if flapping observed. Fallback stubs are UUID-tagged and archive removes all sandbox stubs; the 404 NO_MATCH envelope now comes from a listener-level catch-all (priority 20000), not per-sandbox stubs.
- SPA fallback forwards only `/sandboxes/**`; adding new top-level client routes requires extending `SpaFallbackConfig`. Packaged jars contain exactly one `index.html` (Vite build); the test-classpath shell is test-scope only.
- Editor preserves but does not edit `scenarios`/`assumptions`/`warnings` (schema-supported; engine is Phase 2).
