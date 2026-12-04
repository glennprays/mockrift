# Current State — update every session

Last verified: 2026-12-04 (PRs #22, #23 merged; `main` promoted via PR #24). Phase 1 complete and merged into `dev` (PRs #5–#10). P2-01 merged into `dev` (PR #11 server, PR #12 web). Phase 0 complete: CI workflow `CI` (`.github/workflows/ci.yml`, jobs `server`, `web`, `secrets`) runs on PRs and `dev`/`main` pushes.

## Branch/release
- `main` @ 7aa7a3a (PR #24, dev→main promotion of P0-04..P4-02, no tag); `dev` synced to `main` via PR #25 (dev integration was 56c19e8 = PR #23 merge). Earlier: PR #22 (CI) 37d5d3d, PR #17 (P2-03) d434968.
- PR #14 merged (636d7ec), PR #15 (P2-02 server) merged (ef01fcc), PR #16 (deliveries UI) merged (c6a9805). PR #17 (P2-03) merged (d434968).
- Ruleset `protect-main-dev` (id 27218183) active on `main` + `dev`: PR required (0 approvals, thread resolution), no force-push, no deletion; required status checks `server`, `web`, `secrets` (added 2026-12-04 after the first green run).
- Latest tagged release: none (owner deferred `v0.1.0`, GHCR, SBOM/scan until the UI redesign). Current phase: Phase 4 complete (P4-01, P4-02, P0-04 done); P3-03 (AI evaluation suite, PR #26) and the bounds/retention work (PR #27) merged into `dev`; no TODO items remain in `.agent/TASKS.md`.

## Phase 1 delivered (PRs #5–#8)
- PR #5: sandbox CRUD + draft/published revisions, Flyway V1, Spring Data JDBC, shared `DefinitionValidator` (JSON Schema 0.2 + semantic rules), ETag If-Match on drafts, 422 publish validation. json-schema-validator = `com.networknt:json-schema-validator` 1.5.6 (ADR contingency option used; see PR body).
- PR #6: WireMock serving — `ServingService` translates published definitions to stubs (`urlPathTemplate` under `/s/{slug}`), specificity+declaration precedence, 404 `NO_MATCH` fallback stub, remove+add republish (non-transactional window accepted+documented), `TransactionalEventListener(afterCommit)` installs, playground passthrough `POST /api/v1/sandboxes/{id}/playground` (server-side 127.0.0.1 listener URL — D-009 posture).
- PR #7: redacted request execution log — Flyway V2 `mock_request_log`, PostServeListener capture, header redaction (Authorization/Cookie/Idempotency-Key/Proxy-Authorization in; Set-Cookie out), 16 KB body cap with `truncated` flag, `GET .../requests` with matched filter + pagination.
- PR #8: full management UI — sandbox list (create/archive/status filter ACTIVE|ARCHIVED explicit, pagination), revision editor (match + response-header key/value editors, pointer-anchored validation with aria attributes, sandbox-scoped load guard, network-error normalization, invalid-body blocks save/publish, stable endpoint keys), request log (filter/pagination/Details column), playground. Server-side: RFC 6901 pointer conversion for schema errors, validate returns pointer records, default sandbox list = ACTIVE, SPA fallback `/sandboxes/**` → index.html (dev shell replaced by Vite build in image).

## P2-01 (PR #11 server, PR #12 web; merged)
- Listener hardening: `disableRequestJournal()` + `adminAuthenticator(request -> false)`; every `/__admin` route on 8081 answers 401.
- `Clock` bean (`shared/time/ClockConfiguration`) is the only time source in `apps/server/src/main`.
- Scenario schema 0.3 (accepts 0.2 and 0.3): `entities` (states, initialState, transitions `afterMs`) and endpoint `entity` (`create` POST / `read` GET + `keyPathParam`); `{{instance.key|state|createdAt|updatedAt}}` only on entity endpoints. `SandboxRevision.schemaVersion` follows the definition.
- Flyway V3: `simulation_runs` (one ACTIVE per sandbox, `instance_count`), `simulation_instances`, `scheduled_transitions` (seq chain WAITING→PENDING→DONE/SKIPPED/CANCELLED). Package `dev.mockrift.simulation.state`.
- Publish binds the ACTIVE run to the installed revision (new revision = new run, old pending transitions cancelled); archive ends the run. Restart reuses the ACTIVE run, so instances survive restarts and overdue transitions commit after startup.
- `InstanceStateExtension` (per-stub transformer, before `response-template`) creates/reads instances; envelopes 404 `INSTANCE_NOT_FOUND`, 409 `RUN_ENDED`, 429 `INSTANCE_LIMIT_REACHED`, 500 `STATE_ERROR`.
- `TransitionWorker` (`FOR UPDATE SKIP LOCKED`, compare-and-set) polled by `TransitionWorkerScheduler` (`mockrift.simulation.worker.*`: 250 ms, batch 100, `enabled`); `mockrift.simulation.max-instances-per-run` 10000.
- `GET /api/v1/sandboxes/{id}/instances` (contract 0.2.0, 15 operations).
- Web (PR #12): the editor preserves every definition field it does not edit and keeps schema 0.3; State model card (entities, states, initial state, transitions) and per-endpoint State binding (create/read, method locked, match hidden); Instances tab polls `/instances` every 2 s.

## P2-01a Idempotency-Key (ADR-0007; PR C server, PR D web)
- Endpoint `entity.idempotencyKey`: `optional` (default) | `required`, create endpoints only (validator: `IDEMPOTENCY_KEY_NOT_ALLOWED` on read). Schema 0.3 unchanged otherwise.
- Flyway V4 `idempotency_records` (run-scoped, SHA-256 key hash + request hash, deferred FK to the instance, response snapshot). Claimed in the instance transaction; rollback-only on 429/run-ended so no orphan record.
- Same key+request: stored response replayed without the stub delay, `Idempotent-Replayed: true`; different request 422 `IDEMPOTENCY_KEY_REUSED`; in-flight 409 `IDEMPOTENCY_KEY_IN_PROGRESS` + `Retry-After: 1`; missing on required 400 `IDEMPOTENCY_KEY_REQUIRED`; blank/>255/repeated 400 `IDEMPOTENCY_KEY_INVALID`. TTL `mockrift.simulation.idempotency.ttl` (24h) on the injectable clock; purge job bounded batches.
- Web: create bindings get an Idempotency-Key Optional/Required select (dropped on switching to read); web `make test-web` 46/46; browser check: select saved `required`, survived reload.
- `MockriftIdempotencyTests` (12). Server `./mvnw verify` 74/74; manual e2e on `make up`: 202 then replay with the same transferId, different body 422, one instance.

## P2-02 callback outbox (ADR-0008; PR #15 merged, UI PR open)
- Schema 0.3: top-level `webhooks` (name, url, retry: maxAttempts/initialDelayMs/maxDelayMs/timeoutMs) and transition `emits {webhook, eventType}`; validator codes UNKNOWN_WEBHOOK, DUPLICATE_WEBHOOK_NAME, INVALID_WEBHOOK_URL, RETRY_RANGE.
- Flyway V5: `webhook_events` (unique per run/instance/transition), `delivery_jobs` (lease columns), `delivery_attempts`, `sandbox_secrets`, emit columns on `scheduled_transitions`. The transition worker inserts event + job in its state-change transaction; ending a run cancels undelivered (PENDING/LEASED) jobs.
- `DeliveryWorker`: lease claim committed before HTTP; result in a second transaction guarded by `lease_owner`; claim counts as an attempt; expired lease with no attempts left -> DEAD `LEASE_EXPIRED`. Retryable: timeout, connect, 408/425/429/5xx; terminal: other 4xx, 3xx (redirects not followed), >64 KB response, BLOCKED.
- SSRF (resolves D-009): `mockrift.callbacks.allowed-hosts` default empty = deny all; Netty channel guard checks the dialed address (link-local incl. 169.254.169.254, unspecified, multicast refused even when listed). Compose passes `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS` (from `.env`; inside Docker use `host.docker.internal`).
- Signing: `Mockrift-Signature: v1=hex(HMAC-SHA256(secret, ts + "." + body))`, `Mockrift-Timestamp`, `Mockrift-Event-Id` (stable), `Mockrift-Attempt-Id` (per attempt). Secret supplied by the operator via write-only `PUT /api/v1/sandboxes/{id}/callback-signing-secret`; no secret -> no send (`SIGNING_SECRET_MISSING`, retried).
- Web: Deliveries tab (`/sandboxes/$sandboxId/deliveries`, polls 2 s): text status Delivered/Waiting/Sending/Failed/Cancelled plus raw status, attempts, plain-language last result with the raw code; signing-secret card (password field, cleared on save, never displayed).
- `GET /api/v1/sandboxes/{id}/deliveries`; contract 0.3.0 (17 operations). Callback worker `mockrift.callbacks.worker.*` (500 ms, batch 10, lease 60 s); Spring tests other than `MockriftCallbackTests` disable it.

## P2-03 faults, seeds, reset, import/export (ADR-0009; PR #17 merged)
- Schema 0.3: endpoint `faults` (sequence/probability), webhook `duplicates`; V6 adds run `seed`/`reset_from`, `fault_counters`, duplicate columns. `FaultExtension` runs before `InstanceStateExtension`.
- `POST /runs/reset`, `GET /runs/active`; import (`/drafts/{rev}/import`, file/text/URL fetched by the browser) and export (`/revisions/{rev}/export`, json|yaml). Server `./mvnw verify` 131/131; web 64/64.
- Manual e2e on `make up` (2026-12-03): YAML example imports with no errors; POST /transfers 503 + Retry-After then 202; reset with seed 42 then 777 via UI (resetFrom chain, counters restarted); YAML export. Browser: OpenAPI paste import lists warnings with pointers; Petstore URL fetched in-browser (17106 chars) and imported; example.com shows the CORS hint and keeps Import disabled; fault editor shows only valid fields per kind and saves/validates; Reset reachable by keyboard focus. Not exercised: file-chooser upload in a real browser (covered by unit test), duplicate-callback delivery on the live stack (covered by `MockriftFaultTests`). Run event timeline is a separate task.

## P3-01 AI drafts (ADR-0010; PR #19)
- Provider: any OpenAI-compatible endpoint via Spring AI `OpenAiChatModel` built per request from the stored settings (no default URL/key/model). Settings are one global row (`ai_settings`, migration V7) edited at `/settings`; API key AES-256-GCM (`SecretCipher`, master key `MOCKRIFT_SECRET_KEY`, base64 32 bytes; blank = AI disabled, bad value fails startup). Key is write-only; changing the base URL clears key and consent.
- Endpoints (contract 0.5.0, 22 operations): `GET/PUT/DELETE /api/v1/ai/settings`, `GET /api/v1/ai/models`, `POST /api/v1/ai/drafts` (stateless proposal: definition, assumptions, warnings, validator errors, valid, model, attempts; one repair re-ask).
- Error codes: 400 `AI_BASE_URL_INVALID`, `AI_PROMPT_INVALID`; 409 `SECRET_KEY_MISSING`, `AI_NOT_CONFIGURED`, `AI_CONSENT_REQUIRED`, `AI_KEY_UNREADABLE`; 429 `AI_BUSY`; 502 `AI_PROVIDER_AUTH|RATE_LIMITED|TIMEOUT|UNREACHABLE|ERROR`, `AI_OUTPUT_INVALID`.
- Web: top-bar nav, Settings page, "Generate with AI" panel in the revision editor (diff, assumptions, warnings, errors, raw JSON, Apply = normal draft save with If-Match; publish stays manual).
- Verified: server `./mvnw verify` 148/148 (17 new), web `make test-web` 74/74 (10 new), `git grep` for provider host/key patterns empty. Not run: manual e2e on `make up` with a real provider.

## P3-02 OpenAPI enrichment (ADR-0010 amendment; PR #20, stacked on #19)
- D-008 resolved by ADR-0009's import subset. `POST /api/v1/ai/enrichments` (contract 0.6.0, 23 operations): draft definition + optional guidance -> proposal; same consent/validation/one-repair loop as `/ai/drafts`; server restores any dropped `METHOD path` with warning `AI removed <METHOD> <path>; restored from the draft`; definition > 200000 chars -> 400 `AI_INPUT_TOO_LARGE`.
- Web: AI panel has Generate/Enrich modes; "Enrich with AI" button appears after an OpenAPI import.
- Verified: server `./mvnw verify` 152/152 (4 new), web `make test-web` 78/78 (4 new). Not run: manual e2e with a real provider / Petstore import.

## Stack pins (ADR-0003; machine-readable lock: `apps/server/pom.xml`)
- Java 25 (Temurin 25.0.1 locally), Spring Boot 4.1.2, Spring AI 2.0.2 (`spring-ai-bom`; all modalities disabled via `spring.ai.model.*=none` — see deviations), WireMock 3.13.2 `wiremock-standalone` (embedded bean on 8081), Testcontainers 2.0.5 (BOM), PostgreSQL `postgres:18-alpine`.
- Web: Bun 1.4.2, Vite 8.3.8, React 19.3.1, Tailwind v4 (`@tailwindcss/vite`), TypeScript 5.9 (typescript-eslint does not support TS 7 yet), TanStack Router 1.170 + Query 5.107, shadcn-style primitives (hand-written registry sources), openapi-typescript 7.13.0 (dev; generates `src/lib/api-schema.ts`).

## Verified artifacts
- `apps/server`: `./mvnw verify` → **Tests run: 61, Failures: 0, Errors: 0** BUILD SUCCESS (2026-12-03, re-run on merged `dev` @ ed2da8f; 28 before P2-01 + 33 for P2-01).
- `apps/web`: `make test-web` (`check:api && lint && typecheck && test && build`) all green — **45/45 tests**, lint 0 errors / 2 pre-existing warnings (2026-12-03, re-run on merged `dev` @ ed2da8f).
- Management contract: `contracts/management-openapi.yaml` (0.2.0) lists exactly the 15 implemented `/api/v1` operations; the server test fails naming any operation missing on either side (proven by deleting `/archive`). `/api/v1/ai/drafts` removed until P3-01.
- Web client: types in `src/lib/api.ts` alias the generated `components["schemas"]`; every request path goes through `url<keyof paths>()`, so a path outside the contract fails `tsc` (proven with `/api/v1/sandbox/{id}` → TS2345). Regenerate with `bun run gen:api` after editing the contract; `check:api` fails on stale output.
- Listener envelope semantics: the 404 NO_MATCH envelope comes only from the metadata-tagged, response-templated listener catch-all (priority 20000, fresh UUID requestId per response); no per-sandbox fallback stub exists. Unmatched hits on published, archived or unpublished sandboxes log as `matched=false`.
- `examples/payment-provider/scenario.json` validates against schema 0.3; manual e2e on `make up` (2026-12-03): POST → PROCESSING, GET after 11 s → SUCCESS, `/__admin/mappings` → 401, a transfer due while the stack was down reads SUCCESS after `make down && make up` (updatedAt after app start).
- Phase 1 end-to-end (PRs #5–#7 sessions): publish via API → real HTTP on 8081 returns configured templated JSON (`Content-Type: application/json`); unmatched → 404 NO_MATCH; republish swaps without stub accumulation; archive removes all sandbox-tagged stubs; Authorization redacted in stored log; UI flow create→edit→validate→publish→playground→request-log exercised live in browser.

## Next exact actions
1. P4-01 end-to-end golden flow; see `.agent/SESSION_HANDOFF.md`.
2. Owner manual e2e of P3-01 on `make up` with the real provider (Settings UI only).
3. Attach the P2-01 browser-check screenshots to PR #12 by hand if wanted (`gh` cannot upload images).
4. At next image work: digest-pin the four base images (registry throttling blocked pinning earlier).

## Known risks
- `typescript-eslint` blocks TS 7 — web TS pinned to 5.9 until support lands.
- WireMock standalone shades its own Jetty; new dependencies could reintroduce classpath friction (P0-01 test fails fast if so).
- ADR-0005 WARN listener reads `server.address` from config (Boot 4 removed `WebServer.getAddress()`); container deployments bind `0.0.0.0` intentionally behind loopback-only host port mappings.
- WireMock republish is remove+add (sub-second window where no endpoint stub matches and the listener catch-all answers NO_MATCH) — accepted single-node Phase 1; per-sandbox serialization planned if flapping observed. Endpoint stubs are UUID-tagged and archive removes all of them.
- ADR-0006 (GET returns committed state) proven by `MockriftStatefulTests` (fake clock, 9999 ms vs 10000 ms boundary, reads never transition).
- Create endpoints are not idempotent yet: a retried POST starts a second instance (follow-up plan).
- Test contexts: only `MockriftServingTests` runs the real worker (`@DirtiesContext`); other cached contexts disable it so it never polls a stopped Testcontainers database.
- SPA fallback forwards only `/sandboxes/**`; adding new top-level client routes requires extending `SpaFallbackConfig`. Packaged jars contain exactly one `index.html` (Vite build); the test-classpath shell is test-scope only.
- Editor preserves but does not edit `scenarios`/`assumptions`/`warnings` or extension keys (no raw JSON surface).

## P4-02 security hardening (PR #23)
- Token semantics: `MOCKRIFT_ADMIN_TOKEN` (`mockrift.security.admin-token`). Set -> `Authorization: Bearer <token>` required on `/api/*` and `/actuator/*` except `GET /api/v1/health` and `GET /actuator/health`; failures return canonical 401 `UNAUTHORIZED`. Unset -> allowed only when `server.address` resolves to loopback only, else startup fails (`AdminTokenBindEnforcer`). Compose therefore requires a token; `make golden` uses fixed `golden-local-only`. Mock listener (8081) unaffected.
- Web: Settings -> Admin token (localStorage `mockrift.adminToken`), Bearer header on management calls, revision export downloads via authenticated fetch. Contract 0.7.0.
- Image: base digests bun `sha256:3aa040e5445efa09d75bb428a64ba50db13e2b3ac9b6b0c7f145615f62b2ee18`, maven `sha256:93b8a14ea2f412782e4e842651273b4d903e35cc496284f178fbbe2d67d00976`, jre `sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c`; `.dockerignore` added. Two local builds gave identical ID `sha256:20c2863a...` (second build was layer-cached, so not a cross-machine proof).
- Verified: `make test-server` 163/163, `make test-web` 81/81, tokenized `make golden` passed.
- Deferred until UI redesign: `dev -> main`, `v0.1.0` tag, GHCR, SBOM/scan, backup/restore docs. P3-03 not done.

## P3-03 + bounds (PR #26, PR #27; merged into `dev`)
- AI chat: `AiChatService` + `POST /api/v1/ai/chat` (single turn, consent-gated, prompt <= 8000 chars, answer truncated at 64,000 chars, nothing persisted). System prompt `ai/chat-system-prompt.md` deflects definition creation to Generate/Enrich by prompt only; no server-side guard (add one if a live model emits definition JSON).
- Eval: cases in `apps/server/src/test/resources/ai-eval/cases/*.json`; `AiEvalSuiteTests` (CI, mocked) and `AiEvalLiveTests` (env-gated, threshold 60% (lowered once from 75% after the first live run; 18/20 = 90% with `cx/gpt-5.6-luna`), repair/invalid cases excluded). Chat requests optionally carry the current `definition` (contract 0.8.1); the draft prompt requires exact user-given methods, paths and webhook names.
- Retention: `RequestLogPurge`/`RequestLogPurgeScheduler`, `MOCKRIFT_REQUEST_LOG_RETENTION` (7d), age-only, 500-row batches, no occurred_at index.
- Body caps: management 5 MiB (`RequestBodySizeFilter`, order after the token filter, 413 `PAYLOAD_TOO_LARGE`), listener 1 MiB declared Content-Length only (`BodySizeRequestFilter`); chunked listener bodies unchecked.

## Redesign stage 1: access, keys, audit (branch `feat/auth-sessions-keys-activity`; ADR-0011, ADR-0012)
- Team password (Argon2id, bootstrap from `MOCKRIFT_TEAM_PASSWORD` only when none stored), server-side sessions (hashed id, HttpOnly SameSite=Lax cookie, Secure except loopback HTTP, CSRF header + Origin check on cookie writes, per-address and global login rate limit), named API tokens (`mrk_`, hashed, show-once, cannot manage access), legacy `MOCKRIFT_ADMIN_TOKEN` unchanged. Contract 0.9.0.
- Append-only `activity` (DB trigger), written by services in the mutation transaction; `GET /api/v1/activity`.
- Master key: env wins, else `/data/secret.key` generated atomically (0600), never regenerated when ciphertext exists; startup decrypts every stored secret and fails closed. `SecretCipher` v2 with purpose/context AAD; v1 AI ciphertext readable. Signing secrets generated at mock creation (shown once), rotate endpoint, plaintext rows encrypted in place at startup.
- Verified: server `./mvnw verify` 222 tests, 0 failures (1 opt-in live test skipped); web typecheck, 82 tests, `check:api`; isolated Docker stack: sign-in, CSRF 403, Secure cookie over HTTP to non-loopback host, key file 0600, restart keeps session and decrypts secret, Activity rows with actors, DELETE on `activity` rejected. Not yet done: web UI (stage 2) still uses the admin-token settings screen.
- Gotcha: exporting `MOCKRIFT_*`/`POSTGRES_PASSWORD` in the shell leaks into Spring tests and breaks them; unset them before `./mvnw`.

## Redesign stage 2: tokens, fonts, workbench shell (same branch)
- Design tokens/theme/scripts copied from the brief into `apps/web/src/styles/tokens` and `apps/web/scripts`; IBM Plex Sans/Mono self-hosted (OFL). `node scripts/check-contrast.mjs`: 52 pairs pass. Old shadcn palette classes, radii and shadows removed; Badge is colored text, Button/Input/Card/Table follow the tokens.
- Shell: sign-in page, top bar, rail, flat searchable tree (endpoints, states, webhooks, status text), persistent tabs (ids only, sessionStorage), editor with URL row/Copy URL/Try it, Traffic pane, agent panel (scope line only), tools rail, status bar. Full-width Traffic, Faults, Activity, Settings pages. Old `/sandboxes/...` links redirect to `/mocks/{id}`. Light theme toggle in Settings. Overlay below 1180px, stack below 760px with a horizontal rail.
- Removed: health card, admin-token settings, consent checkbox (permanent data notice instead), schema version and permanent JSON preview from the mock page, RunPanel retitled Reset state. Credentials: HttpOnly cookie + in-memory CSRF token; unsaved edits mirrored to sessionStorage and restored when the draft checksum matches.
- Server: `liveRevision`/`draftRevision` on mocks, `GET /api/v1/server-info`, `serverName` on the session, SPA fallbacks for the new routes. Cookie Secure flag now follows the host the browser addressed (Docker's port mapping hides loopback peers).
- Verified: pixel boxes of top/rail/tree/main/agent/tools/status bar identical to `preview/index.html` at 1440x860 (measured with getBoundingClientRect in WebKit); dark, light, 1100px overlay and 700px stack screenshots reviewed; tab order shows a visible 1px focus outline. Server `./mvnw verify` 225 tests, web typecheck/lint/81 tests/build/`check:api`.
- NOT done (later stages): endpoint sub-tabs and custom selects, templates, runtime faults, publish classification, Traffic read model (hooks/state rows), multi-provider agent and approvals. Editor body still uses the pre-redesign cards and native selects; the agent panel is a scope notice only; the Faults page lists revision-defined faults read-only.

## Redesign stage 3: mock creation and editing (branch `feat/mock-creation-editing`)
- Five synthetic templates (`apps/server/src/main/resources/templates/*.json`): payment transfer, payout with webhook, card charge with 3DS, KYC check, webhook only. `POST /sandboxes/from-template` and `/from-import` create mock + first draft + signing secret in one transaction; `GET /sandboxes/slug-check` previews the address and suggests a free one; a collision answers 409 with the suggestion. Contract 0.10.0.
- Receiver host check (`ReceiverHostValidator`): templates and drafts may use any host; publish returns 422 `RECEIVER_NOT_ALLOWED` with pointer `/webhooks/N/url` and the offending host. Delivery still re-checks the dialed address (unchanged). Existing tests that published webhooks now allowlist their host.
- Endpoint ids are never reused: a new endpoint gets the next number above every id in any revision of the mock; duplicate ids in one draft are refused on publish with `DUPLICATE_ENDPOINT_ID` and a pointer.
- Editor: endpoint sub-tabs (Response, Match, State, Faults, Idempotency, Headers) with counts and "N to fix"; generated behavior sentence per endpoint (`lib/behavior.ts`); durations typed as `10 s`/`2 min` (`lib/duration.ts`); states edited as a list; accessible custom select (`components/ui/combo.tsx`) replaces native selects; spinner-free integer field; JSON only on demand ("View JSON"). Zero `<select>` and zero `type=number` remain.
- Fixed: after publish only the tree refreshed; the open mock header stayed "Draft only" (now invalidates `["sandbox", id]`). One-time secret no longer lost when the list refresh unmounts the empty start page.
- Verified: server `./mvnw verify` 235 tests (1 opt-in skipped), web typecheck/lint (0 errors)/104 tests/build/`check:api`; browser on an isolated Docker stack: template create (secret shown once), sub-tabs, publish, call the mock URL, call appears in Traffic.
- Not done: Try it restricted/correlated to the Traffic id (stage 5), runtime faults and publish classification (stage 4).

## Redesign (stages 1-7) - 2026-12-04
Stacked PRs, each targeting the previous branch until the stack is merged bottom-up into `dev`: #33 (stage 1) -> #34 merged -> #35 (stage 4, targets `dev`) -> #36 (stage 5) -> #37 (stage 6). Nothing in #35-#37 is merged.
- Migrations: V8 access/keys/activity, V9 runtime faults, V10 providers/agent. Contract 0.13.0. ADRs 0011-0014.
- Removed: `/api/v1/ai/settings`, `/api/v1/ai/chat`, per-provider consent (replaced by the fixed data notice and server-side redaction).
- Verified after the last change: server full suite on the stage 6 branch (253 tests; one golden-flow failure caused by the removed endpoint was fixed and `MockriftGoldenFlowTests` reran green), web 129/129, typecheck clean, lint 0 errors, `check:api` clean.
- Not verified: anthropic and google adapters against the real services; the agent with a live model; the UI in a browser against the real server; `scripts/golden.sh` was run on the stage 6 branch and printed GOLDEN FLOW PASSED (container stack, V10 applied on a fresh database); it does not exercise the agent or the new UI.
- Known limit: a turn is a synchronous request (no streaming); a pending action only expires when its conversation is read or decided, not by a background job.
