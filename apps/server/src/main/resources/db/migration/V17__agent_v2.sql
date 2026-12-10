-- Workbench v2 slice 7: a conversation belongs to one v2 mock, or to no mock (drafting a new mock as unsaved tabs).
-- Conversations of the old sandbox model are not carried over (owner decision: no backward compatibility); the tool
-- names changed, so stored permissions are reset to "ask".
DELETE FROM agent_conversations;
DELETE FROM agent_tool_settings;
ALTER TABLE agent_conversations DROP COLUMN sandbox_id;
ALTER TABLE agent_conversations ADD COLUMN mock_id UUID NULL REFERENCES mocks (id) ON DELETE CASCADE;
CREATE INDEX idx_agent_conversations_mock ON agent_conversations (mock_id, created_at DESC);

-- Definitions the agent proposed. Never written to the mock: the client opens them as unsaved tabs.
CREATE TABLE agent_proposals (
  id              UUID PRIMARY KEY,
  conversation_id UUID NOT NULL REFERENCES agent_conversations (id) ON DELETE CASCADE,
  base_revision   INT NOT NULL,
  items           JSONB NOT NULL,
  created_at      TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_agent_proposals_conversation ON agent_proposals (conversation_id, created_at);
