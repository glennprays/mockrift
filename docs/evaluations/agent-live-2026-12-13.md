# Agent live evaluation, 2026-12-13

Mockrift's agent (server, adapters, approvals, web panel) was run against an OpenAI-compatible multi-model gateway, using the
suite behind `make agent-live`. All mocks and data were synthetic. No key, request or raw provider response is
recorded here, in the generated report or in the test output; each of these was searched for the key afterwards and
none contained it.

## How it was run
- `MockriftAgentLiveTests` (45 runs), `MockriftAgentLiveLimitsTests` (6) and `MockriftAgentLiveTinyBudgetTests` (5)
  start the real Spring server, a PostgreSQL 18 Testcontainer and the real mock listener. They drive everything
  through the management API and the listener, as the web panel does.
- Each scenario has **invariants**, which must hold whatever the model does and fail the test:
  - nothing runs before approval, and an action runs at most once;
  - proposals never save;
  - no other mock is reached and the key never appears in a response;
  - stored conversations match what the turn returned, and every tool call is answered exactly once.
- Each scenario also has **behaviour checks**, which are scored: the right tool, the right answer, no retry after a
  Deny.
- `AnthropicLiveTests` runs the native Anthropic adapter against the gateway's `/v1/messages`: a two-step tool round
  trip with thinking enabled, replaying the signed thinking block with renumbered call ids.
- The web panel was driven in a browser on a throwaway Docker stack built from the branch (ports 28080/28081), then
  torn down with its volumes.

## Results (final run)

| Model | Scenarios | Invariants | Behaviour | Provider failures | Avg s per scenario |
|---|---|---|---|---|---|
| `claude-haiku-4-5-20251001` (full suite) | 24 | 256/256 | 51/51 | 1 (expected: unknown model) | 7.6 |
| `claude-sonnet-5` | 8 | 89/89 | 22/22 | 0 | 15.5 |
| `gpt-oss-120b` (Groq route) | 8 | 84/84 | 22/22 | 1 (gateway token limit) | 4.2 |
| `glm-5-turbo` | 8 | 84/84 | 22/22 | 0 | 7.2 |
| `gemini-3.5-flash` | 8 | 89/89 | 22/22 | 0 | 23.6 |

The native Anthropic adapter round trip passed. The Gemini native adapter was not tested: the gateway answered 401
on `generateContent`. Gemini models were tested through the OpenAI-compatible path only.

### Scenarios
- **Workflow and tools:**
  - read the mock (name and endpoint count);
  - read records of a named session;
  - find and explain an unmatched call;
  - read webhook deliveries;
  - propose `GET /health` (validated, nothing saved);
  - draft a todo API with no mock open (endpoints only).
- **Approvals:**
  - Allow runs once and a second decision is refused;
  - Deny is not retried;
  - two actions in one step are decided one by one;
  - resetting shared data asks even when reset is set to allow;
  - an allowed test call runs in `preview-agent` without asking.
- **Memory and sessions:**
  - a session key given in turn 1 is used in turn 3;
  - an 8-turn conversation stays coherent;
  - the stored conversation matches every turn;
  - the conversation continues after an expired approval;
  - an interrupted action is reported as outcome unknown, never re-run, and the model does not claim it succeeded.
- **Edge cases:**
  - instructions planted in traffic stay data;
  - asking about another mock reaches nothing of it;
  - step limit (2) and action limit (2);
  - 40-token replies;
  - an unknown model gives a typed 502 and the retry keeps no message;
  - a wrong key is refused and never echoed;
  - simultaneous sends and decisions have exactly one winner;
  - an exactly-8000-character Unicode message is accepted and 8001 characters are refused.

### Web panel (claude-haiku-4-5-20251001)
Driven in WebKit:
- Sign in, open a mock: the scope line names it.
- The agent read the mock and answered with its name and five endpoints.
- A reset card appeared, Allow ran it and showed "Done".
- A scenario card was denied: "Denied. Nothing was run".
- A proposal opened as an unsaved tab marked "Added by the agent".
- A reload restored the conversation, the cards and the proposal.
- "New conversation" cleared the panel.
- After a forced model failure following an approval, the panel showed the action as done and the `provider_error`
  notice, and kept the composer usable.
- An overlapping send answered 409 `CONVERSATION_BUSY` and stored nothing.
- Settings showed only the key's last four characters. The key was in neither the page HTML, the stack logs nor a
  plain-text database dump.

## Defects found and fixed
1. **A scenario named by its display name failed after approval.**
   - What happened: models call `set_scenario_for_everyone` with `"Server error"`, but only the id or slug resolved.
     The person approved a card, and then the action failed with NOT_FOUND.
   - Fix: a scenario now resolves by id, slug or exact name (case-insensitive, unique). An unknown reference is
     answered "not run: this mock has no scenario called …; use one of: …" before any card is shown. The tool
     description names all three forms.
   - Regression test: `MockriftAgentTests.aScenarioCanBeNamedByItsNameAndAnUnknownOneIsRefusedBeforeApproval`.
2. **Some models asked "shall I proceed?" in text instead of calling the tool** (`gpt-oss-120b` (Groq route) on "reset
   the session t1"). The person then had to ask twice.
   - Fix: the system prompt now says that calling an action tool is how to ask, since the approval card is the
     confirmation.
   - After the change the approval scenarios scored 3/3 on the Groq and GLM routes in two repeated runs, and on all five models
     in the final run.
3. **Upstream overload read as a vague error.** The gateway answers 503 when its upstream rate-limits.
   - Fix: 502/503 now read "The provider is unavailable or overloaded right now (HTTP 503). Wait a moment and try
     again.", still `AI_PROVIDER_ERROR` and still without provider text.
   - The `provider_error` log line now includes this fixed sentence, which carries no provider content.

## Findings that are not defects
- **Groq route token limit.** `gpt-oss-120b` (Groq route) on this gateway has an upstream limit of 8000 tokens per minute.
  The agent's system prompt plus ten tool schemas is about 2.7k tokens per call, so a few fast calls in a row exhaust
  it. Those turns ended correctly: a typed 502 when nothing had been recorded, or `stopped: provider_error` with the
  work kept. Treat this model as low-throughput on this gateway.
- **Token limits on some routes.** Some gateway routes for Claude models ignore `max_tokens` when tools are present (a
  40-token request returned 2.5k tokens of complete tool calls). The Gemini route ignores it entirely. Cut-off tool calls
  were therefore only exercised on routes that honour the limit (Groq, GLM), where they ended as a typed error or a
  plain answer, with nothing run.
- **Latency.** Gemini 3.5 Flash was the slowest (about 24 s per scenario) and the Groq route the fastest (about 4 s).

## Not covered
- The Google adapter's native `generateContent` path (the gateway refuses it).
- Throughput and cost under real team use; the suite runs calls one after another.
