# Session Handoff — overwrite only after completing a session

## Session
Date: 2026-12-03. Agent: Main (omp). Plan: "Next steps after Phase 1" (merge PR #8 → PR A close-out → PR B management contract).

## Objective and scope
Land Phase 1 on `dev`, fix the four post-PR #8 defects, and resolve D-005 so P2-01 can be planned. No Phase 2 functionality.

## Actions taken / evidence
1. PR #8 merged: `gh pr view 8` → `MERGEABLE` / `CLEAN`; `gh pr merge 8 --merge --delete-branch` → `dev` @ 541cf20 (merge commit, same style as PRs #5–#7). `git pull --ff-only origin dev`.
2. Baseline on 541cf20: `./mvnw verify` → Tests run: 25, Failures: 0, BUILD SUCCESS; `make test-web` → lint 0 errors (2 pre-existing warnings), typecheck 0, 36/36, build exit 0.
3. Branch `fix/104-p1-closeout` from 541cf20, PR #9 → `dev` (open, not merged):
   - `3d73ad9` fix(runtime): deleted `ServingService.fallbackStub` (its `requestId` was fixed at install time). The listener catch-all is the only NO_MATCH source. Test-first: added a second `/s/serving-basic/nope` GET to `exactMatchTemplatedBodyAndFallback` asserting distinct UUID `requestId`s; observed red (`not to be equal to`) before the fix, green after. `republishDoesNotAccumulateStubs` now expects exactly 1 endpoint stub.
   - `2fe0653` perf(runtime): `SandboxRepository.findBySlug`; `RequestLogCapture.resolveSandboxId` no longer scans `findAll()`. `MockriftRequestLogTests` 4/4 green.
   - `b69f438` fix(scenario): payment example on schema 0.2. New `DefinitionValidatorTests`: `paymentExampleValidatesAgainstCurrentSchema` (observed red against the old 0.1-draft file with 3 schema violations, green on the new file) and `classpathSchemaMatchesContractFile`.
   - `f32aa27` docs(decisions): ADR-0006 (D-005 → GET returns committed state, injectable UTC Clock, fake clock + eventual assertions); OPEN_DECISIONS and `02-domain-and-data.md` updated.
4. Gates after the last code change on `fix/104-p1-closeout`: `cd apps/server && ./mvnw verify` → **Tests run: 27, Failures: 0, Errors: 0**, BUILD SUCCESS; `make test-web` → lint 0 errors (2 warnings), typecheck 0, **36/36**, build exit 0.

## Not done here (explicit)
- PR #9 not merged (left for review).
- PR B (`feat/105-management-contract`) follows: contract = implemented 14 operations, generated web types, client bound to contract paths.
- No CI workflows (P0-04 deferred to Phase 4).

## Risks and unresolved questions
See CURRENT_STATE "Known risks". ADR-0006 has no test evidence until P2-01.
