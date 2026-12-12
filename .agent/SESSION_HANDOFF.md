# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-12. Workbench v2 reached `dev` in PR #39. After the docs update in PR #40, [PR #41](https://github.com/glennprays/mockrift/pull/41) promoted `dev` (`8365cf7`) to `main` (`5b0504a`). V2-12 is complete. The promotion did not deploy, tag or publish an image.

## Verification
- `gh pr view 41` confirmed the merge. `gh pr checks 41` and `gh run view 49009848913` showed `server`, `web` and `secrets` passing. No local application tests were run for this docs-only correction.

## Workbench v2 verification before promotion
- Server: full `./mvnw -q verify` EXIT 0 on the final branch. The 22 test classes in the source tree ran 145 tests with 0 failures (one opt-in test class from before was removed with the AI evaluation path); old surefire report files for deleted classes were ignored when counting.
- Web: typecheck, lint (0 errors, 13 warnings), `check:api`, `check:contrast` (52 pairs), 98 tests in 17 files, production build: all pass (last run after the third visual pass).
- `./scripts/golden.sh` (rewritten for v2) printed GOLDEN FLOW PASSED on a fresh Docker stack: template mock, 201 next to 402 by scenario, idempotent replay, signed webhook, restart while a change was due, CI API calls and session reset, no secret in logs.
- CI now also runs `check:contrast`.

## Next action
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
