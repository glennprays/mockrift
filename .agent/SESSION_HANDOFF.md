# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-13. AG-01 (agent end-to-end tests and AI error handling, ADR-0018, migration V19) merged into `dev` through [PR #44](https://github.com/glennprays/mockrift/pull/44) as `99c07b6`; [PR #45](https://github.com/glennprays/mockrift/pull/45) recorded it (`8a76b41`); [PR #46](https://github.com/glennprays/mockrift/pull/46) promoted `dev` to `main` as `2b870de`. `server`, `web` and `secrets` passed on each PR, on the `dev` pushes and on the `main` push ([run 49060465879](https://github.com/glennprays/mockrift/actions/runs/49060465879)). Branches `feat/agent-e2e-hardening` and `docs/44-agent-e2e-merged` were deleted; `dev` was kept. Nothing was deployed, tagged or published.

## Verification (AG-01)
- `./mvnw -q verify` in `apps/server`, with `MOCKRIFT_*` and `POSTGRES_PASSWORD` unset: 25 classes, 165 tests, 0 failures, 1 skipped (`MockriftAgentLiveTests`, no credentials). Counted from fresh surefire reports only. `MockriftAgentTests` 24/24, `HttpJsonTests` 7/7, `ProviderAdapterTests` 10/10. The "APPLICATION FAILED TO START" text in the output comes from `SecretStartupTests`, which expects startup to fail.
- V19 backfill was checked against synthetic legacy rows in a throwaway `postgres:18-alpine`: an old step that already had its result stays reported; a last step whose result was never written (call id reused) is marked owed; pending rows are untouched.
- Web: `bun run check:api` clean, `bun run typecheck` clean, `bun run lint` 0 errors (13 warnings, unchanged), `bun run test -- tests/unit/agent-panel.test.tsx` 15/15. The full web suite and build were not rerun.
- `make agent-live` was run without credentials: skipped. **No live model run.** The key pasted earlier in tool history is exposed; rotate it, then export `MOCKRIFT_AGENT_LIVE_BASE_URL`, `MOCKRIFT_AGENT_LIVE_API_KEY`, `MOCKRIFT_AGENT_LIVE_MODEL` and run `make agent-live`.

## Workbench v2 verification before promotion
- Server: full `./mvnw -q verify` EXIT 0 on the final branch. The 22 test classes in the source tree ran 145 tests with 0 failures (one opt-in test class from before was removed with the AI evaluation path); old surefire report files for deleted classes were ignored when counting.
- Web: typecheck, lint (0 errors, 13 warnings), `check:api`, `check:contrast` (52 pairs), 98 tests in 17 files, production build: all pass (last run after the third visual pass).
- `./scripts/golden.sh` (rewritten for v2) printed GOLDEN FLOW PASSED on a fresh Docker stack: template mock, 201 next to 402 by scenario, idempotent replay, signed webhook, restart while a change was due, CI API calls and session reset, no secret in logs.
- CI now also runs `check:contrast`.

## Next action
0. AG-01: rotate the provider key that was pasted into tool history, then export `MOCKRIFT_AGENT_LIVE_BASE_URL`, `MOCKRIFT_AGENT_LIVE_API_KEY`, `MOCKRIFT_AGENT_LIVE_MODEL` and run `make agent-live`; record pass, fail or skipped and mark AG-01 DONE on a pass. Before deploying `main`, note that V19 runs on first start (one column and a backfill; not destructive).
1. Before deploying v2, verify that the database backup and matching master key (generated at `/data/secret.key` unless configured separately) are available for rollback. The owner confirmed the database backup before PR #41. V18 was tested on synthetic legacy data only. If rollback is needed, restore the backup and run the previous image.
2. Checks the tests cannot give: the agent against a live model, and the Anthropic and Google adapters against the real services (written from public REST docs, never run). Needs a provider key.
3. Activity at 390px stacks rows where the preview squeezes columns; decide whether to match the preview.
"X is editing" presence is out of scope by owner decision (ADR-0015).

## Environment
Homelab: Java 25 in `~/.local/jdk`, Bun in `~/.bun`; `export PATH=~/.local/jdk/bin:~/.bun/bin:$PATH`. Docker is needed for server tests and `make golden`. Run `./mvnw verify` alone: a second Maven run compiling into `target/` under a running suite causes false failures. `apps/server/src/main/resources/static` appears when the web build is copied in; delete it before committing.

## Risks
- V18 is destructive and irreversible.
- A pending agent action expires when its conversation is read or decided, not by a background job; a turn is synchronous.
- Webhook delivery is at-least-once; receivers must deduplicate on `Mockrift-Event-Id`.
- V18 was exercised on a database with legacy data (see CURRENT_STATE); the old API token's secret was not captured, so its use on the new CI API was not tried.
