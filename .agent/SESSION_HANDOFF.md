# Session Handoff — overwrite only after completing a session

## Session
Date: 2026-12-03. Agent: Main (omp). Plan: "P2-01: per-instance state machine" (Step 0 merges → PR #11 server → PR #12 web).

## Objective and scope
Land PRs #9/#10, then deliver P2-01: entities with timed transitions, per-request instances on the listener, background worker, instances API; editor + Instances tab in PR B. Idempotency-Key handling is out of scope (follow-up plan).

## Actions taken / evidence
1. Docker Desktop backend was unresponsive (`docker version` timed out; `/_ping` on the socket timed out); with the user's approval the stale `com.docker.*` processes were killed and Docker restarted → `docker version` 28.3.0.
2. Step 0: `gh pr merge 9 --merge` (3b77b96); `gh pr edit 10 --base dev` → MERGEABLE/CLEAN; `gh pr merge 10 --merge --delete-branch` (725e4bb); `fix/104-p1-closeout` deleted locally and on origin. Baseline on 725e4bb: `./mvnw verify` 28/28, `make test-web` 36/36.
3. PR #11 `feat/106-p2-instance-state` → `dev`, commits A1–A9 (see PR body). Each step ended with `./mvnw verify` green: 29 → 29 → 33 → 48 → 48 → 48 → 48 → 60 → 61.
   - A1 test-first: `mockListenerRejectsWireMockAdminApi` red (`expected: 401 but was: 200`) before the config change.
   - A5: the V3 statements the plan had not run (`instance_count`, `reserveInstance`, `cancelForRun`, claim without run join) were executed on `postgres:18-alpine` before the repositories were written; all behaved as planned (fallback not needed).
   - A8: first run was green but logged `transition worker tick failed` from cached contexts whose container had stopped; fixed by `@DirtiesContext` on `MockriftServingTests` (the only class running the real worker) and `mockrift.simulation.worker.enabled=false` in the other three cached contexts → 0 tick failures.
4. Gates after the last PR A code change: `cd apps/server && ./mvnw verify` → **Tests run: 61, Failures: 0, Errors: 0**, BUILD SUCCESS; `make test-web` → check:api 0, lint 0 errors (2 pre-existing warnings), typecheck 0, **36/36**, build exit 0.
5. Manual e2e on `make up` with `examples/payment-provider/scenario.json` (slug `pay-e2e`): POST → PROCESSING; +11 s → SUCCESS; 8081 `/__admin/mappings` → 401; T2 created, `make down`, 12 s, `make up` → T1 and T2 both SUCCESS, `/instances` total 2, run.revision 1; T2 `updatedAt` (07:28:33.858Z) is after the app start (07:28:33Z), so the overdue transition committed after restart.

6. PR #12 `feat/107-p2-state-ui` (opened stacked on `feat/106-p2-instance-state`), commits B1–B3:
   - B1 test-first: `preserves entities, schema version and unknown fields on save` red (`expected '0.2' to be '0.3'`) before the editor change, green after.
   - B2: EntitiesEditor + endpoint State binding; 4 tests. B3: Instances tab; 4 tests.
   - `make test-web` after each commit: 37 → 41 → **45/45**, check:api 0, lint 0 errors (2 pre-existing warnings), typecheck 0, build exit 0.
7. Browser check (headless Chromium against `make up` with the rebuilt image; the first `make up` built the image but left the old container running, so `docker compose up -d --force-recreate mockrift` was needed): new sandbox `ui-state-check`, Add entity, POST /transfers = Create instance, GET /transfers/{id} = Read instance, Validate → "Definition is valid.", Publish → "Revision published.", Playground POST → 202 PROCESSING, Instances tab PROCESSING with "SUCCESS at …" → SUCCESS / version 1 / "none" 11.9 s later without reload. Keyboard: Tab order reaches every new control; selects operate by arrows/typeahead; Enter/Space activate add/remove buttons.
8. Merges on user request ("merge all"): `gh pr merge 11 --merge` (d2ed28b; branch kept until #12 was retargeted, since deleting a base branch closes the stacked PR); `gh pr edit 12 --base dev` → MERGEABLE/CLEAN; `gh pr merge 12 --merge --delete-branch` (ed2da8f); `feat/106-p2-instance-state` deleted on origin; `git pull --ff-only origin dev`. On merged `dev` @ ed2da8f: `./mvnw verify` → **61/61**, BUILD SUCCESS; `make test-web` → lint 0 errors (2 pre-existing warnings), **45/45**, build exit 0.

## Addendum: P2-01a Idempotency-Key (PR C, ADR-0007)
- Branch `feat/109-idempotency-key`: ADR-0007 + docs, schema option and V4 persistence, claim in the instance transaction, purge job, `MockriftIdempotencyTests` (12), example.
- The race test caught a real bug: a pending record's NULL `response_status` was read as 0 (`wasNull()` called before the column read), which WireMock rejected with a 500; fixed in `IdempotencyRepository`.
- Gates: `cd apps/server && ./mvnw verify` -> Tests run: 74, Failures: 0, Errors: 0, BUILD SUCCESS. Manual e2e on `make up`: first POST 202, retry 202 + `Idempotent-Replayed: true` and same transferId, different body 422 `IDEMPOTENCY_KEY_REUSED`, instances total 1.
- Web option: Optional/Required select in the editor, test added; web tests 46/46, lint 0 errors, typecheck clean. Headless-Chromium check against `make up`: select saved `required` into the draft revision and survived a reload. Screenshot not attached to the PR (`gh` cannot upload images). The first `make up` hit a Docker buildkit I/O error (`metadata_v2.db`); a retry succeeded.

## Addendum: P2-02 callback outbox (ADR-0008)
- Merged PR #14 (636d7ec). Branch `feat/110-p2-callback-outbox` from `dev`.
- Decisions from the user: default-deny allowlist (D-009), URL in the definition, HMAC signing, cancel undelivered jobs on republish, operator-supplied write-only secret.
- Probes before coding: V5 claim/stale-owner/cancel/cascade SQL on postgres:18-alpine; JDK HttpClient cannot pin addresses (Host restricted); a Reactor Netty custom resolver is bypassed for IP literals (169.254.169.254 dialed), so the guard is a channel `connect` interceptor (blocked metadata, fe80::, 0.0.0.0, ::).
- Found and fixed: full-suite slowdown (classes 30+ s) from cached contexts' callback scheduler polling stopped containers -> worker disabled in the other Spring tests; chunked request bodies unreadable by Python http.server -> fixed Content-Length.
- Gates after last code change: `./mvnw verify` 102/102 BUILD SUCCESS; `make test-web` lint 0 errors (2 pre-existing warnings), 46/46, build OK.
- Manual e2e on `make up` with a host receiver verifying HMAC: T1 delivered (sig_ok true); T2 created, app stopped before T2 due, started 14 s later -> T2 delivered once (sig_ok true), both DONE attempts 1; deliveries API does not contain the secret; a webhook to 169.254.169.254 -> DEAD BLOCKED after 1 attempt.
- PR #15 merged on request (ef01fcc).
- Deliveries UI (`feat/111-p2-deliveries-ui`): Deliveries tab + signing-secret card, 6 tests; `make test-web` lint 0 errors (2 pre-existing warnings), 52/52, build OK. Browser check on `make up` with an HMAC-verifying receiver: a transfer before any secret showed "Not sent: set a signing secret above (SIGNING_SECRET_MISSING)"; secret saved through the form (field cleared, secret absent from page text) -> row became Delivered, 3/5 attempts, receiver signature valid; Tab moves from the field to Save, Enter submits. First render clipped two columns at 1365 px; columns folded, table scrollWidth == clientWidth after.

## Not done here (explicit)
- Browser-check screenshots were taken but not attached to #12 (`gh` cannot upload images).
- `dev` → `main` promotion (Phase 4 release flow; needs explicit approval).
- Idempotency-Key handling (next plan), P2-02, P2-03.
- No CI workflows (P0-04 deferred to Phase 4).

## Risks and unresolved questions
See CURRENT_STATE "Known risks".
