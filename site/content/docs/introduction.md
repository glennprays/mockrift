---
title: Introduction
description: What Mockrift is, how a call flows through it, and what it deliberately does not do.
order: 1
---

Mockrift is a self-hosted API simulation workbench. You describe what a third-party API answers, press Save, and that
mock is live on its own port. Unlike a static stub, a Mockrift mock keeps records, moves them through states over
time, sends signed webhooks, and can be told to fail for one test without affecting anyone else.

It is meant for backend teams who integrate with payment providers, identity checks, payout services and similar APIs
whose sandboxes are slow, flaky, rate-limited, or missing the failure you need to test.

## How it is built

Mockrift runs as one app container (workbench, management API, mock port, and background workers) next to a
PostgreSQL 18 database. The [Quick start](../quick-start/) brings both up with Docker Compose,
[Docker deployment](../docker-deployment/) covers external databases and upgrades, and
[Configuration](../configuration/) lists every setting.

| Part | Port | What it does |
|---|---|---|
| Control plane | `8080` | The web workbench and the management API under `/api/v1`. Sign-in, saves, revisions, Traffic, the agent. |
| Mock listener | `8081` | Serves your mocks at `/s/{slug}/...`. Only `/s/{slug}/...` is served on the mock port; every other path is rejected. |
| PostgreSQL | internal | Snapshots of every revision, records per session, the call log and the webhook outbox. |
| Webhook worker | outbound | Delivers events to hosts you allowlist, with retries and signatures. |

A call to the listener goes through these steps:

1. The listener finds the mock by its slug and the most specific endpoint by method and path.
2. It picks a response: scenarios named in the `Mockrift-Scenario` header first, then scenarios that are on for
   everyone, then response rules in order, then the default response.
3. If the endpoint creates, reads, updates or deletes records, that happens in the caller's session
   (`Mockrift-Session`), together with the call log entry and any webhook event, in one transaction.
4. Templates such as `{{record.id}}` are filled in once. Values from the request are inserted as data and never
   evaluated again.
5. Due state changes (for example `PROCESSING` to `SUCCESS` after 10 seconds) run in the background and emit webhook
   events, which the worker delivers at least once.

No language model is involved in serving a mock. Every answer comes from the saved snapshot and the stored records, so
the same calls in the same order give the same results.

## Words used in these docs

- **Mock**: a named set of endpoints, resources and scenarios with an address such as `/s/payments`.
- **Endpoint**: a method and path with ordered responses.
- **Resource**: a kind of record (for example `transfers`) with states and state changes.
- **Scenario**: a named set of effects, such as "use the 402 response" or "drop the webhook".
- **Session**: the value of the `Mockrift-Session` header. Records live in a session; without the header, calls use the
  `shared` session.
- **Revision**: what each Save creates. It holds a full snapshot of the mock.

## What Mockrift does not do

- It is not a hosted, multi-tenant service. Run it for your team, on your machine or a private network.
- Webhooks are delivered at least once, not exactly once. Receivers should deduplicate on `Mockrift-Event-Id`.
- It does not mock GraphQL or gRPC, record and replay real traffic, or run a workflow engine.
- The optional agent never runs on the request path and never saves on its own.

Next: [Quick start](../quick-start/).
