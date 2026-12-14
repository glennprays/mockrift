---
title: Troubleshooting
description: Common startup errors, HTTPS proxy CSRF fixes, save conflicts, webhook failures, and listener error codes.
order: 10
---

Start with the logs: `docker compose logs mockrift` shows why the server stopped or refused a request. The tables
below list the messages and codes you are most likely to meet.

## Startup and deployment

| Symptom | Cause | Fix |
|---|---|---|
| Exits with "Mockrift is listening beyond localhost, so authentication is required" | Mockrift listens beyond localhost (always true in Docker) with no way to sign in | Set `MOCKRIFT_ADMIN_TOKEN` or `MOCKRIFT_TEAM_PASSWORD` in `.env`, then `docker compose up -d` |
| Exits with "encrypted secrets exist in the database but no master key was found" | The database holds encrypted provider keys or signing secrets, but `/data/secret.key` is gone and `MOCKRIFT_SECRET_KEY` is unset | Restore the key file into the `mockrift-data` volume, or set `MOCKRIFT_SECRET_KEY` to the original key. Mockrift never generates a new key over existing secrets. |
| Exits with "cannot access the master key file" | `/data` is not writable by uid 1001 | Use the `mockrift-data` named volume, or give uid 1001 write access to the bind-mounted directory |
| Exits with "MOCKRIFT_DATABASE_URL must start with postgres:// or postgresql://" (or "must include a host", "must include a database name in the path") | The connection URL is malformed. The message names the variable and never prints its value. | Use `postgres://user:password@host:5432/dbname`, percent-encoding special characters in the password |
| Exits with "MOCKRIFT_DB_PORT must be a port number", "MOCKRIFT_DB_NAME contains invalid characters" or "MOCKRIFT_DB_SSLMODE must be one of" | One of the database fields has an invalid value | Fix the named variable in `.env` |
| Startup stops at the database connection and the container restarts | `MOCKRIFT_DB_HOST` (or the URL host) is unreachable, the password is wrong, or the server demands TLS that `sslmode` does not match | Check the host from inside the container's network, the credentials, and set `MOCKRIFT_DB_SSLMODE` (or `?sslmode=` in the URL) to what the server expects, for example `require` |
| Exits with "MOCKRIFT_URL entry must be an http:// or https:// URL" | An entry in `MOCKRIFT_URL` or `MOCKRIFT_LISTENER_URL` has no scheme, or carries a user, query or fragment | Write each entry as `https://host[:port]`, comma-separated |
| Writes in the workbench fail with `403 CSRF_REJECTED` behind an HTTPS proxy | The browser sends an `https://` Origin, and Mockrift does not read `X-Forwarded-*` headers | Set `MOCKRIFT_URL` to the public `https://...` address, comma-separated for several domains. See [Configuration](../configuration/#domains-and-reverse-proxy-https). |
| Webhooks or URL imports refused right after editing `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS` | The list is read at startup | Run `docker compose up -d` so the container restarts with the new value |

## Workbench, webhooks, and runtime

| Code or symptom | Meaning | What to do |
|---|---|---|
| `409 SAVE_CONFLICT` | Someone saved the same item after you opened it | Use **View changes**, then **Keep mine** or **Load theirs** |
| `409 RESET_REQUIRED` | The change would invalidate stored records, for example by removing a state records are in | Confirm the reset of the affected sessions, or keep the state |
| `409 IN_USE` | Another item refers to the one you are deleting or changing | Remove the reference first; the message names it |
| `409 NOTHING_TO_RESTORE` | The selected revision or items already match the current state | Nothing to do |
| `409 SLUG_TAKEN` | Another mock already uses that address | Pick a different slug |
| A webhook stays in **Waiting** | It is `PENDING` between retries, or no worker is running | Check the attempts in Traffic. Make sure `MOCKRIFT_CALLBACKS_WORKER_ENABLED` is not `false`. |
| A webhook ends as `DEAD` | It failed for good; the error code says why | `BLOCKED`: add the host to `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS` and restart. `TIMEOUT` or `CONNECT_FAILED`: the receiver did not answer within 10 seconds or could not be reached. `RESPONSE_TOO_LARGE`: answer with less than 64 KiB. `SUPPRESSED`: a `webhook_drop` scenario was on. `SIGNING_SECRET_MISSING`: the signing secret could not be read; check the master key. |
| State changes never fire | The simulation worker is off | Make sure `MOCKRIFT_SIMULATION_WORKER_ENABLED` is not `false` |
| `429 too_many_sessions` | The mock already holds 500 sessions | Reset or reuse sessions; idle ones are removed after 24 hours |
| `429 record_limit` | The session holds 10,000 records of that resource | Reset the session between test runs |
| `503 TOO_MANY_SUBSCRIBERS` | 200 live-update streams are already open | Close unused workbench tabs, then reload |
| `409 CONVERSATION_BUSY` | The agent is still answering in this conversation | Wait for the turn to finish |
| `409 NO_MODEL` | No default model is configured | Add a provider and choose a model in **Settings > Models** |
| `410 ANALYSIS_EXPIRED` | The import analysis is older than 30 minutes | Read the document again |

## Listener error responses

The mock listener answers with a small JSON body when it cannot serve a call.

| Status and code | Meaning |
|---|---|
| `400 invalid_session` | `Mockrift-Session` has characters other than letters, digits, `.`, `-`, `:` and `_`, or is longer than 128 characters |
| `400 callback_host_not_allowed` | `Mockrift-Callback-Url` points at a host that is not allowed |
| `400 idempotency_key_required` | The endpoint requires an idempotency key and the call has none |
| `400 idempotency_key_invalid` | The idempotency key is longer than 255 characters |
| `401 access_key_required` | The mock requires an access key and the call has none or a wrong one |
| `404 no_endpoint` | The mock exists but no endpoint matches; the body names the `closest` endpoint |
| `404 NO_MATCH` | No mock has that address (unknown or removed slug) |
| `404 not_found` | The endpoint matched but the record does not exist in this session |
| `409 idempotency_key_reused` | The same idempotency key came with a different request (the status and body are configurable) |
| `413 PAYLOAD_TOO_LARGE` | The `Content-Length` is above `MOCKRIFT_LISTENER_MAX_BODY_BYTES` |
| `429 record_limit`, `429 too_many_sessions` | A session or record cap was reached (see above) |
| `500 internal` | The mock could not answer; the server log has the details |

To see why a call missed, open it in **Traffic**: unmatched calls show the nearest endpoint and the reason.

## Quick diagnostic commands

```bash
docker compose ps                          # are both containers up and healthy?
docker compose logs mockrift               # startup errors and refused requests
curl -s http://localhost:8080/api/v1/health    # {"status":"UP"}
curl -s http://localhost:8081/s/__health       # {"listener":"mockrift"}
```

**Settings > Server** in the workbench shows a read-only summary of the running server, including the allowed webhook
hosts.

Still stuck? [Open an issue](https://github.com/glennprays/mockrift/issues) with the log lines and the request you
sent, with any secrets removed.
