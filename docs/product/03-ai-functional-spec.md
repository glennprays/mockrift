# AI Assist — Functional and Safety Specification

## AI roles
1. Prompt-to-sandbox: extract endpoints, request/response schemas, examples, state transitions, callback declarations and candidate scenarios.
2. OpenAPI enrichment: deterministic importer first; AI only proposes samples/edge cases that contract doesn't define.
3. Future: edge-case suggestions and evidence-grounded failure explanation; NOT required for MVP.

## Strict flow
User prompt/doc -> sanitize/consent -> provider via Spring AI -> typed schema proposal -> syntax/schema validation -> semantic validation -> untrusted-data checks -> user diff review -> save DRAFT -> manual PUBLISH -> compile/activate deterministic runtime.

## Required output properties
- `schemaVersion`, `name`, list of endpoints, request matchers, templated responses, entity state model, transitions, webhook(s), scenario variants, `assumptions`, `warnings`, and `unsupportedFeatures`.
- Enumerated HTTP methods, statuses within valid bounds, duration caps, valid paths, unique route IDs and field references.
- No arbitrary Java/script/SQL/OS commands generated into runtime or executed.
- UI must explicitly show assumptions like 5s client timeout (which is a client-side expectation) and idempotency semantics.
- Prompt injection in imported docs must not override policies, modify settings, or run external tools.
- No tool calling needed for MVP generation. Any later agent tool access needs explicit allowlists and authorization.

## AI failure handling
No API key -> manual path works. Timeout/rate limit -> error with retry, no partial publish. Invalid JSON -> at most bounded re-ask/repair, then validation UI. Model hallucination -> draft warning and developer edits. Schema revision mismatch -> explicit migration and revalidation.

## Prompt example
'Create a payment API with POST /transfers and GET /transfers/{id}. Transfers start PROCESSING, become SUCCESS after 10 seconds, send webhook on completion; include timeout and duplicate callback scenarios.'

## Security
Explicit opt-in to send user docs to external provider; display provider in settings; credentials encrypted at rest and never returned by API, logged, or included in prompts. Tokenize/redact user-supplied secrets and PII when possible; prompt previews before submission; provider-specific retention terms not assumed.

## Evaluation suite
Keep at least 20 synthetic reference prompts with expected semantic assertions; compare schema-validity %, required fields, safe defaults, reproducibility of compiled behavior, and human edit distance. Tests must not assert exact LLM prose. Mock provider responses for CI; optional live-provider evaluation is manually triggered.
