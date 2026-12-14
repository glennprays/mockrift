---
title: Configuration and deployment
description: Every .env variable, Docker Compose setup, reverse proxy HTTPS rules, advanced server settings, and backups.
order: 3
---

Mockrift is configured with environment variables. The `.env` file next to `compose.yaml` holds the ones most teams
change; everything else has a working default.

## The two-container stack

`compose.yaml` runs two containers on a private network:

| Service | Image | Storage | Notes |
|---|---|---|---|
| `mockrift` | `ghcr.io/glennprays/mockrift` (JRE 25, runs as uid 1001) | `/data` on the `mockrift-data` volume | Workbench and management API on `8080`, mock listener on `8081`, plus the background workers |
| `postgres` | `postgres:18-alpine` | `/var/lib/postgresql` on the `pgdata` volume | Reachable only on the internal network; no port is published |

The ports are published on loopback only: `127.0.0.1:8080:8080` and `127.0.0.1:8081:8081`. Edit the `ports:` lines
in `compose.yaml` to change the host ports.

Published image tags:

| Tag | Meaning |
|---|---|
| `:vX.Y.Z` | One release. Pin this in production. |
| `:vX.Y` | The newest patch of a minor line |
| `:latest` | The newest release |
| `:sha-<short>` | The exact commit the image was built from |

`make up`, `make down`, `make logs` and `make ps` wrap the matching `docker compose` commands.

## Environment variables

| Variable | Default | What it does |
|---|---|---|
| `POSTGRES_PASSWORD` | required | Database password, used by both `postgres` and `mockrift`. Generate one with `openssl rand -hex 24`. |
| `MOCKRIFT_ADMIN_TOKEN` | empty | Bearer token for scripts and CI. Required unless a team password is set (see below). Generate with `openssl rand -hex 32`. |
| `MOCKRIFT_TEAM_PASSWORD` | empty | Browser sign-in password, 12 to 128 characters. Required unless an admin token is set. Seeds the stored Argon2id hash on first start only; change it later in **Settings > Access**. |
| `MOCKRIFT_SECRET_KEY` | empty | Master key that encrypts provider API keys and webhook signing secrets: base64 of 32 bytes (`openssl rand -base64 32`). Empty means Mockrift generates `${MOCKRIFT_DATA_DIR}/secret.key` on first start. |
| `MOCKRIFT_DATA_DIR` | `./data` | Where the generated `secret.key` lives. `compose.yaml` sets it to `/data`. |
| `MOCKRIFT_SERVER_NAME` | empty | Label shown in the workbench top bar. Empty shows `Mockrift`. |
| `MOCKRIFT_PUBLIC_MANAGEMENT_URL` | empty | Public origin of the workbench and API, used in copyable snippets. Required for HTTPS behind a proxy (see below). |
| `MOCKRIFT_PUBLIC_LISTENER_URL` | empty | Public base URL of the mock listener, used by **Copy URL** and in exports. |
| `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS` | empty (deny all) | Comma-separated hostnames that webhooks and URL imports may reach. Use `host.docker.internal` for a receiver on the Docker host. Read at startup, so restart after changing it. |
| `MOCKRIFT_REQUEST_LOG_RETENTION` | `7d` | Calls and state changes older than this are purged. |
| `MOCKRIFT_MAX_BODY_BYTES` | `5242880` (5 MiB) | Largest management API request body. Larger bodies get `413 PAYLOAD_TOO_LARGE`. |
| `MOCKRIFT_LISTENER_MAX_BODY_BYTES` | `1048576` (1 MiB) | Largest mock listener request body, checked against `Content-Length`. |

After editing `.env`, apply it with `docker compose up -d`.

### The startup authentication rule

Mockrift refuses to start when the management server listens on a non-loopback address and neither
`MOCKRIFT_ADMIN_TOKEN` nor a team password (stored, or seeded from `MOCKRIFT_TEAM_PASSWORD`) is set. The container
always listens on `0.0.0.0` inside Docker, so one of the two is required with Compose.

When you run the server directly on your machine bound to loopback only, it may start with neither. It is then open to
anyone on that machine, and Activity records the actor as `Local`.

## Reverse proxy and HTTPS

To share Mockrift with a team, put a TLS-terminating reverse proxy in front of it:

- Route port `8080` (control plane) and port `8081` (mock listener) on **separate hostnames**, for example
  `mockrift.internal.example` and `mocks.internal.example`. Mock callers then never reach `/api/v1`.
- **Mockrift never reads `X-Forwarded-*` or `Forwarded` headers.** Behind TLS termination the browser sends an
  `https://` Origin while Mockrift sees plain HTTP, so you must set `MOCKRIFT_PUBLIC_MANAGEMENT_URL` to the public
  `https://...` origin. Otherwise cookie-authenticated writes fail with `403 CSRF_REJECTED`.
- Set `MOCKRIFT_PUBLIC_LISTENER_URL` so copyable URLs and exports show the public listener address.
- Add TLS, rate limits and header redaction at the proxy.

```bash
# .env
MOCKRIFT_PUBLIC_MANAGEMENT_URL=https://mockrift.internal.example
MOCKRIFT_PUBLIC_LISTENER_URL=https://mocks.internal.example
```

Mockrift is a private team tool. It is not built to be a public, multi-tenant host.

## Advanced server settings

The server reads more settings than `.env` exposes. `compose.yaml` does not forward them from `.env`, so add them
directly under `services.mockrift.environment:` in `compose.yaml`, written in upper case with underscores (Spring's
relaxed binding):

```yaml
services:
  mockrift:
    environment:
      MOCKRIFT_AGENT_MAX_STEPS: 12
      MOCKRIFT_SIMULATION_SESSION_IDLE: 48h
```

### Listener and live updates

| Property | Default | What it does |
|---|---|---|
| `mockrift.mock-listener.port` | `8081` | Listener port. `0` picks a free port. |
| `mockrift.events.max-subscribers` | `200` | Open live-update streams (`/api/v1/events`) at once |
| `mockrift.events.timeout-ms` | `300000` | How long one live-update stream stays open before the browser reconnects |

### Sessions and sign-in

| Property | Default | What it does |
|---|---|---|
| `mockrift.security.session.idle` | `12h` | Browser sign-in ends after this long without use |
| `mockrift.security.session.absolute` | `7d` | Browser sign-in ends after this long regardless |
| `mockrift.security.login.max-failures-per-address` | `5` | Failed sign-ins per address within the window |
| `mockrift.security.login.max-failures-global` | `60` | Failed sign-ins in total within the window |
| `mockrift.security.login.window` | `5m` | The sign-in rate limit window |

### AI and agent

| Property | Default | What it does |
|---|---|---|
| `mockrift.ai.timeout` | `120s` | Time limit for one model call |
| `mockrift.ai.models-timeout` | `15s` | Time limit for listing a provider's models |
| `mockrift.agent.max-concurrent-turns` | `4` | Agent turns running at once across the server |
| `mockrift.agent.max-steps` | `8` | Tool steps in one agent turn |
| `mockrift.agent.max-rows` | `30` | Rows one read tool returns to the model |
| `mockrift.agent.max-tokens` | `4000` | Output tokens per model call |
| `mockrift.agent.max-act-calls` | `20` | Actions one conversation may request |
| `mockrift.agent.max-message-chars` | `8000` | Longest message you can send to the agent |
| `mockrift.agent.pending-ttl` | `10m` | How long an approval card waits before it expires |

### Simulation and workers

| Property | Default | What it does |
|---|---|---|
| `mockrift.simulation.max-sessions-per-mock` | `500` | Sessions one mock may hold. More gets `429 too_many_sessions`. |
| `mockrift.simulation.session-idle` | `24h` | Idle sessions (never `shared`) are removed after this long |
| `mockrift.simulation.max-records-per-resource` | `10000` | Records per resource per session. More gets `429 record_limit`. |
| `mockrift.simulation.worker.enabled` | `true` | Runs due state changes and maintenance |
| `mockrift.simulation.worker.poll-interval-ms` | `250` | How often due state changes are checked |
| `mockrift.simulation.worker.batch-size` | `100` | State changes handled per check |
| `mockrift.callbacks.worker.enabled` | `true` | Delivers webhooks |
| `mockrift.callbacks.worker.poll-interval-ms` | `500` | How often the delivery queue is checked |
| `mockrift.callbacks.worker.batch-size` | `10` | Deliveries claimed per check |
| `mockrift.callbacks.worker.lease-ms` | `60000` | How long a claimed delivery stays reserved before another worker may retry it |
| `mockrift.scenarios.expiry-poll-ms` | `1000` | How often timed for-everyone scenarios are checked for their end time |

## Backup, restore, and upgrades

Back up the database and the master key together. A database backup without its key cannot decrypt provider keys or
signing secrets.

```bash
docker compose exec postgres pg_dump -U mockrift -Fc mockrift > mockrift.dump
docker compose cp mockrift:/data/secret.key ./secret.key   # skip if you set MOCKRIFT_SECRET_KEY; keep that value instead
```

Restore into a fresh stack:

```bash
docker compose up -d postgres
docker compose exec -T postgres pg_restore -U mockrift -d mockrift --clean --if-exists < mockrift.dump
docker compose create mockrift && docker compose cp ./secret.key mockrift:/data/secret.key
docker compose up -d mockrift
```

Upgrading means pulling a newer image tag and running `docker compose up -d`. Database migrations (Flyway) run on
start and only move forward: to undo an upgrade, restore the backup taken before it and run the previous tag.

On `docker compose down` or a restart, Mockrift gets 45 seconds (`stop_grace_period: 45s`) to finish in-flight work.
A webhook delivery cut off mid-attempt keeps its lease for 60 seconds; after that the worker picks it up again, so the
receiver may see that event twice.

Next: [Mocks and state](../mocks-and-state/).
