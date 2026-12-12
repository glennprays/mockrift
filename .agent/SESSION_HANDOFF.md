# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-12. Workbench v2 was built on `feat/workbench-v2` (15 commits: model and sign-in, listener and endpoint loop, resources and sessions, scenarios and overview, import/traffic/templates, agent/settings/activity, CI API and export, the cutover that removes the sandbox model, then four visual-verification passes) and merged into `dev` as PR #39 (merge commit 1ed91b5). CI on the PR and on `dev` passed.

## Where things stand
- Server: full `./mvnw -q verify` EXIT 0 on the final branch. The 22 test classes in the source tree ran 145 tests with 0 failures (one opt-in test class from before was removed with the AI evaluation path); old surefire report files for deleted classes were ignored when counting.
- Web: typecheck, lint (0 errors, 13 warnings), `check:api`, `check:contrast` (52 pairs), 98 tests in 17 files, production build: all pass (last run after the third visual pass).
- `./scripts/golden.sh` (rewritten for v2) printed GOLDEN FLOW PASSED on a fresh Docker stack: template mock, 201 next to 402 by scenario, idempotent replay, signed webhook, restart while a change was due, CI API calls and session reset, no secret in logs.
- CI now also runs `check:contrast`.

## Next action
1. Release (V2-12): promote `dev` to `main` only with the owner's go-ahead and after a database backup. V18 drops the old sandbox data and cannot be reverted. The upgrade path was run on synthetic legacy data (see `CURRENT_STATE.md`), not on a real deployment.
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
