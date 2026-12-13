---
title: Scenarios and sessions
description: Isolate test data with Mockrift-Session, force a failure for one call with Mockrift-Scenario, or for everyone for a while.
order: 4
---

Two request headers make Mockrift usable from parallel tests: `Mockrift-Session` decides whose data a call sees, and
`Mockrift-Scenario` decides how this one call should misbehave.

## Sessions

Every record belongs to a session, named by the `Mockrift-Session` header:

```bash
curl -s -X POST http://localhost:8081/s/payments/transfers \
  -H 'Mockrift-Session: ci-pr-48' -H 'Content-Type: application/json' -d '{"amount":"10"}'
```

- A call only sees records, idempotency keys and pending state changes of its own session.
- Without the header, the call uses the `shared` session.
- Session names may use letters, digits, dots, dashes, colons and underscores, up to 128 characters. Anything else gets
  `400 invalid_session`.
- **Send** in the workbench uses your own preview session, so trying a change never touches test data.

Give each test (or each CI job) its own session name and tests stop stepping on each other. Reset a session from the
mock's **Sessions** section or from CI (see [CI and import](../ci-and-import/)). Resetting `shared` always asks for
confirmation.

## Scenarios

A scenario is a named set of effects. Its **slug** is what you send in the header, for example
`insufficient-balance`. Effects on an endpoint:

| Effect | What it does |
|---|---|
| `use_response` | Answer with a specific response of the endpoint (for example the 402) |
| `status` | Answer with a given status code |
| `delay` | Add a delay before answering |
| `timeout` | Hold the call long enough for the client to time out |
| `reset_connection` | Close the connection without an answer |

Effects on a resource's webhooks and records:

| Effect | What it does |
|---|---|
| `webhook_duplicate` | Deliver the event more than once (same event id) |
| `webhook_early` | Deliver the event before the state change is visible |
| `webhook_drop` | Record the event but never deliver it |
| `move_to_state` | Move the record to a given state |

Each effect has a **pattern**: `always`, `every_nth` (every Nth call), `next_n` (the next N calls) or `percent`.
Counters are kept per session, and `percent` uses a seeded generator, so a test run gets the same answers every time.

### For one call

Send the slug in `Mockrift-Scenario`. Only that call is affected:

```bash
curl -s -X POST http://localhost:8081/s/payments/transfers \
  -H 'Mockrift-Session: ci-pr-48' -H 'Mockrift-Scenario: insufficient-balance' \
  -H 'Content-Type: application/json' -d '{"amount":"10"}'
# 402 {"error":"insufficient_balance", ...}
```

Several scenarios can be combined with commas (`Mockrift-Scenario: provider-timeout, insufficient-balance`); later
ones win on the same target. Unknown names are ignored. The response carries `Mockrift-Scenario-Applied` with the
scenarios that actually fired.

### For everyone

On the **Scenarios** page, or the per-mock Scenarios tab, a switch turns a scenario on for every call to that mock: for
15 minutes, an hour, until the end of the day, or until you turn it off. The status bar at the bottom of the workbench
shows what is on and who turned it on, and Activity records it.

Order of precedence for a call: scenarios in the header, then scenarios on for everyone, then response rules, then the
default response.

## Reading what happened

**Traffic** shows calls, state changes and webhook deliveries in one feed, filtered by mock, session or kind. Opening
a call shows the request, the response, which scenarios applied and, for unmatched calls, the nearest endpoint and why
it did not match. **Create endpoint from this call** turns an unmatched call into a new tab.

Next: [Webhooks](../webhooks/).
