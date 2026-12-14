---
title: Agent and security
description: Connect a model provider, what the agent may do with and without approval, how secrets are stored, access control, and backups.
order: 8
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
Until a default model is chosen, the agent answers `409 NO_MODEL`.

For an OpenAI-compatible provider, the base URL's host is resolved and refused if it points at a forbidden address
(cloud metadata, link-local and similar). The check is not pinned for the connection, which leaves a DNS-rebinding
window. Model listing does not follow redirects. Changing a provider's base URL requires entering its key again, so a
key is never sent to a host it was not entered for.

Each conversation can set a **reasoning effort**: `low`, `medium`, `high`, or the provider's default.

**Settings > Data sent to the model** states exactly what the agent sends to your provider. **Settings > Appearance**
switches the workbench between dark and light.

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
retried. A card not decided within 10 minutes expires and nothing runs.

In **Settings > Agent** each of the four actions can be set to **Allow** so it runs without asking:
`set_scenario_for_everyone`, `reset_session`, `send_test_call` and `send_test_webhook`. Resetting shared data always
asks, whatever is set there.

One conversation has one writer at a time: a second send while a turn is running gets `409 CONVERSATION_BUSY` and
changes nothing. If the server stops while an action runs, the action is reported as "outcome unknown" and is never
run again.

## Access control

- **Team password.** One shared password for browser sign-in; everyone signed in appears as `Team` (there are no
  per-person accounts). It is 12 to 128 characters and stored as an Argon2id hash. `MOCKRIFT_TEAM_PASSWORD` seeds it on
  first start; after that, change it in **Settings > Access**. Changing it needs the current password and signs
  everyone out. **Sign everyone out** does the same without changing the password.
- **Browser sessions** are httpOnly cookies that end after 12 hours without use or 7 days in total. Writes need a CSRF
  token and a matching Origin. Behind an HTTPS proxy, set `MOCKRIFT_PUBLIC_MANAGEMENT_URL` so the Origin check passes;
  see [Configuration and deployment](../configuration/#reverse-proxy-and-https).
- **Sign-in rate limit.** After 5 failures from one address, or 60 in total, within 5 minutes, sign-in answers
  `429 TOO_MANY_ATTEMPTS` with a `Retry-After` header. A wrong password gets `401 INVALID_CREDENTIALS`; signing in on
  a server with no team password gets `409 NO_TEAM_PASSWORD`.
- **API tokens** for CI: shown once, stored hashed, named in Activity, revocable. See
  [CI and import](../ci-and-import/#api-tokens).
- **Admin token** (`MOCKRIFT_ADMIN_TOKEN`): a bearer token for scripts.
- **Bind check.** If the server listens on anything but loopback, it refuses to start without a team password or an
  admin token. The Docker image always listens on all interfaces inside the container.
- **Loopback-only open mode.** Run directly on your machine, bound to loopback, with neither a team password nor an
  admin token, and Mockrift is open to anyone on that machine; Activity records the actor as `Local`.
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
- The call log drops these request headers: `Authorization`, `Cookie`, `Proxy-Authorization`, `Idempotency-Key` and
  `Mockrift-Key`. It drops `Set-Cookie` from responses. The `mockrift_key` query parameter is never available to
  `{{request.query.*}}`.
- Logged bodies are capped at 16 KiB. Calls and state changes older than `MOCKRIFT_REQUEST_LOG_RETENTION` (7 days by
  default) are purged.

## Backup and restore

Back up the database and the master key together; one without the other cannot decrypt provider keys or signing
secrets. The commands, and how upgrades and migrations behave, are in
[Configuration and deployment](../configuration/#backup-restore-and-upgrades).

## Reporting a vulnerability

Please use [GitHub's private reporting](https://github.com/glennprays/mockrift/security/advisories/new). The
[security policy](https://github.com/glennprays/mockrift/blob/main/SECURITY.md) lists what is in scope.

Next: [Troubleshooting](../troubleshooting/).
