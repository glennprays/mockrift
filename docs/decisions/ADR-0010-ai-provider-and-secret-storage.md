# ADR-0010: AI Provider and Secret Storage

Status: **Accepted**  
Date: 2026-12-05  
Owners: glennprays

## Context and problem

P3-01 turns a prompt into a typed draft definition. D-006 (default AI provider and secret storage) was open. The owner decided: OpenAI-compatible provider, bring-your-own key, configured in a UI settings menu (base URL, API key, model), nothing baked into the code, key encrypted in PostgreSQL with a master key from `MOCKRIFT_SECRET_KEY`.

## Decision

- **Provider.** Any OpenAI-compatible chat-completions endpoint through Spring AI's OpenAI module. No default base URL, key or model ships. AI is optional; manual editing never depends on it.
- **Settings.** One global row, edited at `/settings` in the UI (base URL, API key, model, consent).
- **Key at rest.** AES-256-GCM, master key from `MOCKRIFT_SECRET_KEY` (base64, 32 bytes). The key is write-only: never returned, logged or put in a prompt. Without a master key the AI settings are disabled; everything else works.
- **Consent.** Stored per base URL (`consent_at`); cleared when the base URL changes; generation is refused without it. The UI names the destination host next to every send button.
- **Proposals are stateless.** The server returns a validated proposal, the browser shows a diff, and applying it is a normal draft save (`PUT /drafts/{revision}` with If-Match). Publish stays a separate manual step.
- **Outbound policy for the base URL.** http/https only, no userinfo, host must not resolve to a link-local, unspecified or multicast address (reuses `CallbackHostPolicy.isForbiddenAddress`); checked on save and before every call. Residual risk: the check is resolve-then-connect (not connect-time pinned) and the SDK's HTTP client may follow redirects. Accepted because the management API is loopback-only (ADR-0005) and the URL is an operator setting. Revisit in P4-02.
- **Model output is untrusted.** Size/depth-limited parse, schema and semantic validation, at most one repair re-ask, no tool calling.

## Alternatives considered

- Plaintext key: contradicts the threat model row "Secret leak". Rejected.
- Environment-only configuration: the owner asked for a UI menu. Rejected.
- Server-persisted proposals: extra table and lifecycle for no MVP need. Rejected.

## Consequences

Migration V7 (`ai_settings`). New env var `MOCKRIFT_SECRET_KEY`. Losing or changing the master key makes the stored key unreadable (`AI_KEY_UNREADABLE`); the user enters it again.

## Amendment (P3-02): OpenAPI enrichment

- The deterministic importer (ADR-0009) always runs first and never calls the AI.
- Enrichment is a separate, explicit action on an existing draft: the draft definition is sent to the provider under the same consent.
- The AI may add state models, webhooks, faults and realistic bodies, but every existing `METHOD path` is kept; the server restores any the model drops (with a warning).
- The result is a proposal, reviewed and applied exactly like a generated one.
