# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-10. Built workbench v2 (brief v2) on branch `feat/workbench-v2` from `dev` @ 857be40, in nine commits: model and sign-in, listener and endpoint loop, resources and sessions, scenarios and overview, import/traffic/templates, agent/settings/activity, CI API and export, then the cutover that removes the sandbox model. Nothing is pushed and no PR is open.

## Where things stand
- Server: full `./mvnw -q verify` EXIT 0 after the cutover. The 22 test classes in the source tree ran 144 tests with 0 failures (one opt-in test class from before was removed with the AI evaluation path); old surefire report files for deleted classes were ignored when counting.
- Web: typecheck, lint (0 errors, 13 warnings), `check:api`, `check:contrast` (52 pairs), 98 tests in 17 files, production build: all pass (last run after the second visual pass).
- `./scripts/golden.sh` (rewritten for v2) printed GOLDEN FLOW PASSED on a fresh Docker stack: template mock, 201 next to 402 by scenario, idempotent replay, signed webhook, restart while a change was due, CI API calls and session reset, no secret in logs.
- CI now also runs `check:contrast`.

## Next action
1. Visual verification (task V2-10) is substantially done: three passes, the dialogs, offline state and narrow layouts included. What is left is in `CURRENT_STATE.md` (Not verified), mainly the agent panel with a live model and a few form error states. Decide whether to build "X is editing" presence (UX-FLOW section 6) or amend the brief, since ADR-0015 left it out.
2. Owner decision before merge (V2-11): V18 drops all old sandbox data; its upgrade path was run on real legacy data (see CURRENT_STATE) and kept tables and the master key came through unchanged. Back up the database first. Then open a PR into `dev` with this evidence and the risks below.
3. Optional checks the tests cannot give: the agent with a live model; the Anthropic and Google adapters against the real services.

## Environment
Homelab: Java 25 in `~/.local/jdk`, Bun in `~/.bun`; `export PATH=~/.local/jdk/bin:~/.bun/bin:$PATH`. Docker is needed for server tests and `make golden`. Run `./mvnw verify` alone: a second Maven run compiling into `target/` under a running suite causes false failures. `apps/server/src/main/resources/static` appears when the web build is copied in; delete it before committing.

## Risks
- V18 is destructive and irreversible.
- A pending agent action expires when its conversation is read or decided, not by a background job; a turn is synchronous.
- Webhook delivery is at-least-once; receivers must deduplicate on `Mockrift-Event-Id`.
- V18 was exercised on a database with legacy data (see CURRENT_STATE); the old API token's secret was not captured, so its use on the new CI API was not tried.
