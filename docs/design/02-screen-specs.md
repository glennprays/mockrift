# Screen Specifications and UX Acceptance

## A. Sandbox list and onboarding
- Primary CTA Create sandbox; recent sandbox rows with status, endpoint count and updated time (real data).
- Creation choices: from scratch, OpenAPI import, AI description; AI optional.
- Empty state shows a runnable synthetic sample project.

## B. Sandbox Studio
- Persistent identity: slug, published revision, mock URL (copy), environment.
- Endpoint explorer; request method/path editor; matcher builder; response body editor with syntax/validation; Publish with review gate.
- Show draft edits separately from currently published behavior. Warn when changed route semantics affect active runs.

## C. Scenario builder
- State model (`PROCESSING`, `SUCCESS`, `FAILED`), entity key, scheduled transition 10s, webhook effect, failure variant.
- Sidebar for scenario presets: success, timeout after commit, transient 503, duplicate webhook.
- Explicit 'planned execution' label until a real run exists. Accessible non-canvas representation first, visual timeline second.

## D. Playground
- Request composer with method/url, headers, JSON body, timeout setting; sends actual HTTP to mock listener.
- Result view includes response status/time, run correlation ID, state and linked actual events.
- Scenario reset creates a new run; old trace retained. Curl copy must be accurate and redact secrets.

## E. Inspector
- Split timeline plus detail inspector. Event types: inbound, matched rule, response, state transition, callback scheduled, attempt, delivery status.
- Filters: run, entity, request ID, event type, time window. Paginated query with virtualization on large runs.
- Planned vs actual timestamp visual separation, delivery attempt counts and causal links.

## F. AI Studio
- Natural-language prompt, optional OpenAPI upload, provider settings with data-sharing notice.
- Generate draft -> structured preview with assumptions and validation errors -> human edits -> Publish.
- Diff-by-entity, not wall of raw LLM JSON; raw JSON advanced view always available.

## UX acceptance
No action that silently does nothing. Navigation state persists on refresh. Editor errors inline and keyboard accessible. Sensitive fields masked by default. Time displayed consistently with user timezone and ISO UTC details available. Tables support meaningful empty, error, loading and pagination states. UI remains usable at laptop resolution.
