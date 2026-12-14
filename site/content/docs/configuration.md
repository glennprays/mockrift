---
title: Configuration
description: Every MOCKRIFT_* environment variable, the startup authentication rule, and domains behind a reverse proxy.
order: 4
---

Mockrift is configured only with environment variables, usually in a `.env` file next to `docker-compose.yml`. Every
variable has a working default except the database password and, in Docker, one way to sign in. After changing `.env`,
run `docker compose up -d` so the container restarts with the new values.

Durations are written like `30s`, `5m`, `12h` or `7d`.

## Environment variables

### Database

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_DATABASE_URL` | empty | One connection URL: `postgres://user:password@host:5432/dbname?sslmode=require`. Wins over everything below. Percent-encode special characters in the password. |
| `DATABASE_URL` | empty | The same, under the name hosting platforms set. Used when `MOCKRIFT_DATABASE_URL` is empty. |
| `MOCKRIFT_DB_HOST` | `localhost` | Database host. The Compose file sets `postgres`, the bundled container. |
| `MOCKRIFT_DB_PORT` | `5432` | Database port |
| `MOCKRIFT_DB_NAME` | `mockrift` | Database name |
| `MOCKRIFT_DB_USER` | `mockrift` | Database user |
| `MOCKRIFT_DB_PASSWORD` | `mockrift` | Database password. The Compose file requires it and gives the same value to the bundled PostgreSQL. Generate one with `openssl rand -hex 24`. |
| `MOCKRIFT_DB_SSLMODE` | empty | One of `disable`, `allow`, `prefer`, `require`, `verify-ca`, `verify-full`. With a URL, put `sslmode` in the URL instead. |

### Network, ports, and domains

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_PORT` | `8080` | Workbench and management API port |
| `MOCKRIFT_LISTENER_PORT` | `8081` | Mock port. Mocks are served at `/s/{slug}/...`. |
| `MOCKRIFT_BIND_ADDRESS` | `127.0.0.1` | Address Mockrift listens on. The Docker image sets `0.0.0.0` so published ports work. |
| `MOCKRIFT_LISTENER_BIND_ADDRESS` | same as `MOCKRIFT_BIND_ADDRESS` | Address the mock port listens on, when it should differ |
| `MOCKRIFT_HOST_BIND` | `127.0.0.1` | Compose only: host address both ports are published on. `0.0.0.0` exposes them on every interface. |
| `MOCKRIFT_IMAGE_TAG` | `latest` | Compose only: image tag to run, for example `v0.1.0` |
| `MOCKRIFT_URL` | empty | Public address of the workbench, for example `https://mockrift.example.com`. Comma-separate several domains. Needed behind an HTTPS proxy. |
| `MOCKRIFT_LISTENER_URL` | empty | Public address of the mock port, for example `https://mocks.example.com`. Comma-separate several domains. Used for copyable mock URLs and exports. |
| `MOCKRIFT_SERVER_NAME` | empty | Label shown in the workbench top bar. Empty shows `Mockrift`. |

### Authentication and encryption

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_TEAM_PASSWORD` | empty | Browser sign-in password, 12 to 128 characters. Sets the stored password on first start only; change it later in **Settings > Access**. |
| `MOCKRIFT_ADMIN_TOKEN` | empty | Bearer token for scripts and CI. Generate with `openssl rand -hex 32`. |
| `MOCKRIFT_SECRET_KEY` | empty | Master key that encrypts provider API keys and webhook signing secrets: base64 of 32 bytes (`openssl rand -base64 32`). Empty means Mockrift generates `secret.key` in `MOCKRIFT_DATA_DIR` on first start. |
| `MOCKRIFT_DATA_DIR` | `./data` | Where the generated `secret.key` lives. The Docker image uses `/data`. |
| `MOCKRIFT_SESSION_IDLE` | `12h` | Browser sign-in ends after this long without use |
| `MOCKRIFT_SESSION_ABSOLUTE` | `7d` | Browser sign-in ends after this long regardless |
| `MOCKRIFT_LOGIN_MAX_FAILURES_PER_ADDRESS` | `5` | Failed sign-ins allowed per address within the window |
| `MOCKRIFT_LOGIN_MAX_FAILURES_GLOBAL` | `60` | Failed sign-ins allowed in total within the window |
| `MOCKRIFT_LOGIN_WINDOW` | `5m` | The sign-in rate limit window |

### Webhooks

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS` | empty (none) | Comma-separated hostnames that webhooks and URL imports may reach, for example `host.docker.internal` or a Compose service name. Read at startup. |
| `MOCKRIFT_CALLBACKS_WORKER_ENABLED` | `true` | Delivers webhooks |
| `MOCKRIFT_CALLBACKS_WORKER_POLL_INTERVAL_MS` | `500` | How often the delivery queue is checked, in milliseconds |
| `MOCKRIFT_CALLBACKS_WORKER_BATCH_SIZE` | `10` | Deliveries claimed per check |
| `MOCKRIFT_CALLBACKS_WORKER_LEASE_MS` | `60000` | How long a claimed delivery stays reserved before it may be retried |

### Retention, limits, and live updates

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_REQUEST_LOG_RETENTION` | `7d` | Calls, state changes and webhook attempts older than this are removed |
| `MOCKRIFT_MAX_BODY_BYTES` | `5242880` (5 MiB) | Largest management API request body. Larger bodies get `413 PAYLOAD_TOO_LARGE`. |
| `MOCKRIFT_LISTENER_MAX_BODY_BYTES` | `1048576` (1 MiB) | Largest mock request body, checked against `Content-Length` |
| `MOCKRIFT_EVENTS_MAX_SUBSCRIBERS` | `200` | Live-update streams open at once across all browser tabs |
| `MOCKRIFT_EVENTS_TIMEOUT_MS` | `300000` | How long one live-update stream stays open before the browser reconnects |

### Simulation and scenarios

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_SIMULATION_MAX_SESSIONS_PER_MOCK` | `500` | Sessions one mock may hold. More gets `429 too_many_sessions`. |
| `MOCKRIFT_SIMULATION_SESSION_IDLE` | `24h` | Idle sessions (never `shared`) are removed after this long |
| `MOCKRIFT_SIMULATION_MAX_RECORDS_PER_RESOURCE` | `10000` | Records per resource per session. More gets `429 record_limit`. |
| `MOCKRIFT_SIMULATION_WORKER_ENABLED` | `true` | Runs due state changes and maintenance |
| `MOCKRIFT_SIMULATION_WORKER_POLL_INTERVAL_MS` | `250` | How often due state changes are checked, in milliseconds |
| `MOCKRIFT_SIMULATION_WORKER_BATCH_SIZE` | `100` | State changes handled per check |
| `MOCKRIFT_SIMULATION_IDEMPOTENCY_PURGE_INTERVAL_MS` | `60000` | How often expired idempotency keys, idle sessions and old calls are cleaned up, in milliseconds |
| `MOCKRIFT_SCENARIOS_EXPIRY_POLL_MS` | `1000` | How often timed for-everyone scenarios are checked for their end time |

### AI and agent

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_AI_TIMEOUT` | `120s` | Time limit for one model call |
| `MOCKRIFT_AI_MODELS_TIMEOUT` | `15s` | Time limit for listing a provider's models |
| `MOCKRIFT_AGENT_MAX_CONCURRENT_TURNS` | `4` | Agent turns running at once across the server |
| `MOCKRIFT_AGENT_MAX_STEPS` | `8` | Tool steps in one agent turn |
| `MOCKRIFT_AGENT_MAX_ROWS` | `30` | Rows one read tool returns to the model |
| `MOCKRIFT_AGENT_MAX_TOKENS` | `4000` | Output tokens per model call |
| `MOCKRIFT_AGENT_MAX_ACT_CALLS` | `20` | Actions one conversation may request |
| `MOCKRIFT_AGENT_MAX_MESSAGE_CHARS` | `8000` | Longest message you can send to the agent |
| `MOCKRIFT_AGENT_PENDING_TTL` | `10m` | How long an approval card waits before it expires |

## Startup authentication rule

Mockrift refuses to start when it listens beyond localhost and neither `MOCKRIFT_ADMIN_TOKEN` nor a team password
(stored, or set from `MOCKRIFT_TEAM_PASSWORD`) exists. Inside Docker it always listens on all interfaces, so one of
the two is required there. The error says exactly that:

```text
Mockrift is listening beyond localhost, so authentication is required. Set MOCKRIFT_TEAM_PASSWORD (12 to 128
characters) or MOCKRIFT_ADMIN_TOKEN, or bind to localhost with MOCKRIFT_BIND_ADDRESS=127.0.0.1.
```

Run directly on your machine with `MOCKRIFT_BIND_ADDRESS=127.0.0.1` (the default outside Docker) and it may start with
neither. It is then open to anyone on that machine, and Activity records the actor as `Local`.

## Domains and reverse proxy (HTTPS)

To share Mockrift with a team, put a TLS-terminating reverse proxy in front of it and keep the published ports on
`127.0.0.1`.

**Mockrift never reads `X-Forwarded-*` or `Forwarded` headers.** Tell it its public addresses instead:

- `MOCKRIFT_URL`: browsers send an `https://` Origin while Mockrift sees plain HTTP from the proxy. Writes from an
  Origin not in this list fail with `403 CSRF_REJECTED`, and sign-in cookies are marked Secure for the HTTPS domains.
- `MOCKRIFT_LISTENER_URL`: the mock address shown in the workbench and written into Postman and OpenAPI exports.

### Separate domains (recommended)

`mockrift.example.com` goes to port `8080`, `mocks.example.com` to port `8081`. Callers of your mocks never reach the
management API.

```bash
MOCKRIFT_URL=https://mockrift.example.com
MOCKRIFT_LISTENER_URL=https://mocks.example.com
```

### One shared domain

`mockrift.example.com/s/*` goes to port `8081`, everything else to port `8080`:

```bash
MOCKRIFT_URL=https://mockrift.example.com
MOCKRIFT_LISTENER_URL=https://mockrift.example.com
```

### Multiple domains

Reach the same server under several names, for example a public one and an internal one:

```bash
MOCKRIFT_URL=https://mockrift.example.com,https://mockrift.internal
MOCKRIFT_LISTENER_URL=https://mocks.example.com,https://mocks.internal
```

- Writes are accepted from every origin in `MOCKRIFT_URL` and from no other.
- Sign-in cookies are Secure on every HTTPS domain. A plain `http://localhost` entry keeps working for local access.
- The workbench shows the mock URL that matches the domain you opened it on: the same host first, then the same parent
  domain (`mockrift.internal` pairs with `mocks.internal`), else the first entry. **Settings > Server** lists them all.
- Postman and OpenAPI exports use that same matching mock URL.

A URL must start with `http://` or `https://` and carry no user, password, query or fragment; Mockrift refuses to
start otherwise and names the variable.

### Caddy

```text
mockrift.example.com {
	reverse_proxy 127.0.0.1:8080
}

mocks.example.com {
	reverse_proxy 127.0.0.1:8081
}
```

Caddy streams live updates (`/api/v1/events`) without extra settings.

### Nginx

```text
server {
    listen 443 ssl;
    server_name mockrift.example.com;
    # ssl_certificate ... ; ssl_certificate_key ... ;

    location /api/v1/events {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_buffering off;
        proxy_read_timeout 1h;
    }

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        client_max_body_size 6m;
    }
}

server {
    listen 443 ssl;
    server_name mocks.example.com;

    location / {
        proxy_pass http://127.0.0.1:8081;
        proxy_set_header Host $host;
    }
}
```

`proxy_buffering off` on `/api/v1/events` keeps live updates in the workbench instant. Add rate limits and header
redaction at the proxy as your network needs. Mockrift is a private team tool, not a public, multi-tenant host.

Next: [Mocks and state](../mocks-and-state/).
