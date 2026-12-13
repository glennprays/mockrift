---
title: Webhooks
description: Signed, at-least-once webhook delivery with stable event ids, retries, and a default-deny host allowlist.
order: 5
---

When a state change has `emits` set (for example `transfer.completed`), Mockrift records a webhook event and delivers
it to the mock's receivers. Delivery is durable: events and jobs live in PostgreSQL, so a restart does not lose them.

## Where events go

- **Receivers** on the mock (its **Webhooks** section) get every event of that mock.
- A record can carry its own URL: an endpoint whose data action creates records can read it from the
  `Mockrift-Callback-Url` request header. That record's events go there instead.

Either way, the host must be allowed by the operator.

## Allow hosts first

Outbound delivery is default-deny. Set the hosts Mockrift may call:

```bash
# .env
MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=host.docker.internal,receiver.internal
```

A URL on any other host is refused when you save it, when a record is created with it, and again when the worker dials
(the check uses the address actually connected to). Redirects are never followed. The Server section of Settings shows
the current list read-only.

## What a delivery looks like

```http
POST /hook HTTP/1.1
Content-Type: application/json
Mockrift-Event-Id: evt_5b0f0c2e9a3d4c1fa0b7e3d2c1a09f88
Mockrift-Attempt-Id: att_3f1d...
Mockrift-Timestamp: 1781345012
Mockrift-Signature: v1=6a8f...
```

```json
{
  "id": "evt_5b0f0c2e9a3d4c1fa0b7e3d2c1a09f88",
  "type": "transfer.completed",
  "createdAt": "2026-12-13T09:23:32Z",
  "data": { "resource": "transfers", "record": { "id": "...", "state": "SUCCESS", "amount": "150000" } }
}
```

## Verify the signature

`Mockrift-Signature` is `v1=` followed by the hex HMAC-SHA256 of `timestamp + "." + body`, keyed with the mock's
signing secret. The secret is shown once when the mock is created and once more each time you rotate it.

```bash
expected="v1=$(printf '%s.%s' "$TIMESTAMP" "$BODY" | openssl dgst -sha256 -hmac "$SECRET" -hex | awk '{print $NF}')"
[ "$expected" = "$SIGNATURE" ] && echo valid
```

Compare in constant time in real code, and reject timestamps that are too old for your taste.

## At least once, so deduplicate

A delivery succeeds on any 2xx. Mockrift retries on connection errors, timeouts, 408, 425, 429 and 5xx, up to 6
attempts with exponential backoff (1 second doubling up to 60 seconds, with jitter). Other statuses, and redirects, end
the delivery as failed.

Retries reuse the same `Mockrift-Event-Id` and get a new `Mockrift-Attempt-Id`. A worker that crashes mid-delivery
leaves a lease that expires after 60 seconds; the event is then delivered again. Your receiver can therefore see an
event twice and should store the event ids it has processed. Scenario effects (`webhook_duplicate`, `webhook_drop`,
`webhook_early`) let you test exactly that.

## Seeing deliveries

Traffic lists every event with its status and attempts; opening one shows the headers and response code of each
attempt. From CI, wait for a delivery with the `deliveries/wait` endpoint described in [CI and import](../ci-and-import/).

Next: [CI and import](../ci-and-import/).
