---
title: Docker deployment
description: The official image, Compose with bundled or external PostgreSQL, docker run, volumes, ports, upgrades, and backups.
order: 3
---

Mockrift ships as one container image. It needs a PostgreSQL 18 database, either the bundled container from the Compose
file below or one you already run.

## Official image

```bash
docker pull ghcr.io/glennprays/mockrift:latest
```

| Port | What it serves |
|---|---|
| `8080` | The workbench and the management API under `/api/v1` |
| `8081` | Your mocks at `/s/{slug}/...`, nothing else |

| Tag | Meaning |
|---|---|
| `:vX.Y.Z` | One release. Pin this in production. |
| `:vX.Y` | The newest patch of a minor line |
| `:latest` | The newest release |
| `:sha-<short>` | The exact commit the image was built from |

The image runs as uid 1001, keeps its generated master key in `/data`, and reports its own health to Docker.

## Docker Compose deployment (recommended)

This runs Mockrift with its own PostgreSQL on a private network. Put both files in one folder.

`docker-compose.yml`:

```yaml
services:
  postgres:
    image: postgres:18-alpine
    restart: unless-stopped
    environment:
      POSTGRES_DB: mockrift
      POSTGRES_USER: mockrift
      POSTGRES_PASSWORD: ${MOCKRIFT_DB_PASSWORD:?set MOCKRIFT_DB_PASSWORD in .env}
    volumes:
      - pgdata:/var/lib/postgresql
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U mockrift -d mockrift"]
      interval: 5s
      timeout: 3s
      retries: 15

  mockrift:
    image: ghcr.io/glennprays/mockrift:${MOCKRIFT_IMAGE_TAG:-latest}
    restart: unless-stopped
    env_file: .env
    environment:
      MOCKRIFT_DB_HOST: postgres
    volumes:
      - mockrift-data:/data
    ports:
      - "${MOCKRIFT_HOST_BIND:-127.0.0.1}:${MOCKRIFT_PORT:-8080}:${MOCKRIFT_PORT:-8080}"
      - "${MOCKRIFT_HOST_BIND:-127.0.0.1}:${MOCKRIFT_LISTENER_PORT:-8081}:${MOCKRIFT_LISTENER_PORT:-8081}"
    depends_on:
      postgres:
        condition: service_healthy
    stop_grace_period: 45s

volumes:
  pgdata: {}
  mockrift-data: {}
```

`.env`:

```bash
MOCKRIFT_DB_PASSWORD=<output of: openssl rand -hex 24>
MOCKRIFT_TEAM_PASSWORD=<12 to 128 characters, for browser sign-in>
MOCKRIFT_ADMIN_TOKEN=<output of: openssl rand -hex 32, for scripts and CI>

# optional
# MOCKRIFT_IMAGE_TAG=v0.1.0
# MOCKRIFT_HOST_BIND=127.0.0.1
# MOCKRIFT_PORT=8080
# MOCKRIFT_LISTENER_PORT=8081
# MOCKRIFT_URL=https://mockrift.example.com
# MOCKRIFT_LISTENER_URL=https://mocks.example.com
```

```bash
docker compose up -d
docker compose logs mockrift
```

The log ends with a `Mockrift ready` block listing the workbench and mock addresses, the database it connected to and
the sign-in mode. It never prints passwords or tokens.

Set at least one of `MOCKRIFT_TEAM_PASSWORD` and `MOCKRIFT_ADMIN_TOKEN`: inside the container Mockrift listens beyond
localhost, and it refuses to start that way without authentication.

## Docker Compose with an external PostgreSQL

Already run PostgreSQL? Drop the `postgres` service and point Mockrift at your server.

`docker-compose.yml`:

```yaml
services:
  mockrift:
    image: ghcr.io/glennprays/mockrift:${MOCKRIFT_IMAGE_TAG:-latest}
    restart: unless-stopped
    env_file: .env
    volumes:
      - mockrift-data:/data
    ports:
      - "127.0.0.1:8080:8080"
      - "127.0.0.1:8081:8081"
    stop_grace_period: 45s

volumes:
  mockrift-data: {}
```

In `.env`, give either one connection URL:

```bash
MOCKRIFT_DATABASE_URL=postgres://mockrift:password@db.internal:5432/mockrift?sslmode=require
MOCKRIFT_TEAM_PASSWORD=<12 to 128 characters>
```

or the individual fields:

```bash
MOCKRIFT_DB_HOST=db.internal
MOCKRIFT_DB_PORT=5432
MOCKRIFT_DB_NAME=mockrift
MOCKRIFT_DB_USER=mockrift
MOCKRIFT_DB_PASSWORD=password
MOCKRIFT_DB_SSLMODE=require
MOCKRIFT_TEAM_PASSWORD=<12 to 128 characters>
```

Notes:

- `DATABASE_URL` works too, for platforms that set it for you. `MOCKRIFT_DATABASE_URL` wins when both are set, and a
  URL wins over the individual fields.
- Percent-encode special characters in a URL password: `@` as `%40`, `:` as `%3A`, `/` as `%2F`. A `+` stays as is.
- The database user needs to create and change tables in its database: Mockrift creates its schema on first start and
  upgrades it on later starts.
- Use PostgreSQL 18.

## Running with docker run

Without Compose, with a database you already have:

```bash
docker run -d --name mockrift \
  --restart unless-stopped \
  --env-file .env \
  -v mockrift-data:/data \
  -p 127.0.0.1:8080:8080 \
  -p 127.0.0.1:8081:8081 \
  ghcr.io/glennprays/mockrift:latest
```

`.env` holds `MOCKRIFT_DATABASE_URL` (or the `MOCKRIFT_DB_*` fields) and `MOCKRIFT_TEAM_PASSWORD` or
`MOCKRIFT_ADMIN_TOKEN`, as above. A database on the same host is `host.docker.internal` (on Linux add
`--add-host host.docker.internal:host-gateway`).

## Persistent data and volumes

| Path | Volume | Holds |
|---|---|---|
| `/data` in `mockrift` | `mockrift-data` | `secret.key`, the generated master key that encrypts provider API keys and webhook signing secrets |
| `/var/lib/postgresql` in `postgres` | `pgdata` | Every mock, revision, record, call and webhook |

Lose `secret.key` and Mockrift cannot read the encrypted values in the database; it refuses to start rather than
generate a new key. Set `MOCKRIFT_SECRET_KEY` instead if you prefer to keep the key in your secret store.

Bind-mounting a host directory to `/data` works if uid 1001 can write to it:

```bash
mkdir -p ./mockrift-data && sudo chown 1001:1001 ./mockrift-data
```

## Ports and host binding

| Variable | Default | What it does |
|---|---|---|
| `MOCKRIFT_PORT` | `8080` | Workbench port inside the container (and on the host in the Compose file above) |
| `MOCKRIFT_LISTENER_PORT` | `8081` | Mock port inside the container (and on the host) |
| `MOCKRIFT_HOST_BIND` | `127.0.0.1` | Host address Compose publishes both ports on. `0.0.0.0` exposes them on every interface. |

Keep `127.0.0.1` when a reverse proxy on the same host fronts Mockrift. See
[Domains and reverse proxy](../configuration/#domains-and-reverse-proxy-https).

## Webhooks to another container or the host

Webhooks only go to hosts you allow:

```bash
# a receiver container in the same Compose project
MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=receiver
# a receiver running on the Docker host
MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=host.docker.internal
```

On Linux, `host.docker.internal` needs `extra_hosts: ["host.docker.internal:host-gateway"]` on the `mockrift` service.
The list is read at startup; run `docker compose up -d` after changing it.

## Updating, backups, and restore

Update to a newer image:

```bash
docker compose pull
docker compose up -d
```

Schema upgrades run on start and only move forward. To undo an upgrade, restore the backup taken before it and run the
previous tag. Pin `MOCKRIFT_IMAGE_TAG` to a release such as `v0.1.0` to choose when you upgrade.

Back up the database and the master key together. One without the other cannot decrypt provider keys or signing
secrets.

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

On `docker compose down` or a restart, Mockrift gets 45 seconds (`stop_grace_period: 45s`) to finish in-flight work.
A webhook delivery cut off mid-attempt stays reserved for 60 seconds; after that it is retried, so the receiver may see
that event twice. Receivers deduplicate on `Mockrift-Event-Id`.

Next: [Configuration](../configuration/).
