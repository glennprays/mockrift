---
title: CI and import
description: Drive Mockrift from a test pipeline by mock address, create API tokens, and import or export OpenAPI 3 and Postman collections.
order: 6
---

Tests talk to the mock listener like any other HTTP client. For setup and assertions, the management API has a small
CI surface addressed by the mock's slug, so a pipeline never needs a mock id.

## API tokens

Create a token in **Settings > Access > API tokens for CI**. It is shown once and stored as a hash. Send it as a bearer
token; every action it takes is recorded in Activity under the token's name.

```bash
export MOCKRIFT=http://localhost:8080/api/v1
export AUTH="Authorization: Bearer $MOCKRIFT_TOKEN"
```

The `MOCKRIFT_ADMIN_TOKEN` from `.env` works too, but a named token per pipeline is easier to audit and revoke.

## The CI API

All paths are under `/api/v1/mocks/by-slug/{slug}`.

| Method and path | What it does |
|---|---|
| `POST /sessions/{key}/reset` | Remove the session's records, pending state changes and idempotency keys. `shared` needs `?confirm=true`. |
| `GET /sessions/{key}/records?resource=transfers` | The session's records of one resource |
| `GET /sessions/{key}/calls?since=2026-01-01T12:00:00Z&limit=100` | Calls in the session, oldest first |
| `GET /sessions/{key}/deliveries/wait?event=transfer.completed&timeout=30s` | Wait until a delivery of that event succeeds; `408` with the deliveries seen if it does not |
| `GET /export?format=postman` or `format=openapi` | The mock as a Postman v2.1 collection or an OpenAPI 3 document |

## A test, end to end

```bash
SLUG=payments
SESSION="ci-$GITHUB_RUN_ID"
MOCK=http://localhost:8081/s/$SLUG

# 1. start clean
curl -sf -X POST -H "$AUTH" "$MOCKRIFT/mocks/by-slug/$SLUG/sessions/$SESSION/reset"

# 2. run the code under test against $MOCK with these headers on every call:
#    Mockrift-Session: $SESSION
#    Mockrift-Scenario: insufficient-balance   (only in the test that needs the failure)

# 3. assert what your app called and what it stored
curl -sf -H "$AUTH" "$MOCKRIFT/mocks/by-slug/$SLUG/sessions/$SESSION/calls" | jq '.items | length'
curl -sf -H "$AUTH" "$MOCKRIFT/mocks/by-slug/$SLUG/sessions/$SESSION/records?resource=transfers"

# 4. wait for the webhook your app should react to
curl -sf -H "$AUTH" "$MOCKRIFT/mocks/by-slug/$SLUG/sessions/$SESSION/deliveries/wait?event=transfer.completed&timeout=30s"
```

Because every job uses its own session, jobs can run in parallel against one Mockrift without sharing records.

## Import

In the workbench choose **Import**, then paste text, upload a file, or give a URL. Mockrift reads:

- **OpenAPI 3** (JSON or YAML): one endpoint per operation, with a response per documented status and example bodies
  where the document has them.
- **Postman Collection v2.1**: one endpoint per request, with saved example responses.

You see what will be created before anything is saved, and can import into a new mock or an existing one (existing
items are left alone unless **Replace** is on). The first 2xx response becomes the default; other responses are kept
and need a rule you write. URL imports
go through the same outbound guard as webhooks, so the host must be in `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS`, and
redirects are not followed.

## Export

`GET /export?format=postman|openapi` (or the export buttons in the mock overview) gives a collection or document whose
server URL is the mock's listener address. Exports contain no ids, signing secrets or access keys.

Next: [Agent and security](../agent-and-security/).
