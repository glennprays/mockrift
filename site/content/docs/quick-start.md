---
title: Quick start
description: Run Mockrift from the published image with Docker Compose, create a mock from a template, and call it.
order: 2
---

You need Docker with Compose v2. Ports 8080 and 8081 must be free on `127.0.0.1`. There is nothing to clone or build:
two files in an empty folder are enough.

## 1. Create two files

Make a folder, for example `mockrift/`, and put this `docker-compose.yml` in it:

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
    image: ghcr.io/glennprays/mockrift:latest
    restart: unless-stopped
    env_file: .env
    environment:
      MOCKRIFT_DB_HOST: postgres
    volumes:
      - mockrift-data:/data
    ports:
      - "127.0.0.1:8080:8080"
      - "127.0.0.1:8081:8081"
    depends_on:
      postgres:
        condition: service_healthy
    stop_grace_period: 45s

volumes:
  pgdata: {}
  mockrift-data: {}
```

Next to it, create `.env`:

```bash
MOCKRIFT_DB_PASSWORD=<output of: openssl rand -hex 24>
MOCKRIFT_ADMIN_TOKEN=<output of: openssl rand -hex 32>
# optional: browser sign-in, 12 to 128 characters
MOCKRIFT_TEAM_PASSWORD=
```

Inside the container Mockrift listens beyond localhost, so it refuses to start unless an admin token or a team password
is set. The ports above are still published on `127.0.0.1` only. Every other setting is in
[Configuration](../configuration/).

## 2. Start it

```bash
docker compose up -d
curl -s http://localhost:8080/api/v1/health
curl -s http://localhost:8081/s/__health
```

The first answers `{"status":"UP"}`, the second `{"listener":"mockrift"}`. `docker compose logs mockrift` ends with a
short `Mockrift ready` summary of the addresses, the database and the sign-in mode.

## 3. Create a mock from a template

Open <http://localhost:8080>. If you set a team password, sign in with it. On the first screen choose
**Start from a template** and pick **Payment transfer**. Mockrift saves it as a mock named Payments with the address
`/s/payments`, five endpoints, a `transfers` resource and two scenarios.

There are four built-in templates:

| Template id | What it gives you |
|---|---|
| `payment-transfer` | A transfer that settles after 10 s, then can be read or cancelled. Sends `transfer.completed`. |
| `payout-webhook` | A payout that is paid after 5 s and reports `payout.paid`, or `payout.failed` when a scenario says so |
| `kyc-check` | An identity check approved after 8 s, or rejected for a document number ending in 0 |
| `crud-resource` | A plain resource with list, create, read, update and delete, seeded with two records |

The same works from a terminal:

```bash
export TOKEN=<your MOCKRIFT_ADMIN_TOKEN>
curl -s -X POST http://localhost:8080/api/v1/mocks/from-template \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"templateId":"payment-transfer","name":"Payments"}'
```

## 4. Call it

```bash
MOCK=http://localhost:8081/s/payments

# 201, the transfer starts as PROCESSING
curl -s -X POST $MOCK/transfers -H 'Mockrift-Session: demo' \
  -H 'Content-Type: application/json' -d '{"amount":"150000","currency":"IDR"}'

# same request with a scenario: 402 insufficient_balance, only for this call
curl -s -X POST $MOCK/transfers -H 'Mockrift-Session: demo' \
  -H 'Mockrift-Scenario: insufficient-balance' \
  -H 'Content-Type: application/json' -d '{"amount":"150000"}'

# ten seconds later the first transfer reads SUCCESS
curl -s $MOCK/transfers/<transferId> -H 'Mockrift-Session: demo'
```

Open **Traffic** in the workbench to see both calls, the state change and, if you set a receiver, the webhook.

## 5. Receive the webhook (optional)

The template emits `transfer.completed` when a transfer settles. To receive it on your machine, allow the host and add
a receiver:

1. In `.env`, set `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=host.docker.internal` and run `docker compose up -d` again.
2. Open the mock, choose the **Webhooks** section and add `http://host.docker.internal:9000/hook` (or your own
   receiver URL) under **Receivers**.

On Linux, also add `extra_hosts: ["host.docker.internal:host-gateway"]` to the `mockrift` service. Each delivery is
signed. See [Webhooks](../webhooks/) for verifying it.

## Stop and clean up

```bash
docker compose down        # keeps the data volumes
docker compose down -v     # also deletes the database and the generated master key
```

Next: [Docker deployment](../docker-deployment/).
