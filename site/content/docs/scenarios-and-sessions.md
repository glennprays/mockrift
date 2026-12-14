---
title: Scenarios and sessions
description: Isolate test data with Mockrift-Session, force a failure for one call with Mockrift-Scenario, or for everyone for a while.
order: 6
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
- A mock holds up to 500 sessions. A call that would start one more gets `429 too_many_sessions`.
- A session unused for 24 hours is removed with its records, pending state changes and idempotency keys. `shared` is
  never removed.

Give each test (or each CI job) its own session name and tests stop stepping on each other.

### Resetting a session

Reset a session from the mock's **Sessions** section or from CI (see [CI and import](../ci-and-import/)). A reset
removes the session's records, pending state changes and idempotency keys, and restarts its scenario counters. Initial
records are seeded again on the session's next call.

Resetting `shared` always asks for confirmation; through the API, a reset of `shared` without `?confirm=true` gets
`409 CONFIRM_REQUIRED`.

To look at a session's data, open a resource and choose its **Records** tab.

## Scenarios

A scenario is a named set of up to 100 effects. Its **slug** is what you send in the header, for example
`insufficient-balance`: lower-case letters, digits and dashes, up to 63 characters (`[a-z0-9][a-z0-9-]{0,62}`).

Effects on an endpoint:

| Effect | What it does |
|---|---|
| `use_response` | Answer with a specific response of the endpoint (for example the 402), skipping response rules |
| `status` | Answer with a given status (`100` to `599`) and the body `{"error":"scenario_<slug>","message":...}` |
| `delay` | Add `1` to `60000` ms to the response's delay. The total delay is capped at `60000` ms. |
| `timeout` | Wait `delayMs` (`1` to `60000` ms, `30000` by default), then answer `504` with `{"error":"scenario_<slug>",...}` |
| `reset_connection` | Close the connection with no response at all, and so no `Mockrift-Scenario-Applied` header |

Effects on a resource's webhooks and records:

| Effect | What it does |
|---|---|
| `webhook_duplicate` | Deliver the event a second time (same event id) right after the first delivery succeeds |
| `webhook_early` | Deliver the event before the state change is visible |
| `webhook_drop` | Record the event but never deliver it (its delivery ends as `SUPPRESSED`) |
| `move_to_state` | Move the record to a given state at once |

Each effect has a **pattern**:

| Pattern | Fires |
|---|---|
| `always` | On every call |
| `every_nth` | On every Nth call |
| `next_n` | On the next N calls only. A session reset starts the count again. |
| `percent` | On `1` to `100` percent of calls, from a seeded generator |

Counters are kept per session and per source (header or for everyone), so a test run gets the same answers every time.

### For one call

Send the slug in `Mockrift-Scenario`. Only that call is affected:

```bash
curl -s -X POST http://localhost:8081/s/payments/transfers \
  -H 'Mockrift-Session: ci-pr-48' -H 'Mockrift-Scenario: insufficient-balance' \
  -H 'Content-Type: application/json' -d '{"amount":"10"}'
# 402 {"error":"insufficient_balance", ...}
```

- Several scenarios can be combined with commas (`Mockrift-Scenario: provider-timeout, insufficient-balance`); later
  ones win on the same target.
- Names are trimmed and lower-cased. At most 20 names are honoured: unknown names, and names after the 20th, are
  ignored.
- The response carries `Mockrift-Scenario-Applied` with the scenarios that actually fired.

### For everyone

On the **Scenarios** page, or the per-mock Scenarios tab, a switch turns a scenario on for every call to that mock: for
15 minutes, an hour, until the end of the day, or until you turn it off. Through the API, an end time can be up to 31
days ahead.

The status bar at the bottom of the workbench shows what is on and who turned it on, and Activity records it. The
status bar and the Scenarios page update live over `/api/v1/events` (server-sent events), so everyone sees a switch the
moment it flips.

Order of precedence for a call: scenarios in the header, then scenarios on for everyone, then response rules, then the
default response.

## Reading what happened

**Traffic** shows calls, state changes and webhook deliveries in one feed, filtered by mock, session or kind. Opening
a call shows the request, the response, which scenarios applied and, for unmatched calls, the nearest endpoint and why
it did not match. **Create endpoint from this call** turns an unmatched call into a new tab.

Next: [Webhooks](../webhooks/).
