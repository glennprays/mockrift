-- Workbench v2 (ADR-0015): save-is-live mocks with resources, scenarios and immutable revisions.
-- The old sandbox model stays until the cutover migration; nothing here converts old data.

CREATE TABLE mocks (
  id                  UUID PRIMARY KEY,
  slug                VARCHAR(63) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9-]+$'),
  name                VARCHAR(200) NOT NULL,
  require_access_key  BOOLEAN NOT NULL DEFAULT FALSE,
  access_key_hash     CHAR(64) NULL,
  signing_secret_enc  TEXT NOT NULL,
  current_revision    INT NOT NULL DEFAULT 0,
  settings_revision   INT NOT NULL DEFAULT 0,
  receivers           JSONB NOT NULL DEFAULT '[]'::jsonb,
  created_at          TIMESTAMPTZ NOT NULL,
  updated_at          TIMESTAMPTZ NOT NULL
);

-- Endpoints, resources and scenarios of a mock. body holds the whole item as JSON including its server-generated ids.
-- touched_revision is the last revision that changed this item; it is what a save conflict is judged against.
CREATE TABLE mock_items (
  id               UUID PRIMARY KEY,
  mock_id          UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  kind             VARCHAR(16) NOT NULL CHECK (kind IN ('endpoint', 'resource', 'scenario')),
  seq              BIGINT GENERATED ALWAYS AS IDENTITY,
  body             JSONB NOT NULL,
  touched_revision INT NOT NULL,
  updated_by       VARCHAR(64) NOT NULL,
  updated_at       TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_mock_items_mock ON mock_items (mock_id, kind, seq);

-- Immutable: every save, import, restore and template is one row with a full snapshot.
CREATE TABLE mock_revisions (
  mock_id       UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  number        INT NOT NULL,
  kind          VARCHAR(16) NOT NULL CHECK (kind IN ('save', 'import', 'restore', 'template', 'create')),
  by_name       VARCHAR(64) NOT NULL,
  at            TIMESTAMPTZ NOT NULL,
  items_changed JSONB NOT NULL,
  snapshot      JSONB NOT NULL,
  PRIMARY KEY (mock_id, number)
);

CREATE FUNCTION mock_revisions_immutable() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION 'mock revisions are immutable';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER mock_revisions_no_update
  BEFORE UPDATE ON mock_revisions
  FOR EACH ROW EXECUTE FUNCTION mock_revisions_immutable();

-- Sessions isolate data per test run; 'shared' always exists, 'preview-<name>' comes from Send.
CREATE TABLE mock_sessions (
  mock_id      UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  session_key  VARCHAR(128) NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL,
  last_used_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (mock_id, session_key)
);

CREATE TABLE mock_records (
  mock_id      UUID NOT NULL,
  session_key  VARCHAR(128) NOT NULL,
  resource_id  UUID NOT NULL,
  record_id    VARCHAR(64) NOT NULL,
  data         JSONB NOT NULL,
  state        VARCHAR(32) NULL,
  callback_url VARCHAR(2048) NULL,
  seeded       BOOLEAN NOT NULL DEFAULT FALSE,
  created_at   TIMESTAMPTZ NOT NULL,
  updated_at   TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (mock_id, session_key, resource_id, record_id),
  FOREIGN KEY (mock_id, session_key) REFERENCES mock_sessions (mock_id, session_key) ON DELETE CASCADE
);
CREATE INDEX idx_mock_records_resource ON mock_records (mock_id, resource_id);

-- A resource's lazily seeded flag per session, so deleting every seeded record does not seed it again.
CREATE TABLE mock_session_seeds (
  mock_id      UUID NOT NULL,
  session_key  VARCHAR(128) NOT NULL,
  resource_id  UUID NOT NULL,
  PRIMARY KEY (mock_id, session_key, resource_id),
  FOREIGN KEY (mock_id, session_key) REFERENCES mock_sessions (mock_id, session_key) ON DELETE CASCADE
);

CREATE TABLE mock_pending_changes (
  id              UUID PRIMARY KEY,
  mock_id         UUID NOT NULL,
  session_key     VARCHAR(128) NOT NULL,
  resource_id     UUID NOT NULL,
  record_id       VARCHAR(64) NOT NULL,
  state_change_id UUID NOT NULL,
  expected_state  VARCHAR(32) NOT NULL,
  target_state    VARCHAR(32) NOT NULL,
  emits           VARCHAR(64) NULL,
  due_at          TIMESTAMPTZ NOT NULL,
  status          VARCHAR(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'DONE', 'SKIPPED')),
  completed_at    TIMESTAMPTZ NULL,
  FOREIGN KEY (mock_id, session_key) REFERENCES mock_sessions (mock_id, session_key) ON DELETE CASCADE
);
CREATE INDEX idx_mock_pending_due ON mock_pending_changes (due_at) WHERE status = 'PENDING';
CREATE INDEX idx_mock_pending_resource ON mock_pending_changes (mock_id, resource_id) WHERE status = 'PENDING';
