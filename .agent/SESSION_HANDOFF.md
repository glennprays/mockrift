# Session Handoff — overwrite only after completing a session

## Session
Date/time: 2026-11-15 22:00 → 2026-11-16 01:30 (+07). Agent: Main (omp). Branch: `feat/103-p1-ui-editor` (PR #8, open → `dev`); commits `1e2aa72` (web UI), `63c7f5c` (server contract), `4833ffc` (memory), `e6f7d00` (server review fixes), `9e5ab02` (web review fixes).

## Objective and scope
Complete Phase 1 PR-D (management UI) and land two full independent-review waves: editor state correctness, error visibility, accessibility, list pagination/filter, production deep-link fallback, plus backend cross-layer defects the re-scan surfaced. No Phase 2 functionality.

## Actions taken / evidence
1. Review wave 1 (8 Important + 4 Minor, all fixed): match rows could not be added (empty value = delete bug; two-call rename race) → atomic `commit*(from,to,value,remove)`; no response-header editor → added; nested match pointers unanchored → per-control `aria-invalid`/`aria-describedby`; index-keyed endpoint cards leaked local state on remove → stable client keys; draft load guard keyed on revision only → `{sandboxId}:{revision}`; save payload dropped `scenarios`/`assumptions`/`warnings` → full clone; mutation handlers crashed on native fetch errors → `toDisplayErrors` normalization; `?status=ALL` divergence → explicit ACTIVE/ARCHIVED filter, server default ACTIVE-only; missing pagination → both lists; request-log column mismatch → `Details` header; weak accessibility → aria wiring; deep-link 404 → `SpaFallbackConfig`.
2. Review wave 2 (all fixed, TDD each):
   - `mutate` tail-sliced keys on remove (removed key `a` kept for remaining card) → filter at spliced index.
   - Validate stayed enabled with invalid body JSON → disabled like Save/Publish (regression added).
   - Cross-sandbox same-revision navigation rendered stale actionButtons and stale editor → `identityReady` gate on actions AND editor body; disabled-until-loaded test with a held draft fetch.
   - Save/Validate/Publish could run concurrently against one ETag → `saving` (any pending) disables all three; editor inputs sit in a `<fieldset disabled>` during any in-flight draft mutation so a post-snapshot edit cannot be clobbered by the response handler.
   - `currentDraftDefinition` masked empty name as `"mock"` → exact value preserved; server validator (minLength 1) reports it.
   - Nested `response/bodyJson/**` template errors summary-only → aggregated onto the body textarea (`aria-invalid`, aggregate `aria-describedby` element).
   - SandboxList stayed on a page that shrank away (Page 2 of 1) → derived `effectivePage` clamp + page reset on archive success (lint-compliant, no setState-in-effect).
   - SandboxHeader silently rendered `…` on 404/network → `role=alert` error state + test suite.
   - Playground hid body for GET/DELETE → always shown; request-log filters expose `aria-pressed`.
   - **Backend cross-layer**: `ServingService.fallbackStub` tagged stubs with slug while removal matched UUID → stale fallbacks survived republish/archive; fixed to UUID + `allSandboxStubs(UUID)` observation API; new listener-level catch-all (priority 20000) serves the documented 404 NO_MATCH envelope for any unmatched `/s/*` path so archive removes every sandbox stub without losing the envelope (both covered by stub-count assertions). `DefinitionValidator` whitelist lacked bare `{{uuid}}` despite the plan and error text → added; unit tests pin uuid/randomValue/now acceptance.
   - Committed `static/index.html` dev shell could produce duplicate/ambiguous packaged UI → moved to `src/test/resources/static/` (test-classpath only); packaged jars contain exactly one `index.html` (Vite build from Dockerfile stage 2).
3. TDD throughout: every fix has a failing-first regression (RED confirmed in captured output) except pure a11y attribute additions.
4. Final gates (all exit codes observed, 2026-11-16):
   - Web: `lint` 0 errors (2 pre-existing warnings), `typecheck` 0, `test` **33/33**, `build` exit 0.
   - Server: `./mvnw verify` → **Tests run: 23, Failures: 0** BUILD SUCCESS.
5. PR #8 updated: https://github.com/glennprays/mockrift/pull/8
6. Memory updated: CURRENT_STATE (Phase 1 section), TASKS (P1-01/02/03 DONE), SESSION_HANDOFF (this file).

## Debug notes worth remembering
- React 18+ batches within a task: a render-phase load-guard `setActionError(null)` landed *after* a mutation `onError` state update in jsdom, wiping the fresh error; load guards must not reset transient UI state.
- `definition:{}` stubs crashed `loaded.endpoints.map`, unmounting the tree — masqueraded as "stuck on Loading"; normalize loaded definitions.
- react-hooks v7 lint (`static-components`, `refs`, `set-state-in-effect`) shapes: hoist inner components to module scope; no ref writes in render; derive clamps instead of setState-in-effect.
- jsdom `fireEvent.change` on a disabled fieldset still dispatches — assert disabled state, not "value unchanged".
- WireMock archive semantics: per-sandbox fallback stubs + UUID metadata is brittle; listener-level catch-all (lowest priority) is the durable NO_MATCH envelope source.

## Not done here (explicit)
- PR #8 not merged (protected branch, needs review/approval). Memory PR (`chore/100-p1-memory`) follows the merge.
- No CI workflows (P0-04 deferred to Phase 4 by standing decision).
- Sandbox create remains an inline form, not the design doc's dialog (visual-spec preference; runtime fine — deferred to a design pass).
- No Playwright E2E yet (Phase 4 golden flow).

## Risks and unresolved questions
See CURRENT_STATE "Known risks".
