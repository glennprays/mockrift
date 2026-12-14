# Changelog

All notable changes to Mockrift are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow [Semantic Versioning](https://semver.org/).
Releases are tagged from `main` by the release workflow; GitHub Releases carry the full list of merged pull requests.

## [Unreleased]

## [0.1.0] - 2026-12-14

First public release: the Workbench v2 model.

### Added
- Workbench: open a tab, write what the provider answers, Send it in your own preview session, and Save. Save is live;
  every save is a revision with a full snapshot compiled in the same transaction, and a save that cannot compile
  changes nothing.
- Endpoints with ordered responses, rules on header, query, path or body, delays, and `{{request.*}}`, `{{record.*}}`
  and `{{records}}` templates.
- Resources with states, initial records and state changes triggered by time, by a call or by a scenario.
  Idempotency keys per endpoint.
- Sessions: records belong to the `Mockrift-Session` header value, so parallel tests never share data.
- Scenarios: `Mockrift-Scenario` changes one call; a for-everyone activation changes every call until it is turned off.
  Status bar and Scenarios page update over server-sent events.
- Webhooks: HMAC-SHA256 signed, at-least-once delivery with a stable `Mockrift-Event-Id`, retries with backoff,
  default-deny host allowlist, no redirects.
- Traffic: one feed of calls, state changes and webhook deliveries, with filters, detail and "Create endpoint from
  this call".
- CI API by mock address: reset a session, read records and calls, wait for a webhook delivery.
- Import from OpenAPI 3 and Postman v2.1 (file, text or URL); export to both. Four built-in templates, including
  Payment transfer.
- Optional agent with OpenAI-compatible, OpenAI, Anthropic and Google providers. Proposals open as unsaved tabs;
  runtime actions wait for Allow or Deny; resetting shared data always asks. One writer per conversation.
- Team password sign-in with CSRF protection, hashed API tokens, optional admin token, Activity trail.
- Generated master key for encrypted provider keys and signing secrets (`/data/secret.key`).
- Single container image with a separate PostgreSQL 18, digest-pinned base images, non-root runtime.
- Configuration is flat `MOCKRIFT_*` environment variables only. The database comes from `MOCKRIFT_DATABASE_URL`,
  `DATABASE_URL` or `MOCKRIFT_DB_HOST`/`PORT`/`NAME`/`USER`/`PASSWORD`/`SSLMODE`; ports from `MOCKRIFT_PORT` and
  `MOCKRIFT_LISTENER_PORT`; the host bind from `MOCKRIFT_HOST_BIND`.
- Several public domains: comma-separated `MOCKRIFT_URL` (Workbench origins for CSRF checks and Secure cookies) and
  `MOCKRIFT_LISTENER_URL` (mock base URLs, matched to the domain in use and used in Postman/OpenAPI exports).
  Settings lists every mock URL.
- Zero-clone deployment: copy a `docker-compose.yml` and `.env`, then `docker compose up -d` pulls
  `ghcr.io/glennprays/mockrift`; `compose.build.yaml` builds from source for contributors. The healthcheck follows
  `MOCKRIFT_PORT`.
- A `Mockrift ready` startup summary (addresses, database `host:port/db`, auth mode, webhook hosts) with no secrets.
- Documentation in ten guides, including Docker deployment (bundled or external PostgreSQL, `docker run`, backups)
  and Configuration (every variable, Caddy and Nginx examples).
- Release automation: label-driven tags on `main`, GitHub Releases, multi-arch GHCR image with provenance, SBOM and a
  Trivy scan; documentation site at https://mockrift.glennprays.com.

### Security
- The runtime image runs `apt-get upgrade`, so releases include OS fixes published after the pinned base image
  (clears CVE-2026-136270 in glibc).
- Bouncy Castle 1.87 for Argon2id hashing (fixes a critical Name Constraints bypass and a high ASN.1 issue present
  in 1.84).

### Removed
- The pre-v2 sandbox model (sandboxes, drafts, publish, fault switches, runs and instances). Migration V18 drops its
  tables on first start; back up first if that data matters.

[Unreleased]: https://github.com/glennprays/mockrift/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/glennprays/mockrift/releases/tag/v0.1.0
