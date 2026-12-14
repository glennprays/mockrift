# Session Handoff - overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-14. Site and docs (SITE-02, branch `feat/site-docs-og-gallery`): a minimal JetBrains-style share card
(logo, "API mocking, with an agent.", angled slabs with an amber rift), og:image:alt and Twitter tags, a three-column
footer without More tools, "Inside the workbench." gallery (Endpoint editor, Live traffic, Scenarios; dark/light by CSS;
native dialog lightbox), PostgreSQL named as a separate container, and nine guides (new Configuration and deployment,
Troubleshooting). Earlier: PR #63 (SITE-01) and PR #64 (promotion to `main` without a release label).

## Verification (2026-12-14, branch head)
- Site: `bun test` 16 pass; `bun run build` 12 pages, internal links ok; each of the three commits builds and tests green on its own.
- WebKit, 1440x900: gallery tabs (click, ArrowRight), lightbox opens the theme's PNG, closes on Esc and backdrop, fits the viewport; theme toggle swaps dark to light screenshots; footer 3 columns; no console errors.
- WebKit, 390x844, dark and light: `scrollWidth === clientWidth` on `/`, `/docs/`, `/docs/configuration/`, `/docs/troubleshooting/`, `/404.html`; footer brand spans above two columns.
- No-JS render: first gallery tab and screenshot only, inactive tabs hidden, trigger inert, no Expand badge.
- Screenshots `screenshot-traffic-dark.png`, `screenshot-scenarios-{dark,light}.png` from a throwaway `mockrift-shots` stack on `v0.1.1` (ports 28080/28081, bun receiver); stack, volumes and pulled image removed.
- Server and web were not rerun (no changes under `apps/`).

## Next action
1. Dependabot: #56 (actions) is reviewed and green but left open; merge it from the web UI or with a `workflow`-scoped token. #53 (Temurin 27) is declined. `dev` has unreleased dependency updates (#60, #61); promote with `release:patch` when ready (#60 and #61 reached `main` through PR #64 but are not in a release).
2. Before deploying `main` over a pre-v2 database, take a backup with the matching master key (`/data/secret.key` unless `MOCKRIFT_SECRET_KEY` is set). V18 is destructive.
3. Checks the tests cannot give: the Google adapter's native API against the real service (needs a Google key).
4. The Traffic capture shows a state change on the record created by the 402 `insufficient-balance` call (`v0.1.1`): `use_response` still runs the create data action. Decide whether a scenario that swaps the response should skip the data action.
5. Activity at 390px stacks rows where the design reference squeezes columns; decide whether to match it.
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
