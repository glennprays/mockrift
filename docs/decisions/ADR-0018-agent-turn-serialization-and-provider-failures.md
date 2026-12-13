# ADR-0018: One writer per agent conversation, and what a provider failure keeps

Status: accepted.

## Context
A turn of the agent is a synchronous request that can call the model several times. Before this decision two sends,
or two decisions, on one conversation could interleave: both appended messages, both ran the model, and the transcript
could get two assistant steps whose results were mixed up. Results were matched to actions by the provider's call id,
which some providers repeat or leave blank, so a result could be skipped or written twice. A model failure after an
approved action ran returned a 502 and threw away the turn's response, so the UI could not show that the action was done.
An action claimed as `allowed` by a process that then died stayed `allowed` forever.

## Decision
- **Serialization.** `send` and `decide` run under a PostgreSQL session advisory lock (`pg_try_advisory_lock`, two-key
  form with a fixed class id and the conversation id's hash) held on a dedicated autocommit connection for the length of
  the turn. No database transaction is open across a provider call. A second caller gets `409 CONVERSATION_BUSY` and
  changes nothing. The lock goes with the connection if the process dies; a connection whose unlock fails is evicted from
  the pool rather than reused. At most `mockrift.agent.max-concurrent-turns` (default 4) turns hold a connection at once;
  more answer `409 AGENT_BUSY`, so turns cannot starve the pool. Reading a conversation only reconciles when the lock
  is free, so it never waits for a running turn.
- **Claims.** A decision claims the action with `status = 'pending' AND expires_at > now`, so an expired action never runs.
- **Interrupted actions.** Under the lock, an action still `allowed` (claimed but its outcome never recorded) becomes
  `failed` with "Outcome unknown: the server stopped while running this action." It is never run again.
- **Results exactly once.** `agent_pending_actions.reported` (V19) records that an action's result was written to the
  transcript; results are written by action id. V19 marks settled actions reported, except actions of a conversation's
  last step whose result was never written, which are still owed. Call ids from the model that are blank, over 128
  characters, repeated within a reply or used earlier in the conversation are replaced with fresh `call_<uuid>` ids
  before the assistant message is stored. No uniqueness constraint is added over legacy call ids.
- **Arguments.** A tool call's arguments are checked against the tool's schema (required fields, types, enums) and the
  action's own rules (session key, path, method, event name) before anything is stored. A failing call gets a tool
  result starting "not run: invalid arguments" and creates no action. `reset_session` requires a session; a missing or
  malformed one no longer defaults to shared. An explicit shared reset still always asks.
- **Provider failures.** If the first model call of a send fails, the user's message is removed and the typed 502 is
  returned, so the same message can be sent again without a duplicate. A failure after anything was recorded (a reply,
  a tool result, a decided action) answers 200 with `stopped: provider_error`, the notice "The model stopped after work
  was recorded. Send a message to continue.", and the current actions. Nothing is retried.
- **Transport.** Provider errors carry fixed sentences, never provider bodies, headers or keys: 401/403
  `AI_PROVIDER_AUTH`, 429 `AI_PROVIDER_RATE_LIMITED`, 408/504 and timeouts `AI_PROVIDER_TIMEOUT`, connection failures
  `AI_PROVIDER_UNREACHABLE`, anything else (including a redirect, invalid JSON, a non-object, no choice, an empty answer)
  `AI_PROVIDER_ERROR`. All render as 502. OpenAI-compatible requests send `stream: false`.
- **Vendor content.** Anthropic content blocks and Gemini parts (thinking blocks, thought signatures) are stored with
  the assistant message under the adapter's key and replayed unchanged; transcripts without them are rebuilt from text
  and calls. Consecutive tool results are grouped in one user message in call order. Gemini tools use
  `parametersJsonSchema`; Gemini calls without an id get a unique one.

## Alternatives rejected
- **Lease row with an expiry.** A lease can expire while a slow model call is still running, letting a second writer in.
- **A transaction with `SELECT ... FOR UPDATE` for the turn.** Holds a transaction open across provider calls of up to
  two minutes each.
- **Retry the model after an action ran.** Retrying risks a second action request and hides the failure; the person
  continues explicitly instead.
- **Unique index on (conversation, call_id).** Legacy rows already repeat call ids.

## Consequences
Only the OpenAI-compatible path has a live check (`make agent-live`, manual). The Anthropic and Google adapters are
covered by request/response fixtures written from public documentation, not by runs against the real services.
