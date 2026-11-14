# Session Handoff — overwrite only after completing a session

## Session
Date/time: 2026-11-14 00:10–01:00 (+07). Agent: Main (omp). Branches: `docs/000-import-kickoff-pack` (PR #1), `feat/000-phase0-scaffold` (PR #2), `chore/000-phase0-memory` (PR #3), all merged into `dev` as merge commits.

## Objective and scope
Phase 0: resolve blocking decisions, verify Java/Boot/Spring AI/WireMock compatibility, protect main/dev, scaffold monorepo (server + web + Compose), one-command startup serving UI + health + mock listener. CI explicitly deferred to Phase 4 (user decision); local documented gates replace it. No future-phase functionality.

## Actions taken / evidence
1. Branches: `dev` created from `main`@b1791e0 and pushed. Ruleset `protect-main-dev` (id 27218183) created via `POST /repos/glennprays/mockrift/rulesets` (free-plan rulesets work; first attempt 422 on minimal pull_request params — full parameter set accepted): PR required with thread resolution, `non_fast_forward`, `deletion`, enforced on `~DEFAULT_BRANCH` + `refs/heads/dev`.
2. PR #1 (docs/000-import-kickoff-pack, 14 Conventional Commits): pack imported verbatim (commits 2–11), Apache-2.0 LICENSE (SPDX canonical text), new ADR-0003 (version matrix + standalone-WireMock/Jetty rationale), ADR-0004 (license), ADR-0005 (local-only + WARN + auth deferral), ADR-0001/0002 → Accepted pending/with P0-01 evidence, OPEN_DECISIONS D-001/002/003/004/007 resolved with ADR links (D-005/006/008/009/010 open), roadmap Phase 0 gate re-worded for local verification, P0-04 re-scoped to Phase 4, README replaced. `MANIFEST.sha256`/`.DS_Store` intentionally not imported.
3. PR #2 (feat/000-phase0-scaffold, 13 commits): server + web + infra as described in CURRENT_STATE; all P0-01/P0-03 gates run green before merge.
4. PR #3 (chore/000-phase0-memory): this ledger update.

## File changes
See PR #1 and PR #2 diffs; summary in `.agent/CURRENT_STATE.md` "Verified artifacts".

## Tests (exact commands and result)
- `cd apps/server && ./mvnw verify` → `Tests run: 5, Failures: 0, Errors: 0, Skipped: 0` / `BUILD SUCCESS` (Testcontainers `postgres:18-alpine`; asserts context load, `/api/v1/health` 200 UP, actuator `db: UP`, WireMock 200/404, Spring AI on classpath with no ChatModel bean).
- `make test-web` (= `bun run lint && typecheck && test && build`) → lint 0 errors (2 fast-refresh warnings), tsc clean, `Tests 3 passed`, vite build `dist/` produced.
- `cp .env.example .env` (strong password) + `make up` → `curl :8080/api/v1/health` `{"status":"UP"}`; `curl :8080/actuator/health` contains `"db":{"status":"UP"}`; `curl :8081/s/__health` `200 {"listener":"mockrift"}`; `curl :8081/s/unknown` `404`; browser (headless) at `http://localhost:8080` shows health card with green UP badge (screenshot captured, not committed); `docker compose restart mockrift` → UP again; `make down` → volume `mockrift_pgdata` retained.
- Not run: digest pinning verification (Docker Hub throttling), any CI workflow (deferred).

## Decisions / ADRs
- ADR-0003 Accepted: Java 25 / Boot 4.1.2 / Spring AI 2.0.2 / WireMock 3.13.2 standalone embedded; 4.0.0-beta and 2.1.0-RC rejected; `wiremock-spring-boot` rejected (test-scope, Jetty-12 friction #137).
- ADR-0004 Accepted: Apache-2.0.
- ADR-0005 Accepted: loopback defaults, non-loopback WARN, auth deferred to P4-02.
- Plan deviations recorded in CURRENT_STATE (Spring AI all-modality disable, Boot 4 API moves, TC 2.x renames, pg18 volume layout, uid 1001, root compose.yaml instead of infra/compose include).

## Risks and unresolved questions
See CURRENT_STATE "Known risks" (TS7 lint support, shaded-Jetty drift, digest pinning).

## Next agent's first 3 steps
1. Read `AGENTS.md`, `.agent/PROJECT_MEMORY.md`, `.agent/CURRENT_STATE.md`, ADR-0003.
2. `make test-server` and `make test-web` to confirm local green on your machine.
3. Start P1-01 (sandbox CRUD + revisions) on a feature branch from fresh `dev`; first Flyway migration belongs to that slice.
