# Golden Example — Payment Provider (synthetic)

Input: 'Create a payment API with POST /transfers and GET /transfers/{id}. Transfers start PROCESSING, become SUCCESS after 10 seconds. Send a webhook when completed. Include timeout and duplicate callback scenarios.'

Expected: POST returns 202 with unique transferId, GET is PROCESSING then SUCCESS after committed transition; completion event creates durable webhook job. Timeout variant holds server response 15s while simulated client uses 5s timeout; duplicate webhook variant sends same eventId with two distinct attempt IDs. Replay/reset creates new run and preserves old trace. No actual money movement, no real account data.

`scenario.json` validates against schema 0.3 and can be published today: POST creates a transfer in PROCESSING and GET returns SUCCESS once the worker commits the transition 10 seconds later. See `docs/product/02-mvp-requirements.md` and `docs/architecture/05-edge-cases-and-tests.md`.

Send `Idempotency-Key` on POST to make retries return the first response (ADR-0007).

Callbacks (ADR-0008): when a transfer reaches SUCCESS, Mockrift POSTs a signed `transfer.completed` event to `http://localhost:9000/webhooks/transfers`. Before it will call that host, set `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=localhost` (default: deny all) and give the sandbox a signing secret: `PUT /api/v1/sandboxes/{id}/callback-signing-secret` with `{"secret":"..."}`. Verify `Mockrift-Signature` = `v1=` + hex HMAC-SHA256(secret, `Mockrift-Timestamp` + "." + body) and deduplicate on `Mockrift-Event-Id` (delivery is at-least-once).

## Faults, duplicates and reset (ADR-0009)

Import `scenario-faults.yaml` (Import → File) to try these on the same API.

- **Transient 503, then a client timeout, then success.** POST `/transfers` uses a sequence profile: the first call returns 503 `SIMULATED_FAULT` and creates nothing; the second is held 15 s (use a 5 s client timeout) but the transfer is created; retry it with the same `Idempotency-Key` once the held response has finished to get the original 202 back; later calls are normal.
- **Duplicate webhook.** `duplicates: 1` on the webhook sends the same `eventId` twice with distinct `Mockrift-Attempt-Id`s; the receiver must deduplicate.
- **Replay with a seed.** The GET endpoint's probability profile is drawn from the run seed. Reset with a fixed seed (`POST /api/v1/sandboxes/{id}/runs/reset` with `{"seed":42}`) and replay the same requests to see the same choices; reset also restarts sequence counters and keeps old history.

## Run it

`make golden` builds the image, starts an isolated stack (project `mockrift-golden`, ports 18080/18081/19000, its own volume) and walks this example through 503, timeout, duplicate webhook, restart and reset. `MockriftGoldenFlowTests` does the same in-process with a controllable clock.
