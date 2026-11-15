# Session Handoff — overwrite only after completing a session

## Session
Date/time: 2026-11-15 22:00 → 2026-11-16 00:15 (+07). Agent: Main (omp). Branch: `feat/103-p1-ui-editor` (PR #8, open → `dev`); commits `1e2aa72` (web UI) + `63c7f5c` (server contract fixes).

## Objective and scope
Complete Phase 1 PR-D (management UI) and land the independent-review fixes: editor state correctness, error visibility, accessibility, list pagination/filter, production deep-link fallback. No Phase 2 functionality.

## Actions taken / evidence
1. Review loop: spawned read-only reviewer (`ReviewPhase1Ui`) over the uncommitted UI surface vs. plan PR-D + backend contracts. It returned 8 Important + 4 Minor findings (all addressed, none deferred silently):
   - match rows could not be added (empty value = delete bug; two-call rename race) → atomic `commit*(from,to,value,remove)`
   - no response-header editor → added (`response/headers` rows, pointer-anchored errors)
   - nested pointers unanchored (`/endpoints/0/match/query/<key>`) → per-control `aria-invalid`/`aria-describedby`
   - index-keyed endpoint cards leaked local state on remove → stable client keys + key-synced state
   - draft load guard keyed on revision only (cross-sandbox reuse) → `{sandboxId}:{revision}` key
   - save payload dropped `scenarios`/`assumptions`/`warnings` → full-definition clone preserved
   - mutation handlers crashed on native fetch errors → `toDisplayErrors` normalization + visible banners everywhere
   - `?status=ALL` divergence from plan default → explicit ACTIVE/ARCHIVED filter; server default now ACTIVE-only
   - missing pagination (both lists) → page/size controls (20/page)
   - request-log 6-column header vs 7-column rows → `Details` header added
   - weak field accessibility → labels + aria wiring across editor rows
   - production deep-link 404 → `SpaFallbackConfig` forward `/sandboxes/**` → `index.html` (dev shell file replaced by Vite build in Dockerfile stage 2)
2. TDD for every behavior fix: failing tests first (RED confirmed in output), then implementation, then green. Editor suite: 11 tests incl. cross-sandbox reload, network-error banners, invalid-body blocking, match/header add via UI events (`fireEvent.change`, not `.value=` assignment).
3. Debug notes worth remembering: (a) React 18+ batches *within* a task — the load-guard render-phase `setActionError(null)` landed AFTER the mutation's `onError` state in jsdom, wiping the fresh error; removing state wipes from the load guard fixed it. (b) An early `loaded.endpoints.map` crash on `definition:{}` stubs unmounted the whole tree, masquerading as "stuck on Loading" — definition loads now normalize shape. (c) react-hooks v7 lint (`static-components`, `refs`) forced hoisting `FieldError`/`KeyValueEditor` to module scope and a state-based key sequence (no ref writes in render).
4. Gates (all run locally, exit codes observed):
   - Web: `lint` 0 errors (2 pre-existing fast-refresh warnings), `typecheck` 0, `test` **27/27**, `build` exit 0.
   - Server: `./mvnw verify` → **Tests run: 20, Failures: 0** BUILD SUCCESS (adds `listDefaultExcludesArchivedAndAllIsExplicit`, `spaDeepLinkFallsBackToIndexHtml`; `DefinitionValidatorTests` moved into `dev.mockrift.sandboxes.service` for package-private access).
5. PR #8 opened with full evidence + risk notes: https://github.com/glennprays/mockrift/pull/8
6. Memory updated: `.agent/CURRENT_STATE.md` (Phase 1 delivered section + new risks), `.agent/TASKS.md` (P1-01/02/03 → DONE with PR links).

## Not done here (explicit)
- PR #8 not merged (protected branch, needs review/approval). Memory PR (`chore/100-p1-memory`) intentionally follows the PR #8 merge so CURRENT_STATE can reference the merge commit.
- No CI workflows (P0-04 deferred to Phase 4 by standing decision).
- New-test gaps: no Playwright E2E yet (Phase 4 golden flow covers it).

## Risks and unresolved questions
See CURRENT_STATE "Known risks" (republish remove+add window, SPA fallback route scope, TS7 lint pin, digest pinning).

## Next agent's first 3 steps
1. Read `AGENTS.md` → `.agent/*` docs; `git log --oneline -8` on `dev`.
2. Review/merge PR #8; then branch `chore/100-p1-memory` from updated `dev` to finalize handoff state.
3. Start P2-01 (per-instance state machine) from fresh `dev`: design the instance-state table and transition semantics (D-005 clock decision still open — propose real-clock + injectable test clock ADR) before any code.
