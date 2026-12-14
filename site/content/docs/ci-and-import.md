---
title: CI and import
description: Drive Mockrift from a test pipeline by mock address, create API tokens, and import or export OpenAPI 3 and Postman collections.
order: 8
---

Tests talk to the mock listener like any other HTTP client. For setup and assertions, the management API has a small
CI surface addressed by the mock's slug, so a pipeline never needs a mock id.

## API tokens

Create a token in **Settings > Access > API tokens for CI**. It is shown once (it starts with `mrk_`) and stored as a
hash. Send it as a bearer token; every action it takes is recorded in Activity under the token's name.

```bash
export MOCKRIFT=http://localhost:8080/api/v1
export AUTH="Authorization: Bearer $MOCKRIFT_TOKEN"
```

- Token names are 1 to 64 characters and unique; a name in use gets `409 TOKEN_NAME_IN_USE`.
- A token cannot manage access: calls to `/api/v1/access/*` with a token get `403`.
- The `MOCKRIFT_ADMIN_TOKEN` from `.env` works too, but a named token per pipeline is easier to audit and revoke.

A mock can also require an **access key** (it starts with `mrkey_`), turned on in the mock's settings. Every listener
call to that mock must then send it in the `Mockrift-Key` header or the `mockrift_key` query parameter, or it gets
`401 access_key_required`. The management API, including the CI endpoints below, uses your token instead.

## The CI API

All paths are under `/api/v1/mocks/by-slug/{slug}`.

| Method and path | What it does |
|---|---|
| `POST /sessions/{key}/reset` | Remove the session's records, pending state changes and idempotency keys. Answers `{session, records, pending}` with the counts removed. `shared` needs `?confirm=true`, otherwise `409 CONFIRM_REQUIRED`. |
| `GET /sessions/{key}/records?resource=transfers` | Up to 1000 records of one resource in the session. The resource name matches ignoring case. Initial records are seeded first if the session has not used the resource yet. |
| `GET /sessions/{key}/calls?since=2026-01-01T12:00:00Z&limit=100` | Calls in the session, oldest first. `since` is an RFC 3339 timestamp; `limit` is 1 to 500, 100 by default. |
| `GET /sessions/{key}/deliveries/wait?event=transfer.completed&timeout=30s` | Wait until a delivery of that event succeeds (status `DONE`). Pending and failed deliveries do not count. `timeout` takes `ms`, `s` or `m`, at most 120 seconds. Answers `408` with the deliveries seen if none succeeds in time. |
| `GET /export?format=postman` or `format=openapi` | The mock as a Postman v2.1 collection or an OpenAPI 3 document, sent as a file download (`Content-Disposition: attachment`) |

### Setup endpoints

| Method and path | What it does |
|---|---|
| `GET /api/v1/mock-templates` | The built-in templates |
| `POST /api/v1/mocks/from-template` | Create a mock from `payment-transfer`, `payout-webhook`, `kyc-check` or `crud-resource` |
| `POST /api/v1/import/analyze` | Read an OpenAPI or Postman document and list what it would create |
| `POST /api/v1/import/apply` | Create the items from an analysis |

Errors from the management API share one shape:

```json
{ "error": { "code": "CONFIRM_REQUIRED", "message": "...", "requestId": "...", "details": [] } }
```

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
  where the document has them. Swagger 2.0 is rejected; convert it to OpenAPI 3 first.
- **Postman Collection v2.1**: one endpoint per request, with its raw request body and saved example responses.
  Request headers, auth and variables are not imported.

You see what will be created before anything is saved, and can import into a new mock or an existing one (existing
items are left alone unless **Replace** is on). An analysis is kept for 30 minutes; applying it later gets
`410 ANALYSIS_EXPIRED`.

What the importer does with a document:

- A path pair such as `/things` and `/things/{id}` becomes a `things` resource with create, read, update and delete
  endpoints.
- The first 2xx response becomes the default. Each other response gets a placeholder rule on the `X-Mock-Response`
  header, so **Send** can reach it; replace it with a rule of your own.
- `HEAD`, `OPTIONS` and `TRACE` operations are skipped and listed. `callbacks`, `security` and `servers` are ignored.
- Internal `$ref`s are followed up to 8 levels; external ones are listed as unsupported.

Limits, to keep untrusted documents safe:

| Limit | Value |
|---|---|
| Document size | 1,048,576 characters (1 MiB) |
| Operations | 200 |
| Nesting depth | 64 levels |
| YAML anchors and aliases | Rejected |
| Duplicate JSON keys | Rejected |

URL imports go through the same outbound guard as webhooks: the host must be in `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS`,
redirects are not followed, only a 2xx answer is read, and the fetch times out after 10 seconds.

## Export

`GET /export?format=postman|openapi` (or the export buttons in the mock overview) gives a collection or document whose
server URL is the mock's listener address.

- OpenAPI exports are version `3.0.3`.
- Postman exports use a `{{baseUrl}}` variable and write path parameters as `:id`.
- Each endpoint's example request is included.
- Exports contain no ids, signing secrets or access keys.

Next: [Agent and security](../agent-and-security/).
