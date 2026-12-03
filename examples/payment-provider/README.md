# Golden Example — Payment Provider (synthetic)

Input: 'Create a payment API with POST /transfers and GET /transfers/{id}. Transfers start PROCESSING, become SUCCESS after 10 seconds. Send a webhook when completed. Include timeout and duplicate callback scenarios.'

Expected: POST returns 202 with unique transferId, GET is PROCESSING then SUCCESS after committed transition; completion event creates durable webhook job. Timeout variant holds server response 15s while simulated client uses 5s timeout; duplicate webhook variant sends same eventId with two distinct attempt IDs. Replay/reset creates new run and preserves old trace. No actual money movement, no real account data.

`scenario.json` validates against schema 0.3 and can be published today: POST creates a transfer in PROCESSING and GET returns SUCCESS once the worker commits the transition 10 seconds later; the webhook, timeout and duplicate behavior need P2-02 and P2-03. See `docs/product/02-mvp-requirements.md` and `docs/architecture/05-edge-cases-and-tests.md`.

Send `Idempotency-Key` on POST to make retries return the first response (ADR-0007).

Callbacks (ADR-0008): when a transfer reaches SUCCESS, Mockrift POSTs a signed `transfer.completed` event to `http://localhost:9000/webhooks/transfers`. Before it will call that host, set `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=localhost` (default: deny all) and give the sandbox a signing secret: `PUT /api/v1/sandboxes/{id}/callback-signing-secret` with `{"secret":"..."}`. Verify `Mockrift-Signature` = `v1=` + hex HMAC-SHA256(secret, `Mockrift-Timestamp` + "." + body) and deduplicate on `Mockrift-Event-Id` (delivery is at-least-once).
