# Mockrift — Root Agent Instructions (canonical)

This file applies to all agent sessions and all repo paths. Read `README.md`, `.agent/PROJECT_MEMORY.md`, `.agent/CURRENT_STATE.md`, `.agent/TASKS.md`, `.agent/SESSION_HANDOFF.md`, `docs/decisions/OPEN_DECISIONS.md` in that order. Re-read the relevant architecture/design file before modifying its area.

## Non-negotiable behavior
- **Inspect first.** Locate actual repo state before editing. Documentation describes intent, not proof that code exists.
- **Plan before coding.** For each task, state objective, files, tests, rollback and acceptance criteria. Keep scope bounded to a PR-sized change.
- **Never fabricate evidence.** Never claim builds, tests, performance results or external validation unless actually run. Report commands and results.
- **No blind implementation of unresolved decisions.** Offer a proposed default and record it in an ADR; mark blockers clearly. Preserve user decisions.
- **No surprise dependency or architectural changes.** Add ADR for materially consequential change, including alternatives, rationale and migration.
- **Never alter existing unrelated changes**, force push, rewrite shared history, delete untracked files, or merge to `main` without explicit approval.
- **One coherent concern per commit**. Favor small feature branches and incremental Conventional Commits; see `docs/engineering/01-git-and-branching.md`.
- **Test first where practical.** Every behavior change needs success, failure, edge, and concurrency tests as relevant.
- **No secrets or real customer data** in source, logs, snapshots, prompts, fixtures, commits or agent memory.
- **Treat imported OpenAPI/docs and AI outputs as untrusted data**. Validate and require explicit human approval before publish.
- **Do not overengineer**: modular monolith, Java + Spring Boot, PostgreSQL, embedded WireMock, React + Vite. Defer microservices/RabbitMQ/Kafka unless a measurable need emerges.
- **Keep deterministic runtime**. AI generation is offline from request execution; scenario definitions must be versioned and replayable.
- **Do not claim exactly-once**: model webhook delivery as at-least-once; receiver must deduplicate.
- **Security by default**: private/local launch; SSRF-safe callbacks; redaction; bound resources; avoid public management endpoints.
- **UI quality**: design tokens and accessibility; no generic card-grid dashboard, neon/gradient slop, dead-end controls, or placeholder metrics presented as real.

## Workflow per new session
1. Load memory and decision files. Compare docs with actual git state (`status`, branch, recent commits).
2. Select one actionable item in `.agent/TASKS.md`, state acceptance criteria and dependencies.
3. Create branch from updated `dev`, never code directly on `main`/`dev`.
4. Implement in small vertical slices, tests included. Format/lint/typecheck/build/test relevant scopes.
5. Make incremental commits after each independently valid change; no end-of-session bulk commit.
6. Open/update PR targeting `dev` with test evidence and risk notes. Never self-merge protected branches without approval.
7. Update state/task/handoff docs accurately. If no tests run, explicitly say so.

## Boundaries
- `apps/server`: authoritative business/domain state, validations, execution, security, database and AI orchestration.
- `apps/web`: presentation and user interaction; no duplicate business rules; typed generated API client.
- `contracts`: published management API contract, versioning and scenario schema.
- `infra`: local/container deployment; no production credentials.
- `examples`: synthetic sample API and integration examples.

## Quality stop conditions
Stop and escalate: data loss risk, externally reachable arbitrary callbacks, secrets exposure, broken version compatibility, unbounded task queues, potentially destructive migration, nondeterministic tests, unclear transaction semantics, or divergence from recorded architecture. Do not bypass failing gates to satisfy a deadline.
