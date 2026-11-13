# Stable Project Memory — versioned source of truth

## Mission
Mockrift lets backend engineers create **repeatable, stateful, fault-aware API sandboxes** from manual definitions, OpenAPI, and AI-assisted drafts. A mock's execution is deterministic and inspectable. Product category: *AI-assisted API simulation and integration testing*.

## Why it exists
Third-party APIs may be unavailable or flaky, hand-coded mocks are costly, async callbacks and polling are hard to reproduce, and logs obscure causal sequences. A developer should create sandbox -> configure -> simulate -> inspect -> repeat.

## Stack locked for baseline
- Frontend: React, TypeScript, Vite, Bun, Tailwind, shadcn/ui/Radix, TanStack Router + Query, Monaco.
- Backend: Java 25 LTS (Temurin), Spring Boot 4.1.2, embedded WireMock 3.13.2 (wiremock-standalone), Spring AI 2.0.2 (`spring-ai-bom`, disabled in Phase 0 via `spring.ai.model.chat=none`), Maven — pins verified and locked in `docs/decisions/ADR-0003-phase-0-version-matrix.md`.
- Storage: PostgreSQL, Flyway; keep mock state and durable deliveries in DB.
- Architecture: modular monolith; logical separate management/API and mock request listeners; one app image containing built UI, separate DB container.
- Monorepo, branch `main` stable releases, `dev` integration; short feature branches and Conventional Commits.

## Key invariants
- AI never runs on the live mock-serving request path.
- Generated definitions are drafts until schema + semantic validation and explicit publish.
- Scenarios have immutable published versions; runs reference exact versions and seed/clock settings.
- A scenario instance is keyed per sandbox/run/business entity; no accidental cross-transaction global state.
- State update + outbox event insertion + audit event insertion commit atomically.
- Webhook delivery is at-least-once; same logical event ID, different attempt IDs on redelivery.
- Claim/lease and idempotency must hold across multiple JVM processes, not only `synchronized`.
- Long simulated response delays must not hold DB transactions open.
- Callback targets require SSRF controls, redirects revalidation and allowlisting in local/private MVP.
- User-facing execution evidence must distinguish simulated planned steps from actual observed events.

## Not yet decided
See `docs/decisions/OPEN_DECISIONS.md`. Version matrix, publishing URL strategy, provider secret UX, license, public-vs-private deployment policy require validation.

## Documentation map
Product: `docs/product/*`; architecture: `docs/architecture/*`; design: `docs/design/*`; engineering: `docs/engineering/*`; phased execution: `docs/delivery/*`; ADRs: `docs/decisions/*`.

## Memory maintenance
Stable invariant changes require ADR + update here in same PR. Current status belongs in `CURRENT_STATE.md`; active work in `TASKS.md`; ephemeral session notes in `SESSION_HANDOFF.md`. Never overwrite historical ADRs to hide earlier decisions.
