# ADR-0008: Durable Callback Outbox, Leasing and SSRF Policy

Status: **Accepted**  
Date: 2026-12-03  
Owners: glennprays

## Context and problem

P2 requires a callback when a transition commits, surviving restarts, without claiming exactly-once delivery. The callback target is an arbitrary URL a user typed, so the sender is an SSRF vector (threat model, D-009).

## Decision

- **Declaration.** Schema 0.3 gains top-level `webhooks` (name, url, retry policy) and an optional transition `emits: {webhook, eventType}`. The URL is part of the immutable revision. Whether a host may actually be called is a deployment setting, not part of the definition.
- **Outbox.** The transition worker inserts one `webhook_events` row and one `delivery_jobs` row in the same transaction as the state compare-and-set. `(run_id, instance_id, transition_seq)` is unique, so one transition emits at most one event. The retry policy is copied into the job, so a republish cannot change in-flight jobs.
- **Leasing.** The delivery worker claims PENDING-and-due or LEASED-and-expired jobs with `FOR UPDATE SKIP LOCKED`, sets `LEASED` with `lease_owner` and a 30 s `lease_until`, and **commits before any HTTP I/O**. The result is written in a second transaction guarded by `lease_owner = me AND status = 'LEASED'`; a worker that lost its lease cannot overwrite the recovering worker's result. A lease is not an exactly-once guarantee.
- **Shutdown.** The scheduler stops claiming; deliveries interrupted mid-flight leave their job `LEASED` and are recovered after the lease expires (default 60 s). A job whose lease expired with no attempts left is marked `DEAD` (`LEASE_EXPIRED`) instead of looping.
- **At-least-once.** The `eventId` is stable across attempts; each attempt has its own `attemptId`. A receiver that succeeds but whose acknowledgement is lost will be called again; receivers must deduplicate on `eventId`.
- **Retry policy.** Retryable: timeout, connect/TLS/DNS failure, 408, 425, 429, 5xx. Terminal: other 4xx, a blocked destination, an oversized response. Exponential backoff with jitter, capped at `maxDelayMs`, up to `maxAttempts`, then `DEAD`.
- **Republish and archive.** Ending a run cancels its undelivered jobs (`PENDING` and `LEASED`; status `CANCELLED`) in the same transaction that cancels its pending transitions. A delivery already in flight may still complete; its result write is dropped because the job is no longer `LEASED`.
- **SSRF policy (resolves D-009).** Default deny: a destination host must appear in `mockrift.callbacks.allowed-hosts` (empty by default), loopback and private addresses included. Redirects are not followed. The address is validated at connect time, for every resolved address, so DNS rebinding cannot swap it. Link-local (`169.254.0.0/16`, `fe80::/10`), the cloud metadata address, unspecified and multicast addresses are rejected even if the host is listed. Only `http` and `https`; no userinfo in URLs. Responses are read up to 64 KB and discarded.
- **Signing.** `Mockrift-Signature: v1=<hex HMAC-SHA256(secret, timestamp + "." + body)>` with `Mockrift-Timestamp` (epoch seconds from the injectable clock). The secret is supplied per sandbox by the operator with `PUT /api/v1/sandboxes/{id}/callback-signing-secret` (write-only; never returned; a second PUT rotates it for later attempts). Without a secret no callback is sent: the attempt is recorded as `SIGNING_SECRET_MISSING` and retried within the job's policy. Stored unencrypted in the local MVP database; encryption at rest belongs to D-006.

## Alternatives considered

- JDK `HttpClient`: no per-request resolver hook; pinning an address needs the JVM-global `jdk.httpclient.allowRestrictedHeaders=host` and breaks TLS SNI. Rejected.
- A callback URL per sandbox setting outside the definition: runs would not be replayable from the revision. Rejected.
- Kafka/RabbitMQ outbox: unneeded ops cost (ADR-0001).

## Consequences

New tables (V5), a second background worker, and a mandatory allowlist before any callback is sent. Receivers see duplicates by design. Replay scenarios and fault profiles remain P2-03.
