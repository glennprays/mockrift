# Golden Example — Payment Provider (synthetic)

Input: 'Create a payment API with POST /transfers and GET /transfers/{id}. Transfers start PROCESSING, become SUCCESS after 10 seconds. Send a webhook when completed. Include timeout and duplicate callback scenarios.'

Expected: POST returns 202 with unique transferId, GET is PROCESSING then SUCCESS after committed transition; completion event creates durable webhook job. Timeout variant holds server response 15s while simulated client uses 5s timeout; duplicate webhook variant sends same eventId with two distinct attempt IDs. Replay/reset creates new run and preserves old trace. No actual money movement, no real account data.

The stateless subset in `scenario.json` validates against schema 0.2 and can be published today; the state transition, webhook, timeout and duplicate behavior need Phase 2. See `docs/product/02-mvp-requirements.md` and `docs/architecture/05-edge-cases-and-tests.md`.
