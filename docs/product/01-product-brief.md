# Product Brief — Mockrift

## One-liner
**Mockrift: Simulate the unexpected.** AI-assisted platform for repeatable API mocking, stateful async integration scenarios, failure injection and observable execution evidence.

## Primary personas
1. Backend engineer integrating banking/payment/ERP/shipping APIs.
2. QA/SDET validating failure, retry and callback behavior.
3. Platform engineer providing reliable development sandboxes.
Secondary: solution consultants reproducing vendor integrations.

## Jobs-to-be-done / pains
- When a vendor sandbox is down, I can develop against a stable local substitute.
- When the contract is long, I can import an OpenAPI document and propose a useful initial draft instead of manually configuring every stub.
- When a transfer has asynchronous completion, I can test 202 -> polling -> completed webhook without vendor credentials.
- When the remote service times out or sends duplicate webhooks, I can verify my app's idempotency and error handling.
- When a test fails, I can see which request, rule, transition and delivery caused it instead of stitching unrelated logs.

## Non-goals in MVP
Generic n8n-style workflow automation, complete Postman alternative, cloud hosted multi-tenant service, arbitrary JavaScript execution, generic API gateway, financial money movement, real banking credentials, gRPC/GraphQL, LLM in live serving path.

## Product loop
Create sandbox -> manual or AI draft -> review validation -> publish immutable revision -> point integration to mock base URL -> run/switch scenario -> inspect real execution events -> reset/replay/export.

## Core product differentiator (hypothesis, not validated market fact)
A scenario-first experience with AI-generated draft definitions, causal timelines and deterministic async fault simulations, rather than a plain JSON stub builder. Validate via developer interviews and usability tests before claiming product-market fit.

## Golden demo
User asks: 'Create a payment API POST /transfers and GET /transfers/{id}. Starts PROCESSING, becomes SUCCESS after 10s; send a webhook; include timeout and duplicate callback.' AI drafts blueprint; user reviews assumptions and publishes; app sees realistic 202, poll status, webhook, timeout and duplicate; trace displays planned vs actual event data.

## Success measures
- Time from blank workspace to first working sandbox (measured in usability tests).
- Percentage of valid generated drafts requiring manual fixes.
- Determinism: identical version+seed+inputs yields equivalent traces (excluding intentionally variable metadata).
- Crash recovery: queued callback attempts are not silently lost.
- Correctness under concurrency: no duplicate logical transfer from same idempotency key.
- User can understand outcome from trace without reading raw server logs.

## Product ethics and privacy
Synthetic/example data by default. Never assume uploaded API docs are safe to feed external LLM; disclose data flow and require consent/configuration. Do not send real customer payloads to LLM automatically. Encrypt provider secrets and redact request headers, tokens, personal fields in logs.
