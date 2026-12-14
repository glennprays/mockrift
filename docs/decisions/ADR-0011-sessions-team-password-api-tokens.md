# ADR-0011: Team Password, Server-Side Sessions and Named API Tokens

Status: **Accepted**  
Date: 2026-12-05  
Owners: glennprays

## Context and problem

ADR-0005 shipped one static admin bearer token pasted into the browser. The redesign targets a team on a staging server: a token in browser storage is readable by any XSS, and nothing says who did what. The owner chose one team password plus a display name at sign-in, named scoped tokens for CI, and an Activity trail.

## Decision

- **Team password.** One Argon2id hash (Spring Security crypto + Bouncy Castle, OWASP minimum profile 19 MiB / 2 iterations / 1 lane) in `team_credentials`. `MOCKRIFT_TEAM_PASSWORD` bootstraps it only when no hash is stored; afterwards the stored hash wins. Nothing is generated or logged. A shared (non-loopback) deployment with neither a stored password nor an admin token fails startup (`AdminTokenBindEnforcer`). Minimum 12 characters.
- **Sessions.** `POST /api/v1/session {name,password}` creates a row in `auth_sessions`; the browser gets a 256-bit opaque id in an `HttpOnly; SameSite=Lax; Path=/` cookie, `Secure` unless the request is plain HTTP to a loopback peer on a loopback host. Only the SHA-256 of the id is stored. Idle expiry 12 h, absolute 7 d. Changing the password, or "sign everyone out", deletes every session in the same transaction.
- **CSRF.** Cookie-authenticated writes need the session's CSRF token in `X-CSRF-Token` (constant-time compare) and, when an `Origin` header is present, an origin equal to the configured public management origin or to the request's own `Host` and scheme. Reads and bearer calls skip both. Forwarded headers are never trusted: HTTPS is known only from the connection or from `MOCKRIFT_PUBLIC_MANAGEMENT_URL`.
- **Brute force.** Failed sign-ins are limited per remote address (5 / 5 min) and globally (60 / 5 min), checked before hashing so the Argon2 cost cannot be abused. In memory per JVM, address map capped at 10 000. Excess answers 429 `TOO_MANY_ATTEMPTS` with `Retry-After`.
- **API tokens.** `mrk_` + 256 random bits, stored as SHA-256 (a fast hash is sufficient for high-entropy secrets), shown once, unique active name (case-insensitive), revocable, `last_used_at` refreshed at most once a minute. A token cannot manage `/api/v1/access/*`. The legacy `MOCKRIFT_ADMIN_TOKEN` keeps working unchanged and is attributed as `admin-token`.
- **No authentication configured** (no password, no admin token): loopback-only local default as before; the caller is `local`.
- **Activity.** `activity` is append-only (a trigger rejects UPDATE and DELETE), written by the service layer inside the mutation's transaction, with no foreign key to mocks so the trail outlives them. Detail keys that look like credentials are dropped and values are cut; session ids, passwords, tokens, signing secrets and model keys are never passed in.
- Preserved: `/api/v1/health` and `/actuator/health` exemptions, the canonical `/api` error envelope, and bearer clients (only the 401 message text changed to "authentication is required").

## Alternatives considered

- Spring Security filter chain: a large surface for one password and one cookie; the hand-written filter is ~150 lines and tested. Only `spring-security-crypto` is added.
- JWT sessions: cannot be revoked on password change without a server list anyway.
- bcrypt/PBKDF2: weaker against GPUs than Argon2id.
- Per-user accounts: not requested; the display name is a label, not an identity.

## Consequences and migration

Flyway V8 adds the tables. Existing deployments keep working with their admin token; setting `MOCKRIFT_TEAM_PASSWORD` turns on browser sign-in. Rollback: the new tables are additive; removing the password row returns an admin-token deployment to its previous behaviour. The password and sessions are lost with the database, never with the key volume.

## Amendment 2026-12-14 (DX-01: several public domains)

- `MOCKRIFT_URL` (replacing `MOCKRIFT_PUBLIC_MANAGEMENT_URL`) is a comma-separated list of Workbench origins, normalized
  to lowercase scheme and host with default ports dropped. A cookie-authenticated write passes the Origin check when its
  Origin is any listed origin or the same-origin Host fallback; anything else is `403 CSRF_REJECTED`.
- The Secure cookie flag is decided per request: a listed origin for the addressed host decides; an unlisted host is
  Secure when any listed origin is HTTPS. Forwarded headers are still never read.
- `MOCKRIFT_LISTENER_URL` (replacing `MOCKRIFT_PUBLIC_LISTENER_URL`) lists mock base URLs. Server info, the Workbench
  and Postman/OpenAPI exports use the one matching the addressed host (exact host, then same parent domain, else the
  first). Exports previously ignored the configured URL; they now use it.
- Invalid entries (no http/https scheme, userinfo, query or fragment) fail startup naming the variable.
- `TeamPasswordService` logs at INFO when `MOCKRIFT_TEAM_PASSWORD` is set but a stored password already exists (the
  stored one is kept); the value is never logged.
