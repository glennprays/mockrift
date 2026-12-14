<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./img/logo-dark.svg">
    <source media="(prefers-color-scheme: light)" srcset="./img/logo-light.svg">
    <img src="./img/logo-light.svg" alt="mockrift" width="240">
  </picture>
</p>
<p align="center">Self-hosted API simulation workbench: stateful resources, header-scoped scenarios, signed webhooks, and an approval-gated agent.</p>
<p align="center">
  <a href="https://mockrift.glennprays.com/"><img src="https://img.shields.io/badge/website-mockrift.glennprays.com-1c1c1c?labelColor=e8b84a" alt="Website"></a>
  <a href="https://mockrift.glennprays.com/docs/"><img src="https://img.shields.io/badge/docs-read-1c1c1c?labelColor=e8b84a" alt="Documentation"></a>
  <a href="https://github.com/glennprays/mockrift/actions/workflows/ci.yml"><img src="https://github.com/glennprays/mockrift/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI"></a>
  <a href="https://github.com/glennprays/mockrift/releases/latest"><img src="https://img.shields.io/github/v/release/glennprays/mockrift?label=release&color=1c1c1c&labelColor=e8b84a" alt="Latest release"></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-1c1c1c?labelColor=e8b84a" alt="License: Apache-2.0"></a>
</p>
<p align="center">
  <a href="https://mockrift.glennprays.com/">Website</a> ·
  <a href="https://mockrift.glennprays.com/docs/">Documentation</a> ·
  <a href="https://mockrift.glennprays.com/docs/quick-start/">Quick start</a> ·
  <a href="https://github.com/glennprays/mockrift/pkgs/container/mockrift">Container image</a> ·
  <a href="./contracts/management-openapi.yaml">OpenAPI contract</a>
</p>

Mockrift stands in for the third-party APIs your backend depends on when their sandboxes are flaky, rate-limited, or
cannot produce the failure you need to test. You write what the provider answers, press Save, and the mock is live:
records move through states over time, signed webhooks go out, and one test can ask for a 402 without changing what
any other test sees. It runs as one Docker image next to PostgreSQL, and each test keeps its own data through the
`Mockrift-Session` header.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./img/screenshot-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="./img/screenshot-light.png">
  <img src="./img/screenshot-light.png" alt="The Mockrift workbench: the Create transfer endpoint of the Payments mock with its 201 and 402 responses, the result of a Send showing a PROCESSING transfer, and live traffic including a 402 from the insufficient-balance scenario.">
</picture>

## Features

- **Save is live.** There is no draft or publish step. Save validates the item, compiles a full snapshot of the mock
  and stores it as a revision in one transaction. A save that does not compile changes nothing.
- **Stateful resources.** Endpoints create, read, update and delete records. State changes fire after a delay, on a
  call, or from a scenario, and survive restarts. Responses use `{{record.field}}`, `{{records}}` and request values.
  Idempotency keys replay the first answer.
- **Scenarios for one call or for everyone.** `Mockrift-Scenario: insufficient-balance` changes only that call.
  Turning a scenario on for everyone changes every call for 15 minutes, an hour, or until someone turns it off.
  Patterns such as "every 3rd call" are counted per session, so runs repeat.
- **Signed webhooks, at least once.** Events are signed with HMAC-SHA256 and carry a stable `Mockrift-Event-Id`.
  Failed deliveries retry with backoff. Hosts are default-deny and redirects are never followed.
- **Isolated test sessions and a CI API.** Records belong to the `Mockrift-Session` value. Pipelines reset a session,
  read records and calls, and wait for a webhook at `/api/v1/mocks/by-slug/{slug}/sessions/{key}/...`.
- **Import and export.** OpenAPI 3 and Postman v2.1 in, both out. Four templates to start from: Payment transfer,
  Payout with webhook, KYC check and CRUD resource.
- **An agent that asks first (optional).** Connect an OpenAI-compatible, OpenAI, Anthropic or Google model. The agent
  reads a mock and proposes changes as unsaved tabs; turning on a scenario, resetting a session or sending a test call
  waits for your Allow. Everything else works without a model.

## How it works

```mermaid
flowchart LR
  client["Browser or CI"] --> control["Control plane :8080<br/>UI, /api/v1, sign-in, revisions, agent"]
  app["Your app under test"] --> listener["Mock listener :8081<br/>/s/{slug}/... only"]
  control --> db[("PostgreSQL<br/>snapshots, records, sessions, outbox")]
  listener --> db
  db --> worker["Webhook worker<br/>allowlisted hosts, signed, retried"]
  worker --> receiver["Your webhook receiver"]
  control -.-> ai["Model provider (optional)"]
```

The listener answers from the saved snapshot and the records in PostgreSQL. A call's state change, call log entry and
webhook event commit together. No model is called while serving a mock.

## Quick start

You need Docker with Compose v2, and ports 8080 and 8081 free on `127.0.0.1`. Nothing to clone: create an empty
folder with this `docker-compose.yml`:

```yaml
services:
  postgres:
    image: postgres:18-alpine
    restart: unless-stopped
    environment:
      POSTGRES_DB: mockrift
      POSTGRES_USER: mockrift
      POSTGRES_PASSWORD: ${MOCKRIFT_DB_PASSWORD:?set MOCKRIFT_DB_PASSWORD in .env}
    volumes: [pgdata:/var/lib/postgresql]
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U mockrift -d mockrift"]
      interval: 5s
      retries: 15
  mockrift:
    image: ghcr.io/glennprays/mockrift:latest
    restart: unless-stopped
    env_file: .env
    environment:
      MOCKRIFT_DB_HOST: postgres
    volumes: [mockrift-data:/data]
    ports: ["127.0.0.1:8080:8080", "127.0.0.1:8081:8081"]
    depends_on:
      postgres: {condition: service_healthy}
    stop_grace_period: 45s
volumes:
  pgdata: {}
  mockrift-data: {}
```

and a `.env` next to it:

```bash
MOCKRIFT_DB_PASSWORD=<output of: openssl rand -hex 24>
MOCKRIFT_ADMIN_TOKEN=<output of: openssl rand -hex 32>
# optional browser sign-in, 12 to 128 characters
MOCKRIFT_TEAM_PASSWORD=
```

```bash
docker compose up -d
curl -s http://localhost:8080/api/v1/health    # {"status":"UP"}
curl -s http://localhost:8081/s/__health       # {"listener":"mockrift"}
```

External PostgreSQL (`MOCKRIFT_DATABASE_URL` or `MOCKRIFT_DB_*`), `docker run`, upgrades and backups are in
[Docker deployment](https://mockrift.glennprays.com/docs/docker-deployment/). Contributors build from source with
`make up` (see [CONTRIBUTING.md](./CONTRIBUTING.md)).

Open <http://localhost:8080>, choose **Start from a template**, pick **Payment transfer**, then call it:

```bash
MOCK=http://localhost:8081/s/payments
curl -s -X POST $MOCK/transfers -H 'Mockrift-Session: demo' -H 'Content-Type: application/json' -d '{"amount":"150000"}'
# 201 {"status":"PROCESSING","transferId":"rec_..."}
curl -s -X POST $MOCK/transfers -H 'Mockrift-Session: demo' -H 'Mockrift-Scenario: insufficient-balance' \
  -H 'Content-Type: application/json' -d '{"amount":"150000"}'
# 402 {"error":"insufficient_balance",...}
sleep 10; curl -s $MOCK/transfers/<transferId> -H 'Mockrift-Session: demo'
# 200 {"status":"SUCCESS",...}
```

The full walkthrough, including receiving the signed webhook, is in the
[quick start](https://mockrift.glennprays.com/docs/quick-start/).

## Security and known limits

- Compose publishes both ports on `127.0.0.1`. A server bound beyond loopback refuses to start without a team password
  or an admin token.
- Management access is a team password (httpOnly session cookie, CSRF protection, rate-limited sign-in), hashed API
  tokens for CI, and an optional admin token. `GET /api/v1/health` and `/actuator/health` are public.
- The mock listener serves only `/s/...`; every other path is rejected. A mock can require an access key.
- Webhook delivery is default-deny (`MOCKRIFT_CALLBACKS_ALLOWED_HOSTS`), at least once (receivers deduplicate on
  `Mockrift-Event-Id`), never follows redirects, and checks the address actually dialed.
- Provider keys and signing secrets are encrypted with a master key generated at `/data/secret.key`. Back it up with
  the database.
- AI base-URL validation is resolve-then-connect, which leaves a DNS-rebinding window.
- Management requests are capped at 5 MiB, listener requests with a Content-Length at 1 MiB. Chunked listener requests
  without a Content-Length are not pre-checked. Call-log headers are redacted and bodies capped at 16 KiB.
- The Google adapter's native API has not been checked against the live service; Gemini models work through the
  OpenAI-compatible path.
- Mockrift is a self-hosted team tool. Public, multi-tenant hosting is not supported.

Report vulnerabilities privately; see [SECURITY.md](./SECURITY.md).

## Documentation

- [Introduction](https://mockrift.glennprays.com/docs/introduction/): how a call flows and what is out of scope
- [Quick start](https://mockrift.glennprays.com/docs/quick-start/)
- [Docker deployment](https://mockrift.glennprays.com/docs/docker-deployment/): Compose, external PostgreSQL, `docker run`, upgrades, backups
- [Configuration](https://mockrift.glennprays.com/docs/configuration/): every `MOCKRIFT_*` variable, domains and reverse proxy
- [Mocks and state](https://mockrift.glennprays.com/docs/mocks-and-state/): endpoints, templates, resources, Save
- [Scenarios and sessions](https://mockrift.glennprays.com/docs/scenarios-and-sessions/)
- [Webhooks](https://mockrift.glennprays.com/docs/webhooks/): signatures, retries, the allowlist
- [CI and import](https://mockrift.glennprays.com/docs/ci-and-import/): the CI API, tokens, OpenAPI and Postman
- [Agent and security](https://mockrift.glennprays.com/docs/agent-and-security/): providers, approvals, access control
- [Troubleshooting](https://mockrift.glennprays.com/docs/troubleshooting/): startup errors, database connection, error codes

The site is built from [`site/`](./site) and deployed by [`pages.yml`](./.github/workflows/pages.yml). Preview it with
`make site-serve` (http://localhost:4000). Design and architecture records live in [`docs/`](./docs).

## Build from source

Requires JDK 25, Bun 1.4.2 and Docker (server tests start PostgreSQL 18 with Testcontainers).

```bash
make test-server   # ./mvnw -q verify
make test-web      # contract check, contrast check, lint, typecheck, tests, production build
make site-test     # site generator tests, build and link check
make golden        # end-to-end flow on a throwaway Docker stack (local only)
```

For a development loop with hot reload, run `bun run dev` in `apps/web` and `./mvnw spring-boot:run` in `apps/server`;
see [CONTRIBUTING.md](./CONTRIBUTING.md).

## Contributing

See [CONTRIBUTING.md](./CONTRIBUTING.md) for setup, checks and the pull request process, and
[CHANGELOG.md](./CHANGELOG.md) for what changed in each release.

## License

Apache-2.0. See [LICENSE](./LICENSE).

<sub>More tools by the same author: [whatsapp-gateway](https://github.com/glennprays/whatsapp-gateway)
(<a href="https://waga.glennprays.com/">waga.glennprays.com</a>) ·
[dbeasebackup](https://github.com/glennprays/dbeasebackup)
(<a href="https://dbease.glennprays.com/">dbease.glennprays.com</a>)</sub>
