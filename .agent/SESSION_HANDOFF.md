# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-13. Public launch preparation on branch `chore/public-launch-prep` from `dev` (`dd8af24`): repository
tidy, brand assets, README, release/GHCR/Pages workflows (ADR-0019) and the `site/` generator. The repository stays
private and no tag was created.

## Verification (2026-12-13, branch head)
- Server: `./mvnw -q verify` EXIT 0; 28 test classes, 190 tests, 0 failures, 25 skipped (live agent tests without credentials).
- Web: `check:api`, `check:contrast` (52 pairs), lint (0 errors, 13 warnings), typecheck, 101 tests in 17 files, build.
- Site: `bun test` 11 pass; `bun run build` 10 pages, internal links ok. Browser checks at 1440 and 390 in both themes.
- Workflows: actionlint clean; release version logic exercised on a scratch repository.
- Screenshots from a throwaway stack (`mockrift-shots`, ports 28080/28081), removed with its volumes and image.

## Next action
1. D-010 closed by ADR-0020 (owner accepted the name after an informal check).
2. Before deploying a new `main`, confirm a database backup and the matching master key (`/data/secret.key` unless
   `MOCKRIFT_SECRET_KEY` is set). V18 is destructive; V19 adds one column and a backfill.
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
