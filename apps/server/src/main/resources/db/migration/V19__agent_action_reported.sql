-- ADR-0018: the result of each settled agent action is written to the transcript exactly once, tracked by action id
-- instead of by the provider's call id (which a provider may repeat across steps).
ALTER TABLE agent_pending_actions ADD COLUMN reported BOOLEAN NOT NULL DEFAULT false;

-- Existing settled actions keep the results already written for them; nothing is written twice.
UPDATE agent_pending_actions SET reported = true WHERE status IN ('done', 'failed', 'denied', 'expired');

-- Except an action of the last step of its conversation whose result was never written (nothing but tool results
-- follows that step's assistant message): its result is still owed and is written by the next turn or read.
WITH owner AS (
  SELECT a.id, a.conversation_id, a.call_id,
         (SELECT max(m.seq) FROM agent_messages m
           WHERE m.conversation_id = a.conversation_id AND m.role = 'assistant' AND m.tool_json IS NOT NULL
             AND m.created_at <= a.created_at
             AND EXISTS (SELECT 1 FROM jsonb_array_elements(coalesce(m.tool_json::jsonb -> 'calls', '[]'::jsonb)) c
                          WHERE c ->> 'id' = a.call_id)) AS seq
    FROM agent_pending_actions a
   WHERE a.status IN ('done', 'failed', 'denied', 'expired')
)
UPDATE agent_pending_actions a SET reported = false
  FROM owner o
 WHERE o.id = a.id AND o.seq IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM agent_messages n
                    WHERE n.conversation_id = o.conversation_id AND n.seq > o.seq AND n.role IN ('user', 'assistant'))
   AND NOT EXISTS (SELECT 1 FROM agent_messages t
                    WHERE t.conversation_id = o.conversation_id AND t.seq > o.seq AND t.role = 'tool'
                      AND t.tool_json::jsonb ->> 'callId' = o.call_id);
