# Workbench v2 item shapes

Items are JSON values. The server generates every id (UUID) and drops unknown fields. Errors are `422 VALIDATION` with `error.details = [{field, message}]`; field paths are UI paths such as `responses[1].status`.

## Endpoint
```json
{
  "id": "uuid", "name": "Create transfer",
  "method": "POST", "path": "/transfers/{id}",
  "data": { "action": "none|create|read|update|delete", "resourceId": "uuid|null",
            "mapping": { "amount": "{{request.body.amount}}" }, "callbackFrom": "header|none" },
  "responses": [
    { "id": "uuid", "name": "", "status": 201, "delayMs": 0,
      "headers": { "Content-Type": "application/json" },
      "body": { "id": "{{uuid}}" },          // JSON value or string or null
      "rule": null }                          // null = the default response; exactly one
  ],
  "idempotency": { "mode": "off|optional|required", "header": "Idempotency-Key", "ttlSeconds": 86400,
                   "conflictStatus": 409, "conflictBody": null }
}
```
Rule: `{ "source": "header|query|path|body", "name": "X-Tier | q | id | amount", "op": "equals|not_equals|contains|exists", "value": "..." }`. Responses are checked in list order; the response without a rule is the default.

## Resource
```json
{ "id": "uuid", "name": "transfers", "states": ["PROCESSING","SUCCESS"], "initialState": "PROCESSING",
  "stateChanges": [ { "id": "uuid", "from": "PROCESSING", "to": "SUCCESS",
                      "trigger": { "type": "after", "afterMs": 10000 }
                                 | { "type": "call", "endpointId": "uuid" } | { "type": "scenario" },
                      "emits": "transfer.completed|null" } ],
  "initialRecords": [ { "id": "t1", "amount": 10 } ] }
```
Changing `states`, `initialState` or `initialRecords` of a saved resource is a reset change.

## Scenario
```json
{ "id": "uuid", "name": "Insufficient balance", "slug": "insufficient-balance",
  "effects": [ { "id": "uuid", "kind": "use_response|delay|status|timeout|reset_connection|webhook_duplicate|webhook_early|webhook_drop|move_to_state",
                 "target": { "endpointId": "uuid" } | { "resourceId": "uuid" },
                 "params": { "responseId": "uuid" } | { "delayMs": 500 } | { "status": 503 } | { "state": "FAILED" },
                 "pattern": { "type": "always|every_nth|percent|next_n", "n": 3 } } ] }
```

## Template values
`{{request.body.a.b}}`, `{{request.header.x}}`, `{{request.query.q}}`, `{{request.method}}`, `{{request.path}}`, `{{path.id}}`, `{{record.field}}`, `{{records}}`, `{{uuid}}`, `{{now}}`, `{{timestamp}}`. A JSON string that is exactly one value keeps the value's type. Resolved values are never evaluated again.

## Save protocol
`POST /api/v1/mocks/{mockId}/items/{kind}` creates; `PUT .../items/{kind}/{id}` with `{baseRevision, item, force?, confirmReset?}` updates. `baseRevision` is the `currentRevision` of the `GET /mocks/{id}` the tab was loaded from (or the `revision` returned by that tab's last save). Answers:
- `200/201 {item, revision, created}`: live.
- `409 SAVE_CONFLICT`: `details[0] = {item (theirs), revision, by, at}`; offer View changes, Keep mine (resend with `force:true`), Load theirs.
- `409 RESET_REQUIRED`: `details = [{resourceId, resourceName, sessions:[{session, records, pending}]}]`; show the reset dialog, resend with `confirmReset:true`.
- `409 IN_USE`: another item still depends on this one.
- `422 VALIDATION`: field errors.
`POST /api/v1/preview` runs an unsaved endpoint; see the contract.
