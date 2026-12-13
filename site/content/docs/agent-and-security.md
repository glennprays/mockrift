---
title: Agent and security
description: Connect a model provider, what the agent may do with and without approval, how secrets are stored, access control, and backups.
order: 7
---

## The agent is optional

Everything in Mockrift works without a model. If you connect one, the agent panel can read a mock, explain calls,
draft endpoints, and ask to run actions. It runs on the control plane only; no model is called while serving a mock.

### Connect a provider

Open **Settings > Models**, add a provider and pick a default model. Supported types:

| Type | Notes |
|---|---|
| OpenAI-compatible | Any server with the OpenAI chat completions API and tool calls. Set the base URL. |
| OpenAI | api.openai.com |
| Anthropic | Native Messages API, including extended thinking |
| Google | Native Gemini API. Not yet checked against the live service; the OpenAI-compatible path is. |

The key is checked with one cheap call, then encrypted and stored; the UI only ever shows its last four characters.
The base URL is resolved and checked before connecting, but not pinned for the connection, which leaves a DNS-rebinding
window. Model listing does not follow redirects.

### What it can do

Reading needs no approval: the mock, records of a session, traffic, webhook deliveries, and why a call matched.

**Proposals** (new or changed endpoints, resources, scenarios) open as unsaved tabs marked "Added by the agent". They
are never saved by the agent. You Send, edit and Save them like any tab.

**Actions** change runtime state, so they wait for you:

- turn a scenario on or off for everyone;
- reset a session's data;
- send a test call (in the `preview-agent` session);
- send a test webhook.

Each action appears as a card with **Allow** and **Deny**. Nothing runs before you click. Denied actions are not
retried. A card not decided within 10 minutes expires and nothing runs. In **Settings > Agent** you can set an action to
**Allow** so it runs without asking; resetting shared data always asks, whatever is set there.

One conversation has one writer at a time: a second send while a turn is running gets `409 CONVERSATION_BUSY` and
changes nothing. If the server stops while an action runs, the action is reported as "outcome unknown" and is never
run again.

## Access control

- **Team password.** Browser sign-in with a display name. Stored as an Argon2id hash. `MOCKRIFT_TEAM_PASSWORD` seeds it
  on first start; after that, change it in Settings > Access. Sessions are httpOnly cookies; writes need a CSRF token
  and a matching Origin. Sign-in attempts are rate-limited.
- **API tokens** for CI: shown once, stored hashed, named in Activity, revocable.
- **Admin token** (`MOCKRIFT_ADMIN_TOKEN`): a bearer token for scripts.
- **Bind check.** If the server listens on anything but loopback, it refuses to start without a team password or an
  admin token. The Docker image always listens on all interfaces inside the container.
- **Listener.** Only `/s/{slug}/...` is served on port 8081. WireMock's `/__admin` answers 401. A mock can require an
  access key (`Mockrift-Key` header or `mockrift_key` query parameter), stored as a hash and shown once.

## Secrets at rest

Provider keys and webhook signing secrets are encrypted with a master key. The key is `MOCKRIFT_SECRET_KEY` (base64, 32
bytes) if you set it; otherwise Mockrift generates `/data/secret.key` on first start in the `mockrift-data` volume.

If the database holds encrypted values and the key is missing or wrong, Mockrift refuses to start instead of
generating a new key. Keep the key with your database backups.

## Limits on input

- Management API requests: 5 MiB (`MOCKRIFT_MAX_BODY_BYTES`), larger bodies get `413 PAYLOAD_TOO_LARGE`.
- Listener requests with a Content-Length: 1 MiB (`MOCKRIFT_LISTENER_MAX_BODY_BYTES`). Chunked requests without a
  Content-Length are not pre-checked.
- Call-log headers are redacted (Authorization, Cookie, Idempotency-Key and the access key) and bodies are capped at
  16 KiB. Calls and state changes older than `MOCKRIFT_REQUEST_LOG_RETENTION` (7 days by default) are purged.

## Backup and restore

Back up the database and the master key together:

```bash
docker compose exec postgres pg_dump -U mockrift -Fc mockrift > mockrift.dump
docker compose cp mockrift:/data/secret.key ./secret.key
```

Restore into a fresh stack:

```bash
docker compose up -d postgres
docker compose exec -T postgres pg_restore -U mockrift -d mockrift --clean --if-exists < mockrift.dump
docker compose create mockrift && docker compose cp ./secret.key mockrift:/data/secret.key
docker compose up -d mockrift
```

Migrations only move forward. To undo an upgrade, restore the backup taken before it and run the previous image tag.

## Reporting a vulnerability

Please use [GitHub's private reporting](https://github.com/glennprays/mockrift/security/advisories/new). The
[security policy](https://github.com/glennprays/mockrift/blob/main/SECURITY.md) lists what is in scope.
