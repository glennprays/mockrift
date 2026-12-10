# Mockrift — AI-assisted API simulation and integration testing

**Product:** Mockrift — *Simulate the unexpected.*  
**Status:** Workbench v2 (brief v2): open a tab, write what the provider answers, Send, Save, and it is live. Planning docs under `docs/`.  
**Target:** Open-source, self-hosted, AI-assisted API simulation and integration testing platform.  
**Stack:** Java 25 / Spring Boot 4.1.2 + embedded WireMock 3.13.2 + Spring AI 2.0.2, PostgreSQL; React/TypeScript/Vite + Bun; single application image + separate PostgreSQL.  
**Delivery:** Modular monolith, monorepo, development-first Docker Compose.

## Getting started (one command)

Prerequisites: Docker, Make. Ports 8080 (app + UI) and 8081 (mock listener) must be free on loopback.

```bash
cp .env.example .env          # then set POSTGRES_PASSWORD and MOCKRIFT_ADMIN_TOKEN (openssl rand -hex 32)
make up                       # builds the image and starts postgres + mockrift
```

Then:

- UI: <http://localhost:8080> (sign in with the team password; with none set, the workbench opens directly)
- App health: `curl http://localhost:8080/api/v1/health` → `{"status":"UP"}`
- Deep health (includes DB): `curl http://localhost:8080/actuator/health` → contains `"db":{"status":"UP"}`
- Mock listener: `curl http://localhost:8081/s/__health` → `{"listener":"mockrift"}` (unknown paths 404)
- The mock listener serves only `/s/...`; WireMock's `/__admin` API is disabled (every `/__admin` route answers 401) and no request journal is kept.
- Agent (optional): open **Settings** (<http://localhost:8080/settings>), add a provider (OpenAI-compatible, OpenAI, Anthropic or Google) with your own key and pick a model. Keys are encrypted with a server key that is generated on first start and kept in the data volume (ADR-0012); they are never shown again. The agent reads a mock and proposes changes as unsaved tabs; runtime actions wait for your approval (ADR-0016). Everything else works without a provider.
- Teardown (keeps the data volume): `make down`

Ports bind to `127.0.0.1` only. The container binds `0.0.0.0` internally, so `MOCKRIFT_ADMIN_TOKEN` is **required** for `make up`: with it blank the server refuses to start. `curl` calls to `/api/v1/...` (except `/api/v1/health`) need `-H "Authorization: Bearer $MOCKRIFT_ADMIN_TOKEN"`. To expose ports beyond loopback (not recommended), edit the `ports:` mappings in `compose.yaml`; the app logs a WARN on non-loopback binds (ADR-0005).

## Limits

- Management access is a team password with a display name (httpOnly session cookie, CSRF protection), API tokens for CI (shown once, stored hashed) and an optional admin token (ADR-0011). A tokenless, passwordless start is allowed only on loopback. `GET /api/v1/health` and `GET /actuator/health` are public.
- The mock listener (port 8081) is a separate data plane. A mock can require an access key (`Mockrift-Key`, off by default); network access is limited by whoever runs the server. WireMock's `/__admin` API is unconditionally rejected with 401.
- Callback delivery is default-deny (`MOCKRIFT_CALLBACKS_ALLOWED_HOSTS`), at-least-once (receivers must deduplicate), does not follow redirects, and checks the address actually dialed.
- AI base-URL validation is resolve-then-connect, leaving a DNS-rebinding window. Model listing, URL import and webhook delivery do not follow redirects.
- Call-log headers are redacted (Authorization, Cookie, Idempotency-Key and the access key never reach the log) and bodies are capped at 16 KiB; calls and state changes older than `MOCKRIFT_REQUEST_LOG_RETENTION` (default 7d) are purged in bounded batches.
- Management API requests are capped at 5 MiB (`MOCKRIFT_MAX_BODY_BYTES`; oversized bodies get 413 `PAYLOAD_TOO_LARGE`) and mock-listener requests with a declared Content-Length at 1 MiB (`MOCKRIFT_LISTENER_MAX_BODY_BYTES`); chunked mock-listener requests without a Content-Length are not pre-checked.
- There is no publish step: Save is live. Every save is a revision with a full snapshot, compiled in the same transaction; a save that cannot compile changes nothing.
- Public/hosted multi-tenant deployment is not supported.
- `make golden` is a local-only smoke test (it uses a fixed non-secret token); it is not run in CI.
- The CI API addresses a mock by its address: `/api/v1/mocks/by-slug/{slug}/sessions/{key}/{reset,records,calls,deliveries/wait}` and `/export?format=postman|openapi`. Send `Authorization: Bearer <token>`.

## Local development without Docker

Prerequisites: JDK 25, Bun 1.4, a local PostgreSQL on `localhost:5432` (or Docker for postgres only).

```bash
# terminal 1 — UI dev server (proxies /api to :8080)
cd apps/web && bun install && bun run dev

# terminal 2 — server
cd apps/server && ./mvnw spring-boot:run
```

## Verification

`.github/workflows/ci.yml` runs the server, web and secret-scan gates on pull requests and on `dev`/`main` pushes. The equivalent local commands:

```bash
make test-server   # server suite incl. Testcontainers PostgreSQL
make test-web      # API contract check + contrast check + lint + typecheck + vitest + production build
```

`make golden` (end-to-end Docker smoke) remains local-only and is not run in CI.

## Start here (human or OMP agent)
1. Read `AGENTS.md`, `.agent/PROJECT_MEMORY.md`, and `.agent/CURRENT_STATE.md` **before making any edits**.
2. Read `docs/product/01-product-brief.md`, `docs/product/02-mvp-requirements.md`, `docs/architecture/01-system-design.md`, and `docs/delivery/01-phased-roadmap.md`.
3. Read `docs/engineering/01-git-and-branching.md` and `docs/engineering/02-quality-and-coding.md`.
4. Resolve blocking decisions in `docs/decisions/OPEN_DECISIONS.md`; do not quietly invent final product choices.
5. Work on a small feature branch from `dev`; write tests; commit each coherent increment using Conventional Commits; open a PR into `dev`.
6. Update `.agent/CURRENT_STATE.md`, `.agent/TASKS.md`, and `.agent/SESSION_HANDOFF.md` at the end of **every** session.

## Included documents (this repo)
- Product: problem, audience, workflow, prioritized MVP, acceptance criteria, AI behavior — `docs/product/`.
- Architecture: control/data planes, design boundaries, persistence and event model, API contracts, security, edge cases, observability, deployment — `docs/architecture/`.
- Design: visual tokens, layout, interaction, accessibility and no-slop standards — `docs/design/`.
- Delivery: phases, dependencies, gates, decision records, release checklist — `docs/delivery/`.
- Decisions: ADRs and open decisions — `docs/decisions/`.
- Contracts: management API OpenAPI and scenario schema — `contracts/`.
- Agent memory: stable policy, context entry points, ADRs, handoff and task ledgers — `.agent/`, `AGENTS.md`, `docs/agents/`.
- Git: Conventional Commits, incremental commits, main/dev promotion, PR workflows — `docs/engineering/`.

## Scope guardrails
Do **not** build a generic workflow automation engine, hosted multi-tenancy, a node-canvas editor, a custom LLM runtime, GraphQL/gRPC, or enterprise SSO during MVP. Do not claim exact-once delivery. Do not call an LLM in the HTTP mock serving path. Do not expose callback-to-arbitrary-URL behavior on a public deployment.

## Definition of an MVP demo
Start from the **Payment transfer** template (or press New, type `POST /transfers`, write a response, Send, Save into a new mock); call it with `Mockrift-Session: my-test`; get a 201 PROCESSING record; watch it become SUCCESS after 10 seconds; receive a signed webhook with a stable event id; add `Mockrift-Scenario: insufficient-balance` to one call and get the 402 while an unmodified call gets 201; see everything in Traffic; reset the session from CI; survive a controlled restart with persisted state changes and webhooks. Tests prove the behavior (`make golden` runs it end to end).
