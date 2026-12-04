# Session Handoff — overwrite only after completing a session

Earlier session logs are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-04. Delivered P0-04 (PR #22, merged into `dev` @ 37d5d3d) and P4-02 (PR #23); both merged, `dev` promoted to `main` (PR #24, no tag) and synced back (PR #25).

## Where things stand
- CI: `.github/workflows/ci.yml` (`server`, `web`, `secrets`) is required by ruleset `protect-main-dev`. No golden job; `make golden` is local-only.
- P4-02: optional bearer admin token, fail-closed non-loopback bind, contract 0.7.0, web token settings, pinned image digests, README `## Limits`. Verified: server 163/163, web 81/81, tokenized `make golden` passed.
- P3-03 delivered in PR #26 (eval suite + AI chat), retention + body caps in PR #27; both merged into `dev`. Deferred by the owner until the UI redesign: `dev -> main` promotion, `v0.1.0` tag, GHCR, SBOM/scan, backup/restore docs.

## Next action
Live eval done (18/20 with `cx/gpt-5.6-luna`, threshold 60%). Then plan the UI redesign. Preserve the wire contract during it (`Authorization: Bearer`, `UNAUTHORIZED`, health exemptions). Owner still needs the manual live-provider checks for P3-01/P3-02 via Settings.

## Environment
Homelab (`ssh homelab`): Java 25 in `~/.local/jdk`, Bun in `~/.bun`; `export PATH=~/.local/jdk/bin:~/.bun/bin:$PATH`. Docker needed for server tests and `make golden`. `gh` is authenticated. `make up` needs `MOCKRIFT_ADMIN_TOKEN` in `.env`.

## Risks
Accepted residuals (threat model): AI chat redirect policy and DNS-rebinding window; single static token, no per-user audit.

## 2026-12-04 redesign session
Merge order: #35 into `dev`, retarget #36 to `dev`, merge, retarget #37, merge. #33 is stage 1 and should merge first if still open. Run the full server suite and web checks after each merge; contract test `managementContractListsExactlyTheImplementedOperations` fails if code and `contracts/management-openapi.yaml` drift.
Owner steps: connect a real provider key in Settings and try the agent once per provider type (anthropic and google are untested against the real APIs); review the redesigned UI in a browser. Stage 7 items still open: final `dev -> main` promotion, tag, SBOM/scan (deferred by the owner earlier).
