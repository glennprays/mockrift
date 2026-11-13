# Overall Plan — Milestones, Dependencies and Gates

**Strategy:** vertical slices with runnable demonstrations, not months of scaffolding. Each milestone can be shown and tested independently. All time estimates are intentionally omitted; complexity differs by agent/team. Keep MVP scope disciplined.

## Phase 0 — Foundation
- Finalize blocking decisions, verify compatibility of Java/Spring Boot/Spring AI/WireMock, choose OSS license.
- Initialize main/dev protected branches, monorepo, Maven and Bun apps, Compose with health checks, docs/ADRs. (CI workflows deferred to Phase 4 hardening; quality gates verified locally with documented commands.)
- Gate: one-command startup serves UI and health endpoint, documented local verification commands run green, container builds with no secrets.

## Phase 1 — Functional mock service
- Sandbox CRUD, draft/published revisions, request matching, response templating with safeguards, delay, basic dashboard editor, request logs.
- Gate: user configures GET/POST endpoint manually and an external client obtains expected response; unmatched and invalid routes tested.

## Phase 2 — Reality simulation
- Per-instance state machine, scheduled transitions, outbox/worker leases, retry and callback HMAC, timeout+duplicate scenarios, run reset, execution inspector.
- Gate: payment example passes and survives app restart; concurrency tests ensure one logical event and proper at-least-once delivery behavior.

## Phase 3 — AI assistance
- Spring AI provider abstraction, BYOK/private consent, prompt-to-draft typed output, semantic validation, change diff/review, publish; subset OpenAPI importer.
- Gate: AI produces a valid editable draft for golden prompt; no AI required for mock requests; malicious/incomplete output fails safely.

## Phase 4 — MVP release
- End-to-end workflow, keyboard/mobile usability, SSRF/callback restrictions, secret redaction, quotas, docs, examples, Docker image, migration and upgrade notes, benchmarks with honest environment.
- Gate: release checklist fully documented, QA demo rerunnable, main tagged and immutable image published after approval.

## Deferred V1
AI edge-case generation; diagnosis grounded in trace evidence; CLI/CI testing; advanced assertions; quotas and health metrics; API contract coverage reports; scenario fixture sharing.

## Deferred V2
Documentation-to-sandbox PDF/HTML ingestion, rich team workspaces, multi-tenant hosted platform, agentic integration test planning, advanced protocol support, independent mock runtime scale-out.

## Required proof per phase
README demo commands + test commands + screenshots/trace (real only) + known limitations + reviewed PR. Save decisions in ADR. Update `.agent/CURRENT_STATE.md` and `.agent/TASKS.md`.

## Delivery sequence across agents
Architecture/code agent -> backend working path -> UI implementation from actual API contract -> QA/concurrency/security agent -> design review. Avoid concurrent editing of same files without ownership. Agents don't invent status; merge only through PR targeting dev.
