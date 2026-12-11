# Current State - update every session

Last verified: 2026-12-10 on branch `feat/workbench-v2` (not merged, not pushed). The workbench v2 build described in the brief v2 is implemented end to end and the legacy sandbox model is removed (ADR-0015, ADR-0016, ADR-0017). Older sections of this file described the sandbox/draft/publish model and were removed with it; git history has them.

## Branch/release
- `feat/workbench-v2` is branched from `dev` @ 857be40 and holds eight slice commits plus the cutover. `main` and `dev` still hold the old model. Nothing here is pushed or opened as a PR. Merge to `dev` needs the owner's approval; the cutover migration (V18) destroys old sandbox data.
- Ruleset `protect-main-dev` requires PRs and the checks `server`, `web`, `secrets`. CI (`.github/workflows/ci.yml`) is unchanged and runs on PRs and `dev`/`main` pushes.
- Latest tagged release: none (owner deferred `v0.1.0`, GHCR, SBOM/scan).

## What exists
- Model (V11-V17): mocks with endpoints (ordered responses with rules, data action, idempotency), resources (states, state changes by time, call or scenario, initial records), scenarios (effects on endpoints or resources, patterns), immutable revisions with full snapshots, sessions (per `Mockrift-Session` header), call log, state-change log, durable webhook events and delivery jobs, scenario activations, agent proposals. Save is live; a save that cannot compile changes nothing.
- Serving: one catch-all WireMock filter (`V2ListenerFilter`) evaluates `/s/{slug}/...` against a compiled snapshot (`CallService`, `Evaluator`, `DataEngine`, `StateMachine`, `ScenarioService`). Templates are rendered once by Mockrift.
- Web: workbench shell with tabs (endpoint, resource, scenario, mock overview, import), Send in a preview session, Save with conflict and reset dialogs, Traffic page (calls, state changes, webhooks; filters; detail; Create endpoint from this call), Scenarios page and status bar over SSE, Activity page with grouped saves, Settings (Models, Agent, Data notice, Access, Server read-only, Appearance), first screen with four ways in.
- Import (OpenAPI 3, Postman v2.1; file, text or URL through the webhook outbound guard), four templates saved as real mocks, Postman/OpenAPI export.
- Agent: conversations per mock or none; read tools and `propose_items` need no approval (proposals open as unsaved tabs); runtime tools (scenario for everyone, reset a session, test call, test webhook) wait for approval unless Settings allows them; resetting shared data always asks.
- CI API by mock address: `/api/v1/mocks/by-slug/{slug}/sessions/{key}/{reset,records,calls,deliveries/wait}` and `/export`.
- Removed (ADR-0017): sandboxes, drafts, publish, faults page and fault switches, runs and instances, request log, AI draft/enrich, schema 0.3, old templates and examples. Migration V18 drops the legacy tables.

## Verified (this session, 2026-12-10)
- Server: full suite `./mvnw -q verify` was green after slices 3, 4, 5, 6 and 7. After the cutover it reached 134 tests with 2 failures that were then fixed (contract still listed removed operations; one ported durability test asserted on the wrong thing); `MockriftWebhooksV2Tests` 12/12 and `MockriftApplicationTests` 7/7 were rerun green, and the whole suite was then rerun once more (see the handoff for its last result).
- Web: typecheck clean, lint 0 errors (13 warnings), `check:api` clean, production build, 89 tests in 15 files.
- Golden flow (`./scripts/golden.sh`, rewritten for v2) printed GOLDEN FLOW PASSED on a fresh Docker stack. `check:contrast` (52 pairs) now runs in CI and `make test-web`.

## Not verified
- Anthropic and Google adapters against the real services (written from public REST docs). No live model run of the agent.
- Visual check against `preview/index.html` (WebKit, Docker stack on an empty database), second pass. Compared: pixel boxes of top, rail, tree, main, agent, tools and status bar at 1440x880 (all identical after the agent column was set to the preview's 330px); first screen, endpoint tab (Responses, Scenarios, Send, Traffic), Mock overview (all four sections), Resource, Scenarios list, Scenario, Import, Traffic, Scenarios, Activity and Settings pages in dark; the endpoint tab in light at 1440 and 1100 (agent overlay with the preview's shadow); the endpoint tab and tree at 390x800. Differences found and fixed: no Scenarios sub-tab, no History button, no "Reset my preview data", tab label showed the path (endpoint) or "Overview" (mock) instead of the names, no per-mock Scenarios list tab (the tree row now opens one, effects read as sentences), stacked layout put the tree before the editor, agent column 340px not 330px, stale "Publish" and "AI drafts" wording in Settings, wrapped Activity time, wrapping Scenarios header. Not checked: dialogs (conflict, reset, save-to), error and offline states, the agent panel with a model, light theme on pages other than the endpoint tab, 390x800 for pages other than the editor. "X is editing" presence is not built; ADR-0015 records that decision, but UX-FLOW section 6 and DESIGN.md still ask for it.
- The Docker image and `make up` stack with V18 on a database that holds old sandbox data (tests start from empty databases).

## Known risks
- V18 is destructive and irreversible. Back up before applying it to a database with data that matters.
- A turn of the agent is a synchronous request (no streaming); a pending action expires when its conversation is read or decided, not by a background job.
- Webhook hosts must be listed by the operator (`MOCKRIFT_CALLBACKS_ALLOWED_HOSTS`); the Server section of Settings shows them read-only.
- `typescript-eslint` blocks TS 7: web TS stays pinned to 5.9.
- Exporting `MOCKRIFT_*` or `POSTGRES_PASSWORD` in the shell leaks into Spring tests; unset them before `./mvnw`.
- Tests that touch `apps/server/target` must not overlap: a second Maven run compiling underneath a running suite caused false failures earlier in this work.

## Stack pins
See ADR-0003 and `apps/server/pom.xml`. Java 25, Spring Boot 4.1.x, WireMock standalone, PostgreSQL 18 in tests, Bun for the web.
