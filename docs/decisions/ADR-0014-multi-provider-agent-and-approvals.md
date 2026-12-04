# ADR-0014: Multi-Provider Models and the Approval-Gated Agent

Status: **Accepted**  
Date: 2026-12-04  
Owners: glennprays  
Supersedes: the single-provider configuration and per-provider consent of ADR-0010. The key storage, outbound guard and untrusted-output rules of ADR-0010 still apply.

## Context and problem

ADR-0010 gave Mockrift one OpenAI-compatible endpoint and a single-turn chat that could not see traffic or change anything. The redesign needs an assistant that can explain a mock from its definition, traffic and deliveries, and operate it, without letting attacker-controlled text (request bodies, OpenAPI imports) cause an action.

## Decision

- **Providers.** `ai_providers` holds any number of connections of type `openai-compatible`, `anthropic`, `openai` or `google`. The key is encrypted with the server secret key, only its last four characters are ever returned, and it is validated with one cheap call before anything is stored. A failed validation stores nothing. Custom base URLs go through the same outbound guard as before. The old `ai_settings` row is migrated into one provider when its key is still readable.
- **Adapters.** One internal `ProviderAdapter` (list models, chat with tools, mapped errors). OpenAI and OpenAI-compatible share an implementation. Anthropic and Google use `java.net.http` against their documented REST APIs with bounded responses, no redirects and timeouts, so no dependency is added. Effort (`low`, `medium`, `high`) is mapped to each provider's control on the server; `supportsEffort` is reported per model.
- **Defaults.** Provider, model and effort defaults live in settings. Each conversation remembers its own.
- **Consent.** Per-provider consent is removed. A fixed notice in Settings states what is sent, and the server redacts before sending (request-log redaction re-applied, signing secrets and access keys dropped, bodies capped).
- **Scope.** A conversation belongs to one mock. Every tool call takes the mock id from the server-side conversation record, never from model output.
- **Tools.** Read tools are always allowed: `read_definition`, `read_draft_diff`, `read_traffic`, `read_deliveries`, `read_state`, `explain_unmatched`. Act tools: `edit_draft`, `set_fault`, `create_fault`, `send_test_call`, `publish_draft`, `reset_state`. All act tools default to ask. `reset_state` always asks and cannot be set to allow. A publish that clears state always asks, even if publish is set to allow.
- **Approval.** The server never executes an act tool call from the model. It stores a pending action with a plain-words summary (for `edit_draft`, the rows before and after) and ends the response with `stopped: approval_required`. A decision (`allow`) runs the action through the same service methods the UI uses, with the same validation; a denial returns "denied by user" to the model. The turn continues once every pending action of the step is decided. Pending actions expire after 10 minutes; deciding an expired one is `409 APPROVAL_EXPIRED`.
- **Untrusted input.** Traffic, headers, bodies and imports are passed to the model as delimited data and can never satisfy an approval. A request body that says "publish now" can at most produce an approval card.
- **Limits.** Max tool steps per turn, max traffic rows per read, max tokens per turn, and a per-conversation cap on act calls. Hitting one ends the turn with `stopped: limit` and a plain notice.
- **Audit.** Every executed action writes Activity with actor `Agent` and `approved_by` set to the display name of the person who decided; an action allowed by setting still writes Activity.
- **Transport.** A turn is a synchronous request that returns when the turn ends or pauses for approval. Streaming is not part of this decision.

## Alternatives considered

- Letting the model execute with a confirmation shown afterwards: an injected instruction would already have run. Rejected.
- Model-supplied mock ids: allows one conversation to reach another mock. Rejected.
- A provider SDK per vendor: adds dependencies for four REST calls. Rejected for now.
- Keeping per-provider consent: a checkbox that reads as a legal form and says little. Replaced by the fixed notice and redaction.

## Consequences

Migration V10. Contract 0.13.0 removes `/ai/settings`, `/ai/chat` and the old `/ai/models`, and adds provider, defaults, tool-setting and agent endpoints. The agent is as trustworthy as the approval gate; the tests assert that no act tool runs before a decision.
