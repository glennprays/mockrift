---
title: Mocks and state
description: Endpoints, responses and rules, template values, resources with timed state changes, idempotency, and how Save works.
order: 3
---

A mock has three kinds of items: **endpoints**, **resources** and **scenarios**. This page covers the first two.
Scenarios have their own page: [Scenarios and sessions](../scenarios-and-sessions/).

## Endpoints

An endpoint is a method, a path and an ordered list of responses. Path parameters use braces: `/transfers/{id}`. When
several endpoints could match, the most specific path wins (`/transfers/latest` beats `/transfers/{id}`).

Each response has a status, headers, a body, an optional delay, and an optional **rule**. Responses are checked in list
order; the first whose rule matches answers. Exactly one response has no rule: that is the default.

A rule looks at one part of the request:

```json
{ "source": "body", "name": "amount", "op": "contains", "value": "99999999" }
```

`source` is `header`, `query`, `path` or `body` (dotted names reach nested fields). `op` is `equals`, `not_equals`,
`contains` or `exists`.

## Template values

Response bodies and headers can use these values:

| Value | Meaning |
|---|---|
| `{{request.body.a.b}}` | A field of the JSON request body |
| `{{request.header.x}}`, `{{request.query.q}}` | A request header or query parameter |
| `{{request.method}}`, `{{request.path}}` | The method and the path after the mock address |
| `{{path.id}}` | A path parameter |
| `{{record.id}}`, `{{record.state}}`, `{{record.field}}` | The record this call created, read or changed |
| `{{records}}` | All records of the resource in this session, as a JSON array |
| `{{uuid}}`, `{{now}}`, `{{timestamp}}` | A fresh UUID, the current time (ISO 8601), the current Unix time |

A JSON string that is exactly one template value keeps the value's type, so `"amount": "{{record.amount}}"` can produce
a number. Values from the request are inserted as data and never evaluated again: a request body containing
`{{uuid}}` is echoed literally.

## Resources and records

A resource is a kind of record, for example `transfers`, with a list of states and an initial state. An endpoint's data
action connects it to a resource:

- `create` stores a new record from the request (all body fields, or the fields you map), in the initial state.
- `read` finds the record by the `{id}` path parameter, or lists records for `{{records}}`.
- `update` and `delete` change or remove it.
- `none` leaves data alone.

A missing record gives a 404 from the listener. Records always belong to one session; see
[Scenarios and sessions](../scenarios-and-sessions/).

## State changes

A state change moves a record from one state to another. It has a trigger and can emit a webhook event:

```json
{ "from": "PROCESSING", "to": "SUCCESS",
  "trigger": { "type": "after", "afterMs": 10000 },
  "emits": "transfer.completed" }
```

- `after`: a fixed time after the record entered the `from` state. Due changes are stored in PostgreSQL, so they still
  happen after a restart.
- `call`: when a given endpoint is called for the record (for example `DELETE /transfers/{id}` cancels it).
- `scenario`: only when a scenario's `move_to_state` effect says so.

The state change, the call log entry and the webhook event are committed together. If one fails, none is recorded.

## Idempotency

An endpoint can honour an idempotency header (`Idempotency-Key` by default) in `optional` or `required` mode. The same
key with the same request replays the first answer with `Idempotent-Replayed: true` and creates nothing new. The same
key with a different request gets the conflict status you choose (409 by default). Keys are kept per session for the
configured time (24 hours by default).

## Save is live

There is no draft or publish step. Each tab is a draft only in your browser until you press **Save**. Save sends the
item with the revision your tab was based on; the server validates it, compiles a full snapshot of the mock and stores
it as a new revision, all in one transaction.

- A save that does not compile changes nothing, and the tab shows field errors.
- If someone saved the same item since you loaded it, you get a conflict with **View changes**, **Keep mine** and
  **Load theirs**.
- If a change would invalidate stored records (for example removing a state that records are in), Mockrift asks before
  resetting the affected sessions.
- **Send** runs your unsaved tab in your own preview session, so you can try a change before anyone else sees it.

Every revision is kept. The mock's **History** section lists them and can restore an earlier one as a new revision.

Next: [Scenarios and sessions](../scenarios-and-sessions/).
