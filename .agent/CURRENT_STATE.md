# Current State — update every session

Last verified: 2026-11-14. Phase 0 complete except P0-04 (CI deferred to Phase 4 by decision; local documented gates are the replacement).

## Branch/release
- `main` @ b1791e0 (untouched — dev→main promotion is the Phase 4 release flow), `dev` integration @ 9f0b4a4 (merge of PR #2).
- Ruleset `protect-main-dev` (id 27218183) active on `main` + `dev`: PR required (0 approvals, thread resolution), no force-push, no deletion; no required status checks (free-plan rulesets; CI deferred to Phase 4).
- Latest tagged release: none. Current phase: Phase 0 done; Phase 1 next.

## Stack pins (ADR-0003; machine-readable lock: `apps/server/pom.xml`)
- Java 25 (Temurin 25.0.1 locally), Spring Boot 4.1.2, Spring AI 2.0.2 (`spring-ai-bom`; all modalities disabled via `spring.ai.model.*=none` — see deviations), WireMock 3.13.2 `wiremock-standalone` (embedded bean on 8081), Testcontainers 2.0.5 (BOM), PostgreSQL `postgres:18-alpine`.
- Web: Bun 1.4.2, Vite 8.3.8, React 19.3.1, Tailwind v4 (`@tailwindcss/vite`), TypeScript 5.9 (typescript-eslint does not support TS 7 yet), TanStack Router 1.170 + Query 5.107, shadcn-style primitives (hand-written registry sources).

## Verified artifacts
- `apps/server`: Boot 4.1.2 + WireMock 3.13.2 standalone + Spring AI 2.0.2 + PostgreSQL 18 coexistence proven by `MockriftApplicationTests` — `./mvnw verify` → `Tests run: 5, Failures: 0, Errors: 0` BUILD SUCCESS (P0-01 evidence, PR #2).
- `apps/web`: health card (loading/UP/DOWN states, 5s polling), `bun run lint && typecheck && test && build` all green (3/3 tests, `dist/` produced).
- One-command startup verified end-to-end (`cp .env.example .env` + `make up`): `{"status":"UP"}` on `/api/v1/health`, actuator `db: UP`, mock listener `/s/__health` 200 + `/s/unknown` 404, UI badge UP in browser (headless screenshot), `docker compose restart mockrift` → UP, `make down` retains volume.
- Infra facts learned at implementation: postgres:18-alpine requires the volume mounted at `/var/lib/postgresql` (not `/data`); runtime image user is uid/gid 1001 (base ships GID 1000); Boot 4 moved `WebServerInitializedEvent` to `org.springframework.boot.web.server.context` and dropped `WebServer.getAddress()` + `TestRestTemplate`; Testcontainers 2.x renamed artifacts (`testcontainers-postgresql`, `testcontainers-junit-jupiter`) and canonicalized `org.testcontainers.postgresql`; the Spring AI OpenAI starter requires disabling every modality (`chat`, `embedding`, `image`, `moderation`, `audio.speech`, `audio.transcription` = `none`) or the audio-speech autoconfig fails on missing credentials.

## Next exact actions
1. P1-01 sandbox CRUD + draft/published revisions (first real Flyway migration lands here).
2. P1-02 mock routing/response on the embedded WireMock listener.
3. At next image work: digest-pin the four base images (registry throttling blocked pinning this session).

## Known risks
- `typescript-eslint` blocks TS 7 — web TS pinned to 5.9 until support lands.
- WireMock standalone shades its own Jetty; new dependencies could reintroduce classpath friction (P0-01 test fails fast if so).
- ADR-0005 WARN listener reads `server.address` from config (Boot 4 removed `WebServer.getAddress()`); container deployments bind `0.0.0.0` intentionally behind loopback-only host port mappings.
