-- P1-01: sandbox CRUD and immutable published revisions.
CREATE TABLE sandboxes (
  id         UUID PRIMARY KEY,
  slug       VARCHAR(63) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9-]+$'),
  name       VARCHAR(200) NOT NULL,
  status     VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE sandbox_revisions (
  id             UUID PRIMARY KEY,
  sandbox_id     UUID NOT NULL REFERENCES sandboxes (id) ON DELETE CASCADE,
  revision       INT  NOT NULL,
  definition     TEXT NOT NULL, -- JSON text; JSONB validation happens in the app layer
  schema_version VARCHAR(16) NOT NULL,
  status         VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED')),
  checksum       VARCHAR(64) NOT NULL,
  published_at   TIMESTAMPTZ NULL,
  created_at     TIMESTAMPTZ NOT NULL,
  updated_at     TIMESTAMPTZ NOT NULL,
  UNIQUE (sandbox_id, revision)
);

CREATE INDEX idx_sandbox_revisions_pub ON sandbox_revisions (sandbox_id, status);
