# Session Handoff — overwrite only after completing a session

## Session
Date: 2026-12-03. Agent: Main (omp). Plan: "P2-01: per-instance state machine" (Step 0 merges → PR A server → PR B web).

## Objective and scope
Land PRs #9/#10, then deliver P2-01: entities with timed transitions, per-request instances on the listener, background worker, instances API; editor + Instances tab in PR B. Idempotency-Key handling is out of scope (follow-up plan).

## Actions taken / evidence
1. Docker Desktop backend was unresponsive (`docker version` timed out; `/_ping` on the socket timed out); with the user's approval the stale `com.docker.*` processes were killed and Docker restarted → `docker version` 28.3.0.
2. Step 0: `gh pr merge 9 --merge` (3b77b96); `gh pr edit 10 --base dev` → MERGEABLE/CLEAN; `gh pr merge 10 --merge --delete-branch` (725e4bb); `fix/104-p1-closeout` deleted locally and on origin. Baseline on 725e4bb: `./mvnw verify` 28/28, `make test-web` 36/36.
3. PR #11 `feat/106-p2-instance-state` → `dev` (open, not merged), commits A1–A9 (see PR body). Each step ended with `./mvnw verify` green: 29 → 29 → 33 → 48 → 48 → 48 → 48 → 60 → 61.
   - A1 test-first: `mockListenerRejectsWireMockAdminApi` red (`expected: 401 but was: 200`) before the config change.
   - A5: the V3 statements the plan had not run (`instance_count`, `reserveInstance`, `cancelForRun`, claim without run join) were executed on `postgres:18-alpine` before the repositories were written; all behaved as planned (fallback not needed).
   - A8: first run was green but logged `transition worker tick failed` from cached contexts whose container had stopped; fixed by `@DirtiesContext` on `MockriftServingTests` (the only class running the real worker) and `mockrift.simulation.worker.enabled=false` in the other three cached contexts → 0 tick failures.
4. Gates after the last PR A code change: `cd apps/server && ./mvnw verify` → **Tests run: 61, Failures: 0, Errors: 0**, BUILD SUCCESS; `make test-web` → check:api 0, lint 0 errors (2 pre-existing warnings), typecheck 0, **36/36**, build exit 0.
5. Manual e2e on `make up` with `examples/payment-provider/scenario.json` (slug `pay-e2e`): POST → PROCESSING; +11 s → SUCCESS; 8081 `/__admin/mappings` → 401; T2 created, `make down`, 12 s, `make up` → T1 and T2 both SUCCESS, `/instances` total 2, run.revision 1; T2 `updatedAt` (07:28:33.858Z) is after the app start (07:28:33Z), so the overdue transition committed after restart.

## Not done here (explicit)
- PR #11 not merged (left for review).
- Idempotency-Key handling (next plan), P2-02, P2-03.
- No CI workflows (P0-04 deferred to Phase 4).

## Risks and unresolved questions
See CURRENT_STATE "Known risks".
