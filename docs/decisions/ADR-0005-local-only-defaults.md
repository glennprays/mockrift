# ADR-0005: Local-Only Defaults, Non-Loopback Warning, Deferred Auth

Status: **Accepted**  
Date: 2026-11-14  
Owners: glennprays

## Context and problem

D-003 (deployment posture) and D-007 (management authentication) interact: shipping full auth in Phase 0 stalls the first vertical slice behind a login screen, while shipping a network-exposed unauthenticated control plane violates the threat model (`docs/architecture/04-security-threat-model.md`).

## Decision

- Mockrift is **local-only by default**: `application.yml` sets `server.address: localhost`, so both the management/server port (8080) and the mock listener (8081) bind loopback unless explicitly overridden. Compose maps ports as `127.0.0.1:8080:8080` and `127.0.0.1:8081:8081` on the host; inside the container the app binds `0.0.0.0` via `SERVER_ADDRESS=0.0.0.0` and `MOCKRIFT_MOCK_LISTENER_BIND_ADDRESS=0.0.0.0` because container-internal exposure is bounded by the loopback-only host mapping and the internal-only database network.
- A startup listener (`LoopbackWarnListener`) logs a **WARN** when the server binds a non-loopback address while no authentication is configured. Phase 0 has no auth, so any non-default bind warns.
- Authentication is **deferred** to the Phase 4 hardening task (P4-02). No auth code ships in Phase 0. (Superseded in part by the P4-02 amendment below.)

## Alternatives and trade-offs

- **Auth from day one**: safest in the abstract, but blocks every Phase 0/1 slice behind credentials nobody needs for local use; the threat model scopes the MVP to local/private deployment.
- **Silently binding all interfaces**: unacceptable — an unauthenticated management API reachable on the LAN is the exact incident class the WARN exists to surface.

## Consequences, risks and migration

- The WARN is a tripwire, not protection: an operator who overrides the bind address accepts responsibility for exposure. README documents the override.
- When auth lands (P4-02), the listener's "no auth configured" condition gains its real predicate and this ADR is updated.

## Test/evidence of suitability

`LoopbackWarnListener` behavior exercised in the scaffold PR (container startup warns on `0.0.0.0` bind; local default bind does not). Compose port mappings reviewed against this ADR.

## Related PR/issues

- Resolves D-003 and D-007. Port defaults confirmed under D-004 (ADR-0003).

## Amendment 2026-12-04 (P4-02)

- Management auth is an **optional static bearer token** (`MOCKRIFT_ADMIN_TOKEN` -> `mockrift.security.admin-token`). When set, every `/api/*` and `/actuator/*` request must carry `Authorization: Bearer <token>` except `GET /api/v1/health` and `GET /actuator/health`; failures return the canonical 401 `UNAUTHORIZED` body. Comparison is constant-time and the value is never logged or echoed.
- `AdminTokenBindEnforcer` fails startup when no token is set and `server.address` is unset, unresolvable or non-loopback. `LoopbackWarnListener` remains the informational warning. Docker compose therefore requires a token.
- The mock listener stays a separate data plane, untouched by the token; WireMock admin stays rejected.
- No sessions, users or CSRF system in 0.1.0 (no cookies, so no CSRF surface).

## Amendment 2026-12-14 (DX-01: MOCKRIFT_* configuration surface)

- Operators configure Mockrift only with flat `MOCKRIFT_*` variables. The bind and port settings are
  `MOCKRIFT_BIND_ADDRESS` (default `127.0.0.1`; the image sets `0.0.0.0`), `MOCKRIFT_LISTENER_BIND_ADDRESS` (defaults to
  the former), `MOCKRIFT_PORT` and `MOCKRIFT_LISTENER_PORT`. Compose publishes both ports on `MOCKRIFT_HOST_BIND`
  (default `127.0.0.1`), so the host side stays loopback-only unless the operator opts out.
- The database is `MOCKRIFT_DATABASE_URL` > `DATABASE_URL` > `MOCKRIFT_DB_*` > the local default, translated by an
  environment post-processor placed just above the OS environment (command-line and test properties still win).
  Errors name the variable and never its value.
- `LoopbackWarnListener` now returns when authentication is configured; it warns only for a non-loopback bind with
  neither a team password nor an admin token. Messages use product language (no internal property names).
- No aliases for the retired names (`POSTGRES_PASSWORD`, `MOCKRIFT_MOCK_LISTENER_*`, `MOCKRIFT_PUBLIC_*_URL`,
  `SERVER_ADDRESS`): there were no deployments to migrate.
