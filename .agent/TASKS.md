# Prioritized Task Ledger

Status values: `TODO`, `IN_PROGRESS`, `BLOCKED`, `DONE`. Update status only with evidence; record PR/commit.

Phases 0-4 (sandbox model, P0-01 to P4-02) and redesign stages R-01 to R-05 were delivered on the model that workbench v2 replaced; their rows were removed with that model (see git history and ADR-0003 to ADR-0014 for what each proved).

| ID | Status | Slice | Acceptance criteria | Evidence |
|---|---|---|---|---|
| V2-01 | DONE | Backend model and authentication | Mocks, items, revisions on save; password-only sign-in | commit 6d9e46a |
| V2-02 | DONE | Listener and endpoint loop | Catch-all evaluator, Send preview, call log, persistent unsaved tabs | commits c274420, 5a70849 |
| V2-03 | DONE | Resources and sessions | Records, sessions, idempotency, state changes, resource tab | commit b83a423 |
| V2-04 | DONE | Scenarios | Per-call and for-everyone scenarios, status bar over SSE | commit 69c14b9 |
| V2-05 | DONE | Overview and webhooks | Signed at-least-once delivery, access key, sessions, history and restore | commit 69c14b9 |
| V2-06 | DONE | Import, traffic, templates | OpenAPI 3 and Postman import, four templates, one traffic feed, endpoint from a call | commit 3fa360c |
| V2-07 | DONE | Agent and settings | Proposals as unsaved tabs, approval cards, Server section, grouped Activity | commit 7ba3d00 |
| V2-08 | DONE | CI API and export | By-slug reset, records, calls, delivery wait; Postman/OpenAPI export | commit 3cdbc00 |
| V2-09 | DONE | Cutover | Legacy server and web code removed, V18, docs, golden script on v2 | commit 74b92a7; golden flow passed; server verify EXIT 0 |
| V2-10 | DONE | Visual verification | Screenshots at 1440x880 and 390x800 compared with the design reference preview; fix each difference | four passes done and merged; agent panel with a live model checked 2026-12-13 (AG-01); unchecked: Activity at 390px vs the preview (see CURRENT_STATE) |
| V2-11 | DONE | Merge | PR into `dev` with test evidence and risk notes; owner approval for the destructive migration | PR #39 merged as 1ed91b5; server, web, secrets green on the PR and on `dev` |
| V2-12 | DONE | Promote Workbench v2 | Promote `dev` to `main` after a database backup; V18 destroys the old sandbox data on upgrade | Owner confirmed backup; [PR #41](https://github.com/glennprays/mockrift/pull/41) merged as `5b0504a`; CI passed on the PR and `main` |
| AG-01 | DONE | Agent end-to-end tests and AI error handling | API-level e2e tests with a scripted OpenAI-compatible provider (read, proposal, approval, allow/deny, follow-up, limits, expiry, busy, crash recovery, provider failures); typed provider errors without leaked bodies or keys; argument checks before an action is stored; one writer per conversation; `provider_error` after recorded work; adapter fixtures; manual `make agent-live` | [PR #44](https://github.com/glennprays/mockrift/pull/44) into `dev` (`99c07b6`), [PR #46](https://github.com/glennprays/mockrift/pull/46) to `main` (`2b870de`). Live evaluation 2026-12-13 on five models via an OpenAI-compatible multi-model gateway: 57 live tests, invariants 602/602, behaviour 139/139, native Anthropic round trip passed, web panel driven with a live model; three fixes (`docs/evaluations/agent-live-2026-12-13.md`). Not covered: Google native API |
| PL-01 | DONE | Public launch | Repo public, D-010 closed (ADR-0020), `v0.1.0` tagged and released, GHCR image with provenance and SBOM, site live with HTTPS | PRs #49, #52 into `dev`; #51 to `main` (`df1a836`); tag `v0.1.0`; GHCR image smoke-tested; https://mockrift.glennprays.com |
| SITE-01 | DONE | Agent-first landing page | One header without the fact strip on every page; four-section landing (hero stage with three interactive views, agent spotlight, pillars, closing CTA); no em dash; no horizontal overflow at 390px; usable without JS | [PR #63](https://github.com/glennprays/mockrift/pull/63) into `dev`; site `bun test` 13 pass, build 10 pages, links ok; WebKit checks at 1440x900 and 390x844 in both themes |
| SITE-02 | DONE | Share card, footer, screenshot gallery, nine guides | Minimal 1200x630 OG card plus og:image:alt and Twitter tags; footer without More tools (3 columns); landing says PostgreSQL is a separate container; Inside the workbench gallery (3 dark/light pairs, dialog lightbox, no-JS safe); 9 guides incl. Configuration and Troubleshooting checked against the server code; no em dash | Branch `feat/site-docs-og-gallery`; site `bun test` 16 pass, build 12 pages, links ok; WebKit 1440x900 and 390x844 both themes, no-JS render; merged as PR #65 into `dev`, promoted by PR #66 |
| DX-01 | IN_PROGRESS | Stack-agnostic config, multi-domain URLs, zero-clone Docker, clean v0.1.0 | Only `MOCKRIFT_*` variables (database by `MOCKRIFT_DATABASE_URL`/`DATABASE_URL`/`MOCKRIFT_DB_*`); comma-separated `MOCKRIFT_URL`/`MOCKRIFT_LISTENER_URL` for CSRF, cookies, server info and exports; image-first Compose plus `compose.build.yaml`; ten guides; no stack names in docs or logs; old releases removed and `v0.1.0` re-cut | Branch `feat/dx-config-domains`; server verify 406 tests exit 0; web check:api, contrast, lint, typecheck, 102 tests, build green; site 17 pass, 13 pages, links ok |

Task schema: ID, objective, owner, branch, tests, PR link, last verified timestamp, blockers. Add details in issues, not by inflating this table.
