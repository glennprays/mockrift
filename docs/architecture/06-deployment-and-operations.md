# Deployment and Operations

## Packaging
One Mockrift application image. Vite builds the SPA, Maven packages it into the Spring Boot jar, and a JRE-only image
runs one JVM that hosts the management API and UI (port 8080) and the mock listener (port 8081). PostgreSQL runs as a
separate container with its own volume. Bun and Node are not in the runtime image.

## Build stages (`infra/docker/Dockerfile`)
`oven/bun:1.4` (web build) -> `maven:3.9-eclipse-temurin-25` (server build) -> `eclipse-temurin:25-jre` (runtime,
uid 1001, `/data` volume). Every base image is pinned by digest. Dependabot proposes digest updates weekly.

## Ports and network
- `8080`: UI and `/api/v1`. Keep it private; it is the control plane.
- `8081`: mock listener, `/s/{slug}/...` only; the embedded engine's admin routes answer 401.
- `5432`: PostgreSQL on the internal Compose network only.
- Outbound webhooks go only to hosts in `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS` (empty means none).

Compose publishes `MOCKRIFT_PORT` (8080) and `MOCKRIFT_LISTENER_PORT` (8081) on `MOCKRIFT_HOST_BIND` (default `127.0.0.1`). Inside the container the server binds `0.0.0.0`, so it refuses to start
without `MOCKRIFT_ADMIN_TOKEN` or a team password (ADR-0005, ADR-0011).

## Install
```bash
cp .env.example .env    # set MOCKRIFT_DB_PASSWORD and MOCKRIFT_ADMIN_TOKEN or MOCKRIFT_TEAM_PASSWORD
docker compose up -d    # pulls ghcr.io/glennprays/mockrift:${MOCKRIFT_IMAGE_TAG:-latest}
make up                 # contributors: adds compose.build.yaml and builds this checkout
curl -s http://localhost:8080/api/v1/health
curl -s http://localhost:8081/s/__health
```

## Reverse proxy
If you put Mockrift behind a proxy, route the UI/API and the listener as two hosts (for example `studio.example.test`
and `mock.example.test`) so mock clients never reach `/api/v1`. Add TLS, access logs with header redaction and rate
limits at the proxy. Set `MOCKRIFT_URL` and `MOCKRIFT_LISTENER_URL` (comma-separated for several domains) so CSRF origin
checks, Secure cookies, copyable mock URLs and exports use the public addresses. Public multi-tenant hosting is not supported.

## Startup and shutdown
Schema migrations run once at startup (Flyway). The database comes from `MOCKRIFT_DATABASE_URL`, `DATABASE_URL` or
`MOCKRIFT_DB_*`, translated by `MockriftEnvironmentPostProcessor`; a `Mockrift ready` log block names the addresses,
the database `host:port/db` and the auth mode without secrets. The health endpoint answers after the database and listener are ready.
On shutdown the delivery worker stops claiming new webhook jobs (Compose allows 45s via `stop_grace_period`). A job
interrupted mid-delivery keeps its lease; once the lease expires (60s) the next running instance delivers it again, so a
receiver may see it twice and should deduplicate on `Mockrift-Event-Id`.

## Backup and restore
Two things must be backed up together:

1. The database: `docker compose exec postgres pg_dump -U mockrift -Fc mockrift > mockrift.dump`
2. The master key: `docker compose cp mockrift:/data/secret.key ./secret.key` (skip if you set `MOCKRIFT_SECRET_KEY`;
   back up that value instead).

Without the matching key, stored provider keys and webhook signing secrets cannot be decrypted and the server refuses to
start rather than overwrite them (ADR-0012).

Restore into a fresh stack:

```bash
docker compose up -d postgres
docker compose exec -T postgres pg_restore -U mockrift -d mockrift --clean --if-exists < mockrift.dump
docker compose create mockrift && docker compose cp ./secret.key mockrift:/data/secret.key
docker compose up -d mockrift
```

Migrations only move forward. To roll back an upgrade, restore the backup taken before it and run the previous image.
V18 (the Workbench v2 cutover) permanently drops pre-v2 sandbox data.

## Release and images (ADR-0019)
- Feature PRs target `dev`. A `dev -> main` PR carries exactly one of `release:major`, `release:minor` or
  `release:patch`.
- On merge, `release.yml` tags `vX.Y.Z` on `main` and creates a GitHub Release with generated notes.
- `container.yml` then builds `linux/amd64` and `linux/arm64`, pushes `ghcr.io/glennprays/mockrift:vX.Y.Z`, `:vX.Y`,
  `:latest` and `:sha-<short>`, attaches build provenance and an SPDX SBOM, and records a Trivy scan.
- `pages.yml` rebuilds https://mockrift.glennprays.com so the site shows the new tag.

Pin a version tag in production Compose files; `latest` is for trying Mockrift out.

## Split criteria (future only)
Split the listener into its own image only when independent scaling of mock traffic, tenant isolation or a separate
release cadence is demonstrated.

## Before exposing beyond a private network
Ingress auth, TLS, rate limits, an egress firewall, a reviewed webhook allowlist, secret management, backups with a
tested restore, and an incident contact. Mockrift's threat model is a self-hosted team tool, not a public service.
