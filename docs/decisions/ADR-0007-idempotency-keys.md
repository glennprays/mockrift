# ADR-0007: Idempotency Keys on Create Endpoints

Status: **Accepted**  
Date: 2026-12-03  
Owners: glennprays

## Context and problem

Every request to an entity `create` endpoint starts a new instance (P2-01), so a retried POST makes a second transfer. The product brief and acceptance table require: same key and same request give one logical result; same key with a different request is rejected; concurrent requests with one key create one instance. `docs/architecture/02-domain-and-data.md` proposed `idempotency_records` unique per sandbox with a 409 for a reused key.

## Decision

Applies only to endpoints with `"entity": {"action": "create"}`; read and stateless endpoints ignore the header.

| Request | Response |
|---|---|
| No `Idempotency-Key`, endpoint `optional` (default) | As before: new instance, no record |
| No key, endpoint `"idempotencyKey": "required"` | 400 `IDEMPOTENCY_KEY_REQUIRED` |
| Header sent twice, blank, or over 255 characters | 400 `IDEMPOTENCY_KEY_INVALID` |
| New key | New instance; the rendered response is stored |
| Same key, same request hash, response stored | Stored status, headers and body byte-for-byte, no stub delay, plus `Idempotent-Replayed: true` |
| Same key, same request hash, first still in flight | 409 `IDEMPOTENCY_KEY_IN_PROGRESS` with `Retry-After: 1` |
| Same key, different request hash | 422 `IDEMPOTENCY_KEY_REUSED` |
| Record expired (`expires_at <= now`) | Treated as a new key |

1. **Scope** is `(run, endpoint, key)`. The key is stored only as `sha256(endpointRef || "\n" || key)`; the request log already redacts the header.
2. **Request hash** is `sha256(METHOD || "\n" || URL as received (path and query) || "\n" || raw body bytes)`. Headers other than the key are not hashed.
3. **Atomicity**: the record is claimed with `INSERT ... ON CONFLICT (run_id, key_hash) DO UPDATE ... RETURNING` in the same transaction as the instance. A concurrent duplicate blocks on the unique index until the first transaction commits, then reads its record. Uniqueness is enforced by the database, not prechecked.
4. **Lifetime**: `mockrift.simulation.idempotency.ttl` (default 24 h) on the injectable clock; a scheduled purge deletes expired rows; records also go with their run.
5. **Replay** returns the stored rendered response, not a re-render, so `{{instance.state}}`, `{{randomValue}}` and `{{now}}` do not change between attempts.

## Alternatives and trade-offs

- **409 for a reused key** (the earlier repo docs): rejected; the IETF draft uses 422 for it and 409 for in-progress, so clients can tell "fix the request" from "retry later" by status.
- **Re-render on retry**: simpler, but the body changes with instance state and random helpers, which is not "the same result".
- **Sandbox-wide scope**: a republish starts a new run, so a replayed `transferId` from the old run would 404 on GET.

## Consequences, risks and migration

- A duplicate arriving before the first response is stored gets 409. The response is stored before the stub delay elapses, so this window is the rendering time, not `delayMs`.
- If storing the response fails or the process dies between commit and store, that key answers 409 until it expires (bounded by the TTL). No takeover rule is added.
- Stored responses are rendered mock output kept in clear for the TTL, capped at 64 KB each (`mockrift.simulation.idempotency.max-snapshot-bytes`); the key itself is hashed.
- V4 adds a table only; rollback is reverting the code. Scenario schema stays 0.3 (new optional property).

## Test/evidence of suitability

`MockriftStatefulTests`: 8-thread race creates one instance; replay bytes equal the first response; TTL boundary at exactly the TTL.
