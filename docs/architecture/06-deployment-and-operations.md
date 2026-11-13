# Deployment and Operations Plan

## Packaging choice
**One Mockrift application image**: Vite builds static SPA; Maven packages static assets into Spring Boot resources; JRE-only final image runs a single JVM hosting admin listener and mock listener. **PostgreSQL separate container/service** with persistent volume. Bun/Node not needed in production.

## Ports/network
- `8080`: dashboard static assets + `/api/v1` admin API; private ingress/auth.
- `8081`: mock data-plane listener `/s/{slug}/...`, separately routable and rate-limited.
- `5432`: PostgreSQL on internal container network only, no public host binding.
- Outbound webhooks: restricted allowlisted destinations by default; explicit private dev opt-in.

## Build stages
`oven/bun:<pinned>` -> `maven:<pinned>-eclipse-temurin-21` -> `eclipse-temurin:21-jre` (pin actual image digests in implementation). CI runs tests first, then builds, scans and tags immutable image `ghcr.io/<owner>/mockrift:<semver>` plus commit SHA. Never deploy `latest` in production docs.

## Developer installation
`cp .env.example .env` with safe local defaults then `docker compose up -d --build`; open `http://localhost:8080`; mock listener `http://localhost:8081`. Compose should define DB healthcheck, app depends_on healthy DB, persistent DB volume, non-root app user, JVM memory resource cap and graceful-stop timeout.

## Reverse proxy production template
Use separate `studio.example.test` and `mock.example.test`; Traefik frontends route ports 8080 and 8081 respectively. TLS, auth, access logs with redaction, rate limiting. Dashboard must not be protected by a rule that blocks intended mock clients, and mock traffic must not share unrestricted admin API routes.

## Startup/shutdown
Migrations run once with Flyway. App readiness only after DB and mock listener ready. Shutdown: stop accepting new jobs, allow bounded in-flight deliveries, release leases, close clients cleanly. Expose liveness/readiness and metrics (private).

## Persistent state and disaster recovery
Back up PostgreSQL and test restoration. Never keep durable callback schedules only in JVM memory. Set retention for logs/payloads. Write migration rollback/forward plan, avoid destructive DDL without backup and explicit approval.

## CI/CD promotion
PR -> `dev`: static checks/tests; dev image by commit SHA. `dev` -> `main`: release PR, changelog, full CI+security+E2E, human approval; tag semantic version and publish immutable GHCR image. Docker image tags and release artifacts correspond to git SHA.

## Split criteria (future only)
Separate runtime image when independently scaling simulated request traffic, isolating untrusted tenants, protecting admin latency, or separate release cadence is demonstrated. Do not preemptively split just to use microservices.

## Checklist before public access
Ingress auth, API keys/authorization, egress enforcement, SSRF regression suite, rate quotas, TLS/certs, secret management, audit, dependency scan, backup, incident response, multi-tenant threat model.
