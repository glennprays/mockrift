# Mockrift — OMP Project Kickoff Pack

**Product:** Mockrift — *Simulate the unexpected.*  
**Status:** Planning baseline, not an implemented product.  
**Target:** Open-source, self-hosted, AI-assisted API simulation and integration testing platform.  
**Stack:** Java/Spring Boot + embedded WireMock + Spring AI, PostgreSQL; React/TypeScript/Vite + Bun; single application image + separate PostgreSQL.  
**Delivery:** Modular monolith, monorepo, development-first Docker Compose.

## Start here (human or OMP agent)
1. Read `AGENTS.md`, `.agent/PROJECT_MEMORY.md`, and `.agent/CURRENT_STATE.md` **before making any edits**.
2. Read `docs/product/01-product-brief.md`, `docs/product/02-mvp-requirements.md`, `docs/architecture/01-system-design.md`, and `docs/delivery/01-phased-roadmap.md`.
3. Read `docs/engineering/01-git-and-branching.md` and `docs/engineering/02-quality-and-coding.md`.
4. Resolve blocking decisions in `docs/decisions/OPEN_DECISIONS.md`; do not quietly invent final product choices.
5. Work on a small feature branch from `dev`; write tests; commit each coherent increment using Conventional Commits; open a PR into `dev`.
6. Update `.agent/CURRENT_STATE.md`, `.agent/TASKS.md`, and `.agent/SESSION_HANDOFF.md` at the end of **every** session.

## Included documents
- Product: problem, audience, workflow, prioritized MVP, acceptance criteria, AI behavior.
- Architecture: control/data planes, design boundaries, persistence and event model, API contracts, security, edge cases, observability, deployment.
- Design: visual tokens, layout, interaction, accessibility and no-slop standards.
- Delivery: phases, dependencies, gates, decision records, release checklist.
- Agent memory: stable policy, context entry points, ADRs, handoff and task ledgers.
- Git: Conventional Commits, incremental commits, main/dev promotion, PR workflows.
- Scaffold: proposed source tree plus starter Compose/Dockerfile and OpenAPI contract (illustrative, not guaranteed runnable until Phase 0 scaffolding).

## Scope guardrails
Do **not** build a generic workflow automation engine, hosted multi-tenancy, a node-canvas editor, a custom LLM runtime, GraphQL/gRPC, or enterprise SSO during MVP. Do not claim exact-once delivery. Do not call an LLM in the HTTP mock serving path. Do not expose callback-to-arbitrary-URL behavior on a public deployment.

## Definition of an MVP demo
From a prompt or a manual editor: create a payment API with `POST /transfers` and `GET /transfers/{id}`; publish it; get a 202 PROCESSING response; observe transition to SUCCESS after 10 seconds; receive signed webhook; simulate client timeout and duplicate delivery; inspect the correlated event timeline; reset and repeat; survive a controlled restart with persisted callbacks. Tests prove the behavior.
