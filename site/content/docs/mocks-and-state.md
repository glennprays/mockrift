---
title: Mocks and state
description: Endpoints, responses and rules, template values, resources with timed state changes, idempotency, and how Save works.
order: 4
---

A mock has three kinds of items: **endpoints**, **resources** and **scenarios**. This page covers the first two.
Scenarios have their own page: [Scenarios and sessions](../scenarios-and-sessions/).

A mock's address is its **slug**: lower-case letters, digits and dashes, starting with a letter or digit, up to 63
characters (`[a-z0-9][a-z0-9-]{0,62}`). A slug already in use gets `409 SLUG_TAKEN`.

## Endpoints

An endpoint is a method, a path and an ordered list of responses. Path parameters use braces: `/transfers/{id}`.

### Matching

- Methods: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `HEAD` and `OPTIONS`, matched case-insensitively.
- A trailing slash is ignored, and path segments are percent-decoded before they are compared.
- When several endpoints could match, the most specific wins: at the first segment where two paths differ, a literal
  beats a `{param}`. So `/transfers/latest` beats `/transfers/{id}`.
- Two endpoints with the same method and path shape are rejected on save.
- There are no wildcards, regular expressions or query-based routes.

### Path rules

- At most 512 characters, with no `?`, `#` or empty segments.
- A parameter name starts with a letter and has up to 32 letters, digits or underscores (`{transferId}`). Each name
  appears once per path.

## Responses and rules

Each response has a status, headers, a body, an optional delay, and an optional **rule**. Responses are checked in list
order; the first whose rule matches answers. Exactly one response has no rule: that is the default.

A rule looks at one part of the request:

```json
{ "source": "body", "name": "amount", "op": "contains", "value": "99999999" }
```

`source` is `header`, `query`, `path` or `body`. `op` is `equals`, `not_equals`, `contains` or `exists`.

- Header names match case-insensitively.
- Body names use dots for nested fields and brackets for array items: `items[0].id`.
- A missing value makes `equals` false and `not_equals` true.
- An object or array in the body is compared as its JSON text.
- A repeated header or query parameter uses its first value. Up to 100 query parameters are read.

### Response limits

| Limit | Value |
|---|---|
| Status | `100` to `599` |
| Delay | `0` to `60000` ms |
| Responses per endpoint | Up to 50, exactly one of them the default |
| Headers per response | Up to 50 |
| Body | 256 KiB |

Transport headers are set by the server and cannot be chosen: `content-length`, `transfer-encoding`, `connection`,
`keep-alive`, `upgrade`, `te`, `trailer`, `host` and `set-cookie2`. Line breaks in header values are removed.

Without a `Content-Type` header, a JSON body is sent as `application/json` and a text body as
`text/plain; charset=utf-8`.

An endpoint can also store an **example request**. **Send** uses it, and Postman and OpenAPI exports include it.

## Template values

Response bodies and headers can use these values:

| Value | Meaning |
|---|---|
| `{{request.body}}`, `{{request.body.a.b}}` | The whole JSON request body, or one field of it |
| `{{request.header.x}}`, `{{request.query.q}}` | A request header (any case) or query parameter |
| `{{request.method}}`, `{{request.path}}` | The method and the path after the mock address |
| `{{path.id}}` | A path parameter |
| `{{record}}`, `{{record.id}}`, `{{record.state}}`, `{{record.field}}` | The record this call created, read or changed, whole or one field |
| `{{records}}` | All records of the resource in this session, as a JSON array (`[]` when there are none) |
| `{{uuid}}`, `{{now}}`, `{{timestamp}}` | A fresh UUID, the current time (ISO 8601), the current Unix time |

- Spaces inside the braces are allowed: `{{ record.id }}`.
- A JSON string that is exactly one template value keeps the value's type, so `"amount": "{{record.amount}}"` can
  produce a number.
- A missing value renders as an empty string, or as `null` when it is the whole of a JSON string.
- A rendered response is capped at 1,048,576 characters.
- An unknown root such as `{{foo.bar}}` is rejected when you save.
- Values from the request are inserted as data and never evaluated again: a request body containing `{{uuid}}` is
  echoed literally.

## Resources and records

A resource is a kind of record, for example `transfers`.

- Its name has up to 64 characters and is unique in the mock, ignoring case.
- It has up to 50 states, each matching `[A-Za-z0-9_-]{1,32}`, and an initial state. A resource with no states is
  allowed; its records simply have no `state`.
- **Initial records** (up to 1000, at most 16 KiB each) are seeded into each session the first time that session uses
  the resource.

Every record gets these fields automatically: `id` (`rec_` followed by 12 hex characters), `state` when the resource
has states, `createdAt` and `updatedAt`.

An endpoint's data action connects it to a resource:

- `create` stores a new record in the initial state. With no field mapping, the request body is stored as it is,
  without the reserved fields `id`, `state`, `createdAt` and `updatedAt`. With a mapping, only the mapped fields are
  stored; mapped values are template values.
- `read` returns one record by the last path parameter, or a list for `{{records}}` (at most 100, newest first).
- `update` merges the mapped fields into the record found by the last path parameter.
- `delete` removes the record found by the last path parameter.
- `none` leaves data alone.

A missing record gives `404 not_found`. A session that already holds 10,000 records of a resource gets
`429 record_limit` on create.

A `create` call can carry a `Mockrift-Callback-Url` header; the new record's webhooks then go to that URL. A URL
whose host is not allowed gets `400 callback_host_not_allowed`. See [Webhooks](../webhooks/#where-events-go).

On a resource tab, **Generate CRUD endpoints** creates list, create, read, update and delete endpoints for it.

Records always belong to one session; see [Scenarios and sessions](../scenarios-and-sessions/). A resource's
**Records** tab shows the live records of each session.

## State changes

A state change moves a record from one state to another. It has a trigger and can emit a webhook event:

```json
{ "from": "PROCESSING", "to": "SUCCESS",
  "trigger": { "type": "after", "afterMs": 10000 },
  "emits": "transfer.completed" }
```

- `after`: a fixed time after the record entered the `from` state, from `0` to `604800000` ms (7 days). Due changes
  are stored in PostgreSQL, so they still happen after a restart. A due change is skipped if the record is no longer in
  the `from` state.
- `call`: when a given endpoint is called for the record. Any endpoint that finds the record counts: `read`, `update`
  or `delete` (for example `DELETE /transfers/{id}` cancels it).
- `scenario`: never scheduled on its own. It only describes what happens when a scenario's `move_to_state` effect
  moves the record.

`move_to_state` moves the record at once and cancels its other pending changes. If a state change from the record's
current state to the target state exists, its event is emitted.

Event names match `[A-Za-z0-9._-]{1,64}`, for example `transfer.completed`.

The state change, the call log entry and the webhook event are committed together. If one fails, none is recorded.

## Idempotency

An endpoint can honour an idempotency header in `optional` or `required` mode.

- The header name is configurable; `Idempotency-Key` is the default.
- In `required` mode, a call without the header gets `400 idempotency_key_required`.
- A key longer than 255 characters gets `400 idempotency_key_invalid`.
- The same key with the same request replays the first answer with `Idempotent-Replayed: true`, its original
  `Content-Type` and no delay, and creates nothing new.
- The same key with a different request gets the conflict status you choose (`400` to `599`, `409` by default) and
  your conflict body, or `{"error":"idempotency_key_reused"}`.
- "The same request" means the same method, path, query (sorted) and raw body. Other headers are ignored.
- Keys are kept per session for the endpoint's time to live: 60 to 604,800 seconds (1 minute to 7 days), 24 hours by
  default.

## Save is live

There is no draft or publish step. Each tab is a draft only in your browser until you press **Save**. Save sends the
item with the revision your tab was based on; the server validates it, compiles a full snapshot of the mock and stores
it as a new revision, all in one transaction.

- A save that does not compile changes nothing, and the tab shows field errors.
- If someone saved the same item since you loaded it, you get `409 SAVE_CONFLICT` with **View changes**,
  **Keep mine** and **Load theirs**.
- If a change would invalidate stored records (for example removing a state that records are in), you get
  `409 RESET_REQUIRED` and Mockrift asks before resetting the affected sessions.
- Deleting or changing an item another item refers to gets `409 IN_USE`.

### Trying a change

**Send** runs your unsaved tab in your own preview session (`preview-` followed by a hash), so you can try a change
before anyone else sees it. **Reset my preview data** clears that session. Scripts can do the same with
`POST /api/v1/preview`.

Paste a cURL command into the Path field to fill in the method, path, headers and body. Credential headers
(`Authorization`, `Cookie`, `Proxy-Authorization`) are dropped.

### Keyboard shortcuts

| Keys | Action |
|---|---|
| `Ctrl+S` | Save the current tab |
| `Ctrl+Enter` | Send the current endpoint |
| `Ctrl+T` | New endpoint tab |
| `Ctrl+W` | Close the current tab (asks first when it has unsaved changes) |

On macOS, `Cmd` works in place of `Ctrl`. When the connection drops, you can keep editing; Send and Save wait until
the workbench is back online.

### History and Activity

Every revision is kept. The mock's **History** section lists them and can restore an earlier revision, whole or only
selected items, as a new revision. Restoring something identical to the current state gets `409 NOTHING_TO_RESTORE`.

**Activity** lists who changed what. Saves of the same item by the same person within 10 minutes are grouped into one
line.

Next: [Scenarios and sessions](../scenarios-and-sessions/).
