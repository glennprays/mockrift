# Stable Project Memory (versioned source of truth)

## Mission
Mockrift is a self-hosted API simulation workbench. A backend team writes what a provider answers, presses Save, and the
mock is live: stateful resources, per-call and team-wide scenarios, signed webhooks, isolated test sessions, and an
optional agent that proposes changes and asks before it acts. Mock execution is deterministic and inspectable.

## Why it exists
Third-party sandboxes are flaky or missing, hand-written stubs do not keep state, async webhooks are hard to reproduce,
and logs hide the order of cause and effect. A developer should go: open a tab, write the response, Send, Save, call it
from a test, read Traffic, reset the session.

## Stack locked for baseline
- Frontend: React, TypeScript, Vite, Bun, Tailwind, TanStack Router + Query. Design tokens in `apps/web/src/styles/tokens/tokens.json`.
- Backend: Java 25 LTS (Temurin), Spring Boot 4.2.x, embedded WireMock 3.13.x (one catch-all filter), Spring AI 2.1.x, Maven. Pins in ADR-0003 and `apps/server/pom.xml`.
- Storage: PostgreSQL 18, Flyway. Mock state, revisions and durable webhook jobs live in the database.
- Architecture: modular monolith; management API (8080) and mock listener (8081) in one JVM; one app image, separate DB container.
- Monorepo; `main` stable releases, `dev` integration; short feature branches and Conventional Commits.
- Release: label-driven tags on `main`, GHCR image, GitHub Pages site at mockrift.glennprays.com (ADR-0019).

## Key invariants
- No LLM on the mock-serving request path. The agent works on the control plane only.
- Save is live: every save is a revision with a full snapshot compiled in the same transaction; a save that cannot compile changes nothing (ADR-0015).
- Agent proposals open as unsaved tabs and never save. Runtime actions wait for an explicit Allow unless Settings allows them; resetting shared data always asks (ADR-0016, ADR-0018).
- Records belong to a session (`Mockrift-Session`); sessions never see each other's data.
- A per-call scenario (`Mockrift-Scenario`) affects only that call; a for-everyone activation is explicit and visible.
- State change, call log and webhook event commit atomically.
- Webhook delivery is at-least-once: same `Mockrift-Event-Id`, new attempt id on redelivery. Hosts are default-deny; redirects are not followed.
- Claims, leases and idempotency hold across JVM processes, not only in memory.
- Long simulated delays never hold a database transaction open.
- The UI distinguishes what was planned from what was observed.

## Not yet decided
See `docs/decisions/OPEN_DECISIONS.md` (D-010 naming/trademark clearance before public launch).

## Documentation map
Current model: `README.md`, `docs/product/workbench-v2-items.md`, `docs/design/DESIGN.md`,
`docs/architecture/06-deployment-and-operations.md`, `docs/engineering/*`, `docs/delivery/02-release-checklist.md`,
ADRs in `docs/decisions/*`. User guides: `site/content/docs/*`. Pre-v2 documents: `docs/archive/` (historical only).

## Memory maintenance
Stable invariant changes require an ADR and an update here in the same PR. Current status belongs in `CURRENT_STATE.md`;
active work in `TASKS.md`; session notes in `SESSION_HANDOFF.md`. Never overwrite historical ADRs to hide earlier
decisions. Never record local machine paths, keys or provider routes in these files.
