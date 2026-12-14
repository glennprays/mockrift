# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-14. DX-01 (branch `feat/dx-config-domains`): stack-agnostic `MOCKRIFT_*` configuration with database URL
or split fields, several public domains for the Workbench and the mock port (export URL bug fixed), clean startup
messages and a `Mockrift ready` summary, image-first Compose with a build overlay, ten guides, and a single `0.1.0`
changelog in preparation for deleting `v0.1.0`/`v0.1.1` and re-cutting `v0.1.0`. SITE-02 closed (PR #65, #66).

## Verification (2026-12-14, branch head)
- Server: `./mvnw -q verify` exit 0, 406 tests, including `MockriftEnvironmentPostProcessorTests`, `PublicUrlsTests`,
  `MultiDomainTests` (second origin accepted, other origin `403 CSRF_REJECTED`, exports use the matching listener URL),
  `SessionCookieTests` multi-domain cases, and `AdminTokenBindEnforcerTests` (no warning with a token; startup from
  `MOCKRIFT_DATABASE_URL` alone with a credential-free summary).
- Web: check:api, check:contrast, lint (0 errors), typecheck, 102 tests, build.
- Site: `bun test` 17 pass; build 13 pages, links ok; WebKit 1440x900 and 390x844, dark and light, on
  `/docs/docker-deployment/` and `/docs/configuration/`: `scrollWidth === clientWidth`, no console errors.
- Docker: see the PR for the golden flow and the external-database, custom-port, multi-domain container smoke.

## Next action
1. Finish DX-01 shipping: PR into `dev`, delete releases/tags `v0.1.1` and `v0.1.0`, promote `dev` to `main` with
   `release:minor`, confirm tag `v0.1.0`, GHCR image and site. A stale `:v0.1.1` GHCR tag may remain (needs
   `delete:packages`; delete it in the Packages UI).
2. Dependabot #56 (actions) is green but open; #53 (Temurin 27) is declined.
3. The Google adapter's native API against the real service (needs a Google key).
4. Decide whether a scenario that swaps the response (`use_response`) should skip the create data action.
5. Activity at 390px stacks rows where the design reference squeezes columns; decide whether to match it.

## Environment
Needs JDK 25, Bun 1.4.2 and Docker (server tests use Testcontainers; `make golden` and screenshots use Compose). Run
`./mvnw verify` alone: a second Maven run compiling into `target/` under a running suite causes false failures. Unset
`MOCKRIFT_*` and `DATABASE_URL` before running server tests. `apps/server/src/main/resources/static` appears when
the web build is copied in; it is gitignored.

## Risks
- V18 is destructive and irreversible.
- A pending agent action expires when its conversation is read or decided, not by a background job; a turn is synchronous.
- Webhook delivery is at-least-once; receivers must deduplicate on `Mockrift-Event-Id`.
- Deleting `v0.1.0`/`v0.1.1` and re-cutting `v0.1.0` rewrites public release history; approved by the owner because there are no users yet.
