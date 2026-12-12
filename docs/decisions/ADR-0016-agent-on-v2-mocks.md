# ADR-0016: The agent works on v2 mocks and never writes a definition

Status: accepted (brief v2 sections 9 and 12 are normative; this records how they are met).

## Decision
- A conversation belongs to one **mock**, or to **no mock** (drafting). The mock id comes from the conversation row, never from model output. A conversation with no mock cannot read or act on any mock; it can only propose endpoints (resources and scenarios belong to a mock).
- **The agent never writes a definition.** `propose_items` validates each item against the mock as it is now (later entries may refer to earlier ones) and stores the result in `agent_proposals`. The client opens each item as an **unsaved tab** marked "Added by the agent. Not saved yet."; the person Sends, edits and Saves. Items that fail validation are still returned with their problems so they can be fixed in the tab. A proposal for an existing item carries its id and the revision it was checked against, so Save uses the normal conflict check.
- **Read tools** (`read_mock`, `read_resource_records`, `read_traffic`, `read_deliveries`, `explain_call`) and `propose_items` need no permission. Read results go back to the model inside a `<data>` block with a fixed warning and a size cap.
- **Runtime tools** (`set_scenario_for_everyone`, `reset_session`, `send_test_call`, `send_test_webhook`) become pending actions with a plain-language summary and stop the turn. Each may be set to "allow" in Settings, except that **resetting the shared session always asks**. Pending actions expire after 10 minutes. An approval is a decision call from a signed-in person, never model output.
- Allowed actions run through the same service methods as the UI. `ActorContext.runAs(Actor.AGENT, approvedBy, ...)` makes every Activity row written during the action name actor `Agent` and the approver (`setting` when Settings allowed it), including the rows the services write themselves (`session.reset`, `scenario.on`).
- `send_test_call` evaluates the **saved** mock in the session `preview-agent` (or a named session) and logs it as a preview call, the same evaluation and log as a real call.
- `GET /api/v1/server-info` returns the read-only Server section: public mock URL, a sentence on who can call mocks (from the listener bind address), the operator's webhook host list, the always-blocked ranges, and retention. The UI shows no setting names.
- Activity shows a v2 mock's slug and groups repeated saves of one item by one actor within 10 minutes.

## Alternatives rejected
- **Let the agent save items after approval.** Rejected by brief v2: edits only ever become unsaved tabs, so injected text can at most produce a suggestion.
- **Keep `edit_draft` / `publish_draft` / faults.** Those operate on the draft and publish model that v2 removes.
- **Resolve the mock from tool arguments.** The model could name another mock; the conversation row is the only source.

## Migration
V17 removes the old conversations (the tool names changed and old data is not carried over: owner decision) and resets stored tool permissions to "ask". `agent_conversations.mock_id` references `mocks` and is nullable for drafting. V16 added `mock_state_changes`, which `read_traffic` and the Traffic page use.
