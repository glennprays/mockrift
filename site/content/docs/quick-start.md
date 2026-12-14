---
title: Quick start
description: Run Mockrift with Docker Compose, create a mock from the Payment transfer template, and call it.
order: 2
---

You need Docker with Compose v2. Ports 8080 and 8081 must be free on `127.0.0.1`.

## 1. Start the stack

`compose.yaml` starts two separate containers: `mockrift` (the app: workbench, management API, mock listener and
workers) and `postgres` (`postgres:18-alpine`). Data lives in two named volumes: `pgdata` for the database and
`mockrift-data` for the generated master key.

Clone the repository and create `.env`:

```bash
git clone https://github.com/glennprays/mockrift.git
cd mockrift
cp .env.example .env
```

Set at least these two values in `.env`:

```bash
POSTGRES_PASSWORD=<output of: openssl rand -hex 24>
MOCKRIFT_ADMIN_TOKEN=<output of: openssl rand -hex 32>
```

The full `.env` reference, team password sign-in, the master key and reverse proxy setup are in
[Configuration and deployment](../configuration/).

The container listens on all interfaces inside Docker, so Mockrift refuses to start unless an admin token or a team
password (`MOCKRIFT_TEAM_PASSWORD`, 12 characters or more) is set. Compose still publishes the ports on loopback only.

To use the published image instead of building from source, replace the `build:` block of the `mockrift` service in
`compose.yaml` with `image: ghcr.io/glennprays/mockrift:latest` (or a version tag such as `v0.1.1`). Then start it:

```bash
docker compose up -d        # or: make up, which builds from source
curl -s http://localhost:8080/api/v1/health
curl -s http://localhost:8081/s/__health
```

The first answers `{"status":"UP"}`, the second `{"listener":"mockrift"}`.

The `Makefile` has shortcuts for the same commands:

| Command | Runs |
|---|---|
| `make up` | `docker compose up -d --build` |
| `make down` | `docker compose down` |
| `make logs` | `docker compose logs -f mockrift` |
| `make ps` | `docker compose ps` |

## 2. Create a mock from a template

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

## 3. Call it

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

## 4. Receive the webhook (optional)

The template emits `transfer.completed` when a transfer settles. To receive it on your machine, allow the host and add
a receiver:

1. In `.env`, set `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=host.docker.internal` and run `docker compose up -d` again.
2. Open the mock, choose the **Webhooks** section and add `http://host.docker.internal:9000/hook` (or your own
   receiver URL) under **Receivers**.

Each delivery is signed. See [Webhooks](../webhooks/) for verifying it.

## Stop and clean up

```bash
docker compose down        # keeps the data volumes
docker compose down -v     # also deletes the database and the generated master key
```

Next: [Configuration and deployment](../configuration/).
