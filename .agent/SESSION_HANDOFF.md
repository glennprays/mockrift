# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-13. Public launch: PR #49 (launch preparation) and #52 (Bouncy Castle 1.87) into `dev`, PR #51 promoted to
`main` with `release:minor`, which tagged `v0.1.0`, published the GHCR image and deployed the site. PR #57 and #58
shipped `v0.1.1` with the runtime OS upgrade (Trivy: 0 fixable CRITICAL/HIGH). The repository is
public. Old PR text with provider route names was neutralized before the visibility change.

## Verification (2026-12-13, branch head)
- Server: `./mvnw -q verify` EXIT 0; 28 test classes, 190 tests, 0 failures, 25 skipped (live agent tests without credentials).
- Web: `check:api`, `check:contrast` (52 pairs), lint (0 errors, 13 warnings), typecheck, 101 tests in 17 files, build.
- Site: `bun test` 11 pass; `bun run build` 10 pages, internal links ok. Browser checks at 1440 and 390 in both themes.
- Workflows: actionlint clean; release version logic exercised on a scratch repository.
- Screenshots from a throwaway stack (`mockrift-shots`, ports 28080/28081), removed with its volumes and image.

## Next action
1. Dependabot: #56 (actions) is reviewed and green but left open; merge it from the web UI or with a `workflow`-scoped token. #53 (Temurin 27) is declined. `dev` has unreleased dependency updates (#60, #61); promote with `release:patch` when ready.
2. Before deploying `main` over a pre-v2 database, take a backup with the matching master key (`/data/secret.key` unless `MOCKRIFT_SECRET_KEY` is set). V18 is destructive.
3. Checks the tests cannot give: the Google adapter's native API against the real service (needs a Google key).
4. Activity at 390px stacks rows where the design reference squeezes columns; decide whether to match it.
"X is editing" presence is out of scope by owner decision (ADR-0015).

## Environment
Needs JDK 25, Bun 1.4.2 and Docker (server tests use Testcontainers; `make golden` and screenshots use Compose). Run
`./mvnw verify` alone: a second Maven run compiling into `target/` under a running suite causes false failures. Unset
`MOCKRIFT_*` and `POSTGRES_PASSWORD` before running server tests. `apps/server/src/main/resources/static` appears when
the web build is copied in; it is gitignored.

## Risks
- V18 is destructive and irreversible.
- A pending agent action expires when its conversation is read or decided, not by a background job; a turn is synchronous.
- Webhook delivery is at-least-once; receivers must deduplicate on `Mockrift-Event-Id`.
- The release and container workflows have not run yet (no `v*` tag); the first `release:minor` promotion exercises them.
