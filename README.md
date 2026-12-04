# Mockrift — AI-assisted API simulation and integration testing

**Product:** Mockrift — *Simulate the unexpected.*  
**Status:** Phase 0 foundation scaffolded (health path + one-command startup). Planning docs under `docs/`.  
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

- UI: <http://localhost:8080> (health card should show an **UP** badge)
- App health: `curl http://localhost:8080/api/v1/health` → `{"status":"UP"}`
- Deep health (includes DB): `curl http://localhost:8080/actuator/health` → contains `"db":{"status":"UP"}`
- Mock listener: `curl http://localhost:8081/s/__health` → `{"listener":"mockrift"}` (unknown paths 404)
- The mock listener serves only `/s/...`; WireMock's `/__admin` API is disabled (every `/__admin` route answers 401) and no request journal is kept.
- AI drafts (optional): set `MOCKRIFT_SECRET_KEY` in `.env` (`openssl rand -base64 32`), restart, then open **Settings** (<http://localhost:8080/settings>) to enter your OpenAI-compatible base URL, API key and model. The key is encrypted in the database and never shown again; without the master key AI is disabled and everything else works (ADR-0010).
- Teardown (keeps the data volume): `make down`

Ports bind to `127.0.0.1` only. The container binds `0.0.0.0` internally, so `MOCKRIFT_ADMIN_TOKEN` is **required** for `make up`: with it blank the server refuses to start. Enter the same token under **Settings → Admin token** in the UI; `curl` calls to `/api/v1/...` (except `/api/v1/health`) need `-H "Authorization: Bearer $MOCKRIFT_ADMIN_TOKEN"`. To expose ports beyond loopback (not recommended), edit the `ports:` mappings in `compose.yaml`; the app logs a WARN on non-loopback binds (ADR-0005).

## Limits

- Management auth is optional for loopback development (no token, `server.address` loopback) and required for any non-loopback bind: a tokenless non-loopback start fails. When `MOCKRIFT_ADMIN_TOKEN` is set it is required on every `/api` and `/actuator` request, even on loopback, except `GET /api/v1/health` and `GET /actuator/health`. It is one static bearer token: no users, sessions or CSRF system.
- The mock listener (port 8081) is a separate, unauthenticated data plane; WireMock's `/__admin` API is unconditionally rejected with 401.
- Callback delivery is default-deny (`MOCKRIFT_CALLBACKS_ALLOWED_HOSTS`), at-least-once (receivers must deduplicate), does not follow redirects, and checks the address actually dialed.
- AI chat uses Spring AI's OpenAI OkHttp client whose redirect policy this application does not control, and AI base-URL validation is resolve-then-connect, leaving a DNS-rebinding window. Model listing and callbacks do not follow redirects.
- Request-log headers are redacted and bodies are capped at 16 KiB; entries older than `MOCKRIFT_REQUEST_LOG_RETENTION` (default 7d) are purged in bounded batches while the simulation worker is enabled.
- Management API requests are capped at 5 MiB (`MOCKRIFT_MAX_BODY_BYTES`; oversized bodies get 413 `PAYLOAD_TOO_LARGE`) and mock-listener requests with a declared Content-Length at 1 MiB (`MOCKRIFT_LISTENER_MAX_BODY_BYTES`); chunked mock-listener requests without a Content-Length are not pre-checked.
- Republishing on a single node has a short remove/add window.
- Public/hosted multi-tenant deployment is not supported.
- `make golden` is a local-only smoke test (it uses a fixed non-secret token); it is not run in CI.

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
make test-server   # Boot integration test incl. Testcontainers PostgreSQL (P0-01 evidence)
make test-web      # API contract check + lint + typecheck + vitest + production build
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
From a prompt or a manual editor: create a payment API with `POST /transfers` and `GET /transfers/{id}`; publish it; get a 202 PROCESSING response; observe transition to SUCCESS after 10 seconds; receive signed webhook; simulate client timeout and duplicate delivery; inspect the correlated event timeline; reset and repeat; survive a controlled restart with persisted callbacks. Tests prove the behavior.
