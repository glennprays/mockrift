# Session Handoff — overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-04. Delivered P0-04 (PR #22, merged into `dev` @ 37d5d3d) and P4-02 (PR #23, `feat/117-p4-02-security-release`, open against `dev`).

## Where things stand
- CI: `.github/workflows/ci.yml` (`server`, `web`, `secrets`) is required by ruleset `protect-main-dev`. No golden job; `make golden` is local-only.
- P4-02: optional bearer admin token, fail-closed non-loopback bind, contract 0.7.0, web token settings, pinned image digests, README `## Limits`. Verified: server 163/163, web 81/81, tokenized `make golden` passed.
- Remaining: P3-03 (AI evaluation suite). Deferred by the owner until the UI redesign: `dev -> main` promotion, `v0.1.0` tag, GHCR, SBOM/scan, backup/restore docs.

## Next action
Merge PR #23 once its `server`, `web`, `secrets` checks are green, then plan the UI redesign. Preserve the wire contract during it (`Authorization: Bearer`, `UNAUTHORIZED`, health exemptions). Owner still needs the manual live-provider checks for P3-01/P3-02 via Settings.

## Environment
Homelab (`ssh homelab`): Java 25 in `~/.local/jdk`, Bun in `~/.bun`; `export PATH=~/.local/jdk/bin:~/.bun/bin:$PATH`. Docker needed for server tests and `make golden`. `gh` is authenticated. `make up` needs `MOCKRIFT_ADMIN_TOKEN` in `.env`.

## Risks
Accepted residuals (threat model): AI chat redirect policy and DNS-rebinding window; single static token, no per-user audit; no retention purge for request logs.
