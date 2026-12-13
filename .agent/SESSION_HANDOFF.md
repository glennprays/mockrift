# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-13 (later). AG-01 live evaluation on branch `test/agent-live-eval` from `dev` (`a291731`): Mockrift's agent against the owner's OpenAI-compatible gateway, with three fixes found by the run. Results: `docs/evaluations/agent-live-2026-12-13.md`. Earlier today: PR #44 (AG-01) merged into `dev`, PR #46 promoted it to `main` as `2b870de`.

## Verification (live evaluation)
- `make agent-live` with `MOCKRIFT_AGENT_LIVE_MODELS=cc/claude-haiku-4-5-20251001,cc/claude-sonnet-5,groq/openai/gpt-oss-120b,glm/glm-5-turbo,gemini/gemini-3.5-flash` and the native Anthropic test: 57 live tests, 0 failures. Invariants 602/602; behaviour 139/139; two expected provider failures (an unknown model, and the groq route's upstream token limit).
- Web panel driven in WebKit on a throwaway stack built from the branch (ports 28080/28081, torn down with volumes and image): read, Allow, Deny, proposal as tab, reload restore, new conversation, `provider_error` notice after an approval, 409 `CONVERSATION_BUSY` on an overlapping send.
- Key search: no hit in the test log, the generated report, surefire output, the throwaway stack's logs, a plain-text dump of its database, or the screenshots.
- Deterministic (no gateway): `MockriftAgentTests` 25/25, `HttpJsonTests` 7/7, `ProviderAdapterTests` 10/10. The credential-free full `./mvnw -q verify` result is in the PR.

## Workbench v2 verification before promotion
- Server: full `./mvnw -q verify` EXIT 0 on the final branch. The 22 test classes in the source tree ran 145 tests with 0 failures (one opt-in test class from before was removed with the AI evaluation path); old surefire report files for deleted classes were ignored when counting.
- Web: typecheck, lint (0 errors, 13 warnings), `check:api`, `check:contrast` (52 pairs), 98 tests in 17 files, production build: all pass (last run after the third visual pass).
- `./scripts/golden.sh` (rewritten for v2) printed GOLDEN FLOW PASSED on a fresh Docker stack: template mock, 201 next to 402 by scenario, idempotent replay, signed webhook, restart while a change was due, CI API calls and session reset, no secret in logs.
- CI now also runs `check:contrast`.

## Next action
0. Rotate the provider key used for the live evaluation (it had been pasted into tool history). Then delete `~/.config/mockrift/agent-live.env` if it still exists. Before deploying `main`, note that V19 runs on first start (one column and a backfill; not destructive).
1. Before deploying v2, verify that the database backup and matching master key (generated at `/data/secret.key` unless configured separately) are available for rollback. The owner confirmed the database backup before PR #41. V18 was tested on synthetic legacy data only. If rollback is needed, restore the backup and run the previous image.
2. Checks the tests cannot give: the Google adapter's native API against the real service (needs a Google key; the evaluation gateway refuses it).
3. Activity at 390px stacks rows where the preview squeezes columns; decide whether to match the preview.
"X is editing" presence is out of scope by owner decision (ADR-0015).

## Environment
Homelab: Java 25 in `~/.local/jdk`, Bun in `~/.bun`; `export PATH=~/.local/jdk/bin:~/.bun/bin:$PATH`. Docker is needed for server tests and `make golden`. Run `./mvnw verify` alone: a second Maven run compiling into `target/` under a running suite causes false failures. `apps/server/src/main/resources/static` appears when the web build is copied in; delete it before committing.

## Risks
- V18 is destructive and irreversible.
- A pending agent action expires when its conversation is read or decided, not by a background job; a turn is synchronous.
- Webhook delivery is at-least-once; receivers must deduplicate on `Mockrift-Event-Id`.
- V18 was exercised on a database with legacy data (see CURRENT_STATE); the old API token's secret was not captured, so its use on the new CI API was not tried.
