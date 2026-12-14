---
title: Webhooks
description: Signed, at-least-once webhook delivery with stable event ids, retries, and a default-deny host allowlist.
order: 6
---

When a state change has `emits` set (for example `transfer.completed`), Mockrift records a webhook event and delivers
it. Delivery is durable: events and jobs live in PostgreSQL, so a restart does not lose them.

## Where events go

- **Receivers** on the mock (its **Webhooks** section) get every event of that mock by default.
- A record can carry its own URL. On a `create` endpoint whose **Callback source** is set to
  **From Mockrift-Callback-Url**, a call can send that header:

  ```bash
  curl -s -X POST http://localhost:8081/s/payments/transfers \
    -H 'Mockrift-Callback-Url: http://host.docker.internal:9000/hook' \
    -H 'Content-Type: application/json' -d '{"amount":"10"}'
  ```

  When the header is present, that record's events go **only** to that URL; the mock's receivers are skipped for it.
  Records created without the header fall back to the mock's receivers.
- With no receivers and no record URL, the event is still recorded and Traffic shows it as "no receiver".

Either way, the host must be allowed by the operator.

## Allow hosts first

Outbound delivery is default-deny. Set the hosts Mockrift may call:

```bash
# .env
MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=host.docker.internal,receiver.internal
```

- List hostnames only, separated by commas: no ports, paths or wildcards. IPv6 literals may be written in brackets.
- `host.docker.internal` reaches the Docker host from inside the container.
- The list is read at startup. Restart Mockrift after changing it.
- URLs must be `http` or `https`, at most 2048 characters, with no user name or password in them.
- Cloud metadata endpoints (`metadata.google.internal`, `metadata`, `metadata.azure.com`, `100.100.100.200`,
  `169.254.*`, `fd00:ec2::254`) and link-local, unspecified and multicast addresses are always refused, even if listed.

A URL on any other host is refused when you save it, when a record is created with it, and again when the worker dials
(the check uses the address actually connected to). Redirects are never followed. The Server section of Settings shows
the current list read-only.

## What a delivery looks like

```http
POST /hook HTTP/1.1
Content-Type: application/json
Content-Length: 182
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

| Header | Value |
|---|---|
| `Mockrift-Event-Id` | `evt_` followed by 32 hex characters. The same for every attempt of one event. |
| `Mockrift-Attempt-Id` | `att_` followed by a UUID. New for each attempt. |
| `Mockrift-Timestamp` | Unix time in seconds when the attempt started |
| `Mockrift-Signature` | `v1=` followed by a lower-case hex HMAC-SHA256 |

The body is sent with a fixed `Content-Length`, never chunked, because many receivers reject chunked requests.

## Verify the signature

`Mockrift-Signature` is `v1=` followed by the hex HMAC-SHA256 of `timestamp + "." + body`, keyed with the UTF-8 bytes
of the mock's signing secret (`whsec_...`). The secret is shown once when the mock is created and once more each time
you rotate it.

```bash
expected="v1=$(printf '%s.%s' "$TIMESTAMP" "$BODY" | openssl dgst -sha256 -hmac "$SECRET" -hex | awk '{print $NF}')"
[ "$expected" = "$SIGNATURE" ] && echo valid
```

Compare in constant time in real code, and reject timestamps that are too old for your taste. Rotating the secret
applies to the next attempts; attempts already made keep the signature they were sent with, as Traffic shows.

## At least once, so deduplicate

A delivery succeeds on any 2xx. Mockrift retries on connection errors, timeouts, 408, 425, 429 and 5xx. Other statuses,
and redirects, end the delivery as failed.

- Up to 6 attempts in total: the first, then 5 retries.
- Nominal waits between attempts of 1, 2, 4, 8 and 16 seconds (capped at 60 seconds), each with jitter in the upper
  half of the wait.
- Each attempt has 10 seconds to answer. A receiver response larger than 64 KiB ends the delivery with
  `RESPONSE_TOO_LARGE`.

Retries reuse the same `Mockrift-Event-Id` and get a new `Mockrift-Attempt-Id`. A worker that crashes mid-delivery
leaves a lease that expires after 60 seconds; the event is then delivered again. Your receiver can therefore see an
event twice and should store the event ids it has processed.

### Delivery states

| Status | Meaning |
|---|---|
| `PENDING` | Waiting for its first attempt or its next retry |
| `LEASED` | A worker is sending it now |
| `DONE` | A receiver answered 2xx |
| `DEAD` | Failed for good; the error code says why |

| Error code | Meaning |
|---|---|
| `BLOCKED` | The host is not allowed, or resolves to a refused address |
| `TIMEOUT` | No answer within 10 seconds (retried) |
| `CONNECT_FAILED` | The connection could not be made (retried) |
| `RESPONSE_TOO_LARGE` | The receiver answered with more than 64 KiB |
| `SUPPRESSED` | A `webhook_drop` scenario kept it off the wire |
| `LEASE_EXPIRED` | The worker stopped mid-attempt on the last allowed attempt |
| `SIGNING_SECRET_MISSING` | The mock's signing secret could not be read (retried) |

### Testing duplicates and drops

Scenario effects let you test your receiver's handling:

- `webhook_duplicate` sends one extra copy, with the same event id, right after the first delivery succeeds.
- `webhook_drop` records the event but never sends it; its delivery ends as `DEAD` with `SUPPRESSED`.
- `webhook_early` sends the event before the state change is visible.

Scenario names sent with the `create` call travel with the record's scheduled state changes, so a webhook effect named
at create time still applies when the change fires ten seconds later.

## Seeing deliveries

Traffic lists every event with its status and attempts; opening one shows the headers and response code of each
attempt. The management API has the same data:

| Method and path | What it returns |
|---|---|
| `GET /api/v1/mocks/{id}/deliveries?limit=50` | Recent deliveries of a mock, newest first (`limit` 1 to 200, 50 by default) |
| `GET /api/v1/mocks/{id}/deliveries/{eventId}` | One event with all its attempts |

From CI, wait for a delivery with the `deliveries/wait` endpoint described in [CI and import](../ci-and-import/).

Next: [CI and import](../ci-and-import/).
